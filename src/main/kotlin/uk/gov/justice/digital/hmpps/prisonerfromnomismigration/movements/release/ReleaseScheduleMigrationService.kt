package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.movements.release

import org.springframework.beans.factory.annotation.Value
import org.springframework.core.ParameterizedTypeReference
import org.springframework.stereotype.Service
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.readValue
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.config.trackEvent
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.data.MigrationContext
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.data.generateBatchId
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.integration.history.DuplicateErrorResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.listeners.MigrationMessageType
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.movements.toDpsUser
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.ReleaseDetailsBookingMappingDto
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.ReleaseDetailsMappingsDto
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.BookingReleaseResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.NomisAudit
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.PrisonNumberAndRootOffenderId
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.ReleaseDetailsHistoryResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.ReleaseDetailsResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.releaseschedule.model.AtAndBy
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.releaseschedule.model.ResyncRelease
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.releaseschedule.model.ResyncReleasesRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.releaseschedule.model.ResyncResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.service.ByIdRangeMigrationService
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.service.ByLastId
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.service.MigrationMessage
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.service.MigrationPage
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.service.MigrationType.RELEASE_SCHEDULES
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.service.NomisApiService
import java.util.UUID

@Service
class ReleaseScheduleMigrationService(
  private val mappingApi: ReleaseScheduleMappingApiService,
  private val releaseNomisApi: ReleaseScheduleNomisApiService,
  private val dpsApi: ReleaseScheduleDpsApiService,
  private val nomisApi: NomisApiService,
  jsonMapper: JsonMapper,
  @Value($$"${releaseschedules.page.size:1000}") pageSize: Long,
  @Value($$"${releaseschedules.complete-check.delay-seconds}") completeCheckDelaySeconds: Int,
  @Value($$"${releaseschedules.complete-check.retry-seconds:1}") completeCheckRetrySeconds: Int,
  @Value($$"${releaseschedules.complete-check.count}") completeCheckCount: Int,
  @Value($$"${complete-check.scheduled-retry-seconds}") completeCheckScheduledRetrySeconds: Int,
) : ByIdRangeMigrationService<ReleaseScheduleMigrationFilter, PrisonNumberAndRootOffenderId, ReleaseDetailsMappingsDto>(
  mappingService = mappingApi,
  migrationType = RELEASE_SCHEDULES,
  pageSize = pageSize,
  completeCheckDelaySeconds = completeCheckDelaySeconds,
  completeCheckCount = completeCheckCount,
  completeCheckRetrySeconds = completeCheckRetrySeconds,
  completeCheckScheduledRetrySeconds = completeCheckScheduledRetrySeconds,
  jsonMapper = jsonMapper,
) {

  override suspend fun getTotalNumberOfIds(migrationFilter: ReleaseScheduleMigrationFilter): Long = if (migrationFilter.prisonerNumber.isNullOrBlank()) {
    nomisApi.getPrisonerIds(0, 1).totalElements
  } else {
    1L
  }

  override suspend fun getRangeOfIds(
    body: ReleaseScheduleMigrationFilter,
    pageSize: Long,
  ): List<Pair<PrisonNumberAndRootOffenderId, PrisonNumberAndRootOffenderId>> = if (body.prisonerNumber.isNullOrBlank()) {
    nomisApi.getAllPrisonersIdRanges(pageSize)
      .map { Pair(PrisonNumberAndRootOffenderId(it.fromId, ""), PrisonNumberAndRootOffenderId(it.toId, "")) }
  } else {
    // The prisoner number is supplied to us, so pretend there's a single range to get
    listOf(PrisonNumberAndRootOffenderId(0, "") to PrisonNumberAndRootOffenderId(1, ""))
  }

  override suspend fun getPageOfIdsFromIdRange(
    firstId: PrisonNumberAndRootOffenderId?,
    lastId: PrisonNumberAndRootOffenderId?,
    migrationFilter: ReleaseScheduleMigrationFilter,
  ): List<PrisonNumberAndRootOffenderId> = if (migrationFilter.prisonerNumber.isNullOrBlank()) {
    nomisApi.getAllPrisonersInRange(firstId!!.rootOffenderId, lastId!!.rootOffenderId)
  } else {
    // If a single prisoner migration is requested, then we'll trust the input as we're probably testing. Pretend that we called nomis-prisoner-api which found a single prisoner.
    listOf(PrisonNumberAndRootOffenderId(0, migrationFilter.prisonerNumber))
  }

  /**
   * Resyncs all the release details of a prisoner to DPS, then creates a mapping for each booking's current release.
   * If creating the mappings fails, the creation is retried from the queue.
   */
  override suspend fun migrateNomisEntity(context: MigrationContext<PrisonNumberAndRootOffenderId>) {
    val offenderNo = context.body.prisonNumber
    val telemetry = mapOf("offenderNo" to offenderNo, "migrationId" to context.migrationId)
    val ignoreMissingReleases = context.properties["ignoreMissingReleases"] as Boolean? ?: true

    runCatching {
      val dpsRequest = buildDpsRequest(offenderNo)
      if (ignoreMissingReleases && dpsRequest.releases.isEmpty()) {
        publishTelemetry("ignored", telemetry + ("reason" to "The offender has no release details to migrate"))
        return
      }
      val dpsResponse = dpsApi.resyncReleases(offenderNo, dpsRequest)
        ?: error("DPS has no person $offenderNo to resync releases for")
      val mappings = dpsResponse.toMappings(offenderNo, context.migrationId)

      createMappingOrOnFailureDo(mappings) { requeueCreateMapping(mappings, context) }
    }.onFailure {
      publishTelemetry("failed", telemetry + ("reason" to (it.message ?: "Unknown error")))
      throw it
    }
  }

  /**
   * Repairs a single prisoner. A prisoner with no release details in NOMIS is still resynced, so that DPS removes
   * any releases that have moved to another prisoner.
   */
  suspend fun resyncPrisonerReleases(prisonerNumber: String) = migrateNomisEntity(
    MigrationContext(
      RELEASE_SCHEDULES,
      generateBatchId(),
      1,
      PrisonNumberAndRootOffenderId(rootOffenderId = 0, prisonNumber = prisonerNumber),
      mutableMapOf("ignoreMissingReleases" to false),
    ),
  )

  private suspend fun buildDpsRequest(offenderNo: String): ResyncReleasesRequest = releaseNomisApi.getOffenderReleaseDetailsOrNull(offenderNo)
    ?.bookings.orEmpty()
    .let { bookings ->
      val existingDpsIds = getExistingDpsIds(bookings)
      bookings.flatMap { it.toResyncReleases(existingDpsIds[it.bookingId]) }
    }
    .let { ResyncReleasesRequest(it) }

  // Re-migrated releases are sent with their existing DPS id so DPS updates them rather than creating duplicates.
  private suspend fun getExistingDpsIds(bookings: List<BookingReleaseResponse>): Map<Long, UUID> = bookings
    .filter { it.releaseDetails != null }
    .map { it.bookingId }
    .takeIf { it.isNotEmpty() }
    ?.let { mappingApi.getMappings(it) }
    .orEmpty()
    .associate { it.bookingId to it.dpsId }

  private suspend fun createMappingOrOnFailureDo(
    mappings: ReleaseDetailsMappingsDto,
    failureHandler: suspend (error: Throwable) -> Unit,
  ) {
    runCatching {
      mappingApi.createMapping(
        mappings,
        object : ParameterizedTypeReference<DuplicateErrorResponse<ReleaseDetailsMappingsDto>>() {},
      )
    }.onSuccess {
      publishTelemetry(
        if (it.isError) "duplicate" else "migrated",
        mapOf("offenderNo" to mappings.offenderNo, "migrationId" to mappings.migrationId),
      )
    }.onFailure {
      failureHandler(it)
    }
  }

  private suspend fun requeueCreateMapping(mappings: ReleaseDetailsMappingsDto, context: MigrationContext<*>) {
    queueService.sendMessage(
      MigrationMessageType.RETRY_MIGRATION_MAPPING,
      MigrationContext(context = context, body = mappings),
    )
  }

  private fun publishTelemetry(type: String, telemetry: Map<String, String>) {
    telemetryClient.trackEvent("release-schedule-migration-entity-$type", telemetry)
  }

  override suspend fun retryCreateMapping(context: MigrationContext<ReleaseDetailsMappingsDto>) {
    createMappingOrOnFailureDo(context.body) { throw it }
  }

  override fun parseContextFilter(json: String): MigrationMessage<*, ReleaseScheduleMigrationFilter> = jsonMapper.readValue(json)
  override fun parseContextPageFilter(json: String): MigrationMessage<*, MigrationPage<ReleaseScheduleMigrationFilter, ByLastId<PrisonNumberAndRootOffenderId>>> = jsonMapper.readValue(json)
  override fun parseContextNomisId(json: String): MigrationMessage<*, PrisonNumberAndRootOffenderId> = jsonMapper.readValue(json)
  override fun parseContextMapping(json: String): MigrationMessage<*, ReleaseDetailsMappingsDto> = jsonMapper.readValue(json)
}

// Only the current release of each booking is mapped; history rows have a sequence number.
private fun ResyncResponse.toMappings(offenderNo: String, migrationId: String) = ReleaseDetailsMappingsDto(
  offenderNo = offenderNo,
  migrationId = migrationId,
  bookings = releases
    .filter { it.legacySequenceNumber == null }
    .map { ReleaseDetailsBookingMappingDto(bookingId = it.legacyBookingId, dpsId = it.dpsId) },
)

/** The history rows (oldest first) followed by the current release details, if any. */
private fun BookingReleaseResponse.toResyncReleases(existingDpsId: UUID?): List<ResyncRelease> = history.sortedBy { it.sequence }
  .let { sorted -> sorted.zip(historyCreatedAudits(sorted)) }
  .map { (row, created) -> row.details.toResyncRelease(legacySequenceNumber = row.sequence, created = created) } +
  listOfNotNull(releaseDetails?.toResyncRelease(dpsId = existingDpsId))

/**
 * NOMIS stamps a history row with the time and user of the move, which is when the next release was created.
 * So each row was really created when the previous row was moved, and the first when the booking began.
 */
private fun BookingReleaseResponse.historyCreatedAudits(sortedHistory: List<ReleaseDetailsHistoryResponse>): List<AtAndBy> = sortedHistory.mapIndexed { index, row ->
  sortedHistory.getOrNull(index - 1)?.details?.audit?.toCreatedAtAndBy()
    ?: AtAndBy(bookingBeginDate, row.details.audit.createUsername.toDpsUser())
}

private fun NomisAudit.toCreatedAtAndBy() = AtAndBy(createDatetime, createUsername.toDpsUser())

private fun ReleaseDetailsResponse.toResyncRelease(
  dpsId: UUID? = null,
  legacySequenceNumber: Int? = null,
  created: AtAndBy = audit.toCreatedAtAndBy(),
) = ResyncRelease(
  release = toSyncRelease(dpsId = dpsId, legacySequenceNumber = legacySequenceNumber),
  created = created,
  modified = audit.modifyDatetime?.let { AtAndBy(it, audit.modifyUserId!!.toDpsUser()) },
)
