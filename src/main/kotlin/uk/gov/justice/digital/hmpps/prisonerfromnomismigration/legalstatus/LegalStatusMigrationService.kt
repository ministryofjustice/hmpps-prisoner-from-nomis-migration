package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus

import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Service
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.readValue
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.config.trackEvent
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.data.MigrationContext
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.SuccessOrDuplicate
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.listeners.MigrationMessageType
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.ImprisonmentStatusMappingDto
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.ImprisonmentStatusMappingDto.MappingType.MIGRATED
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.PrisonNumberAndRootOffenderId
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.service.ByIdRangeMigrationService
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.service.ByLastId
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.service.MigrationMessage
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.service.MigrationPage
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.service.MigrationType
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.service.NomisApiService

@Service
class LegalStatusMigrationService(
  private val nomisApi: NomisApiService,
  private val legalStatusNomisApi: LegalStatusNomisApiService,
  private val dpsApi: LegalStatusDpsApiService,
  private val legalStatusMappingApi: LegalStatusMappingApiService,
  jsonMapper: JsonMapper,
  @Value($$"${legalstatus.page.size:1000}") pageSize: Long,
  @Value($$"${legalstatus.complete-check.delay-seconds}") completeCheckDelaySeconds: Int,
  @Value($$"${legalstatus.complete-check.retry-seconds:1}") completeCheckRetrySeconds: Int,
  @Value($$"${legalstatus.complete-check.count}") completeCheckCount: Int,
  @Value($$"${complete-check.scheduled-retry-seconds}") completeCheckScheduledRetrySeconds: Int,
) : ByIdRangeMigrationService<LegalStatusMigrationFilter, PrisonNumberAndRootOffenderId, LegalStatusMigrationMapping>(
  mappingService = legalStatusMappingApi,
  migrationType = MigrationType.LEGAL_STATUS,
  pageSize = pageSize,
  completeCheckDelaySeconds = completeCheckDelaySeconds,
  completeCheckCount = completeCheckCount,
  completeCheckRetrySeconds = completeCheckRetrySeconds,
  completeCheckScheduledRetrySeconds = completeCheckScheduledRetrySeconds,
  jsonMapper = jsonMapper,
) {
  private companion object {
    val log: Logger = LoggerFactory.getLogger(this::class.java)
  }

  override suspend fun getTotalNumberOfIds(migrationFilter: LegalStatusMigrationFilter): Long = if (migrationFilter.prisonerNumber.isNullOrBlank()) {
    nomisApi.getPrisonerIds(0, 1).totalElements
  } else {
    1L
  }

  override suspend fun getRangeOfIds(
    body: LegalStatusMigrationFilter,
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
    migrationFilter: LegalStatusMigrationFilter,
  ): List<PrisonNumberAndRootOffenderId> = if (migrationFilter.prisonerNumber.isNullOrBlank()) {
    nomisApi.getAllPrisonersInRange(firstId!!.rootOffenderId, lastId!!.rootOffenderId)
  } else {
    // A single prisoner migration trusts the input rather than calling nomis-prisoner-api
    listOf(PrisonNumberAndRootOffenderId(0, migrationFilter.prisonerNumber))
  }

  override suspend fun migrateNomisEntity(context: MigrationContext<PrisonNumberAndRootOffenderId>) {
    val offenderNo = context.body.prisonNumber
    val telemetry = mutableMapOf(
      "offenderNo" to offenderNo,
      "migrationId" to context.migrationId,
    )

    runCatching {
      val imprisonmentStatuses = legalStatusNomisApi.getImprisonmentStatuses(offenderNo)
      if (imprisonmentStatuses.isEmpty()) {
        publishTelemetry("ignored", telemetry.apply { this["reason"] = "The offender has no imprisonment statuses" })
        return
      }
      val response = dpsApi.migrateImprisonmentStatuses(offenderNo, imprisonmentStatuses.toMigrationRequest())
      val mapping = LegalStatusMigrationMapping(
        offenderNo = offenderNo,
        mappings = response.createdImprisonmentStatusIds.map {
          ImprisonmentStatusMappingDto(
            dpsId = it.dpsId,
            nomisBookingId = it.nomisBookingId,
            nomisSequenceNumber = it.nomisSequenceNumber.toInt(),
            mappingType = MIGRATED,
            label = context.migrationId,
          )
        },
      )
      createMappingOrOnFailureDo(context.migrationId, mapping) {
        log.error("Failed to create mappings for imprisonment statuses for prisoner $offenderNo", it)
        queueService.sendMessage(
          MigrationMessageType.RETRY_MIGRATION_MAPPING,
          MigrationContext(context = context, body = mapping),
        )
      }
      publishTelemetry("migrated", telemetry.apply { this["count"] = mapping.mappings.size.toString() })
    }.onFailure {
      publishTelemetry("failed", telemetry.apply { this["reason"] = it.message ?: "Unknown error" })
      throw it
    }
  }

  override suspend fun retryCreateMapping(context: MigrationContext<LegalStatusMigrationMapping>) {
    createMappingOrOnFailureDo(context.migrationId, context.body) { throw it }
  }

  private suspend fun createMappingOrOnFailureDo(
    migrationId: String,
    mapping: LegalStatusMigrationMapping,
    failureHandler: suspend (error: Throwable) -> Unit,
  ) {
    runCatching {
      legalStatusMappingApi.createMappings(mapping.mappings)
    }.onFailure {
      failureHandler(it)
    }.onSuccess {
      publishDuplicateTelemetry(it, migrationId, mapping)
    }
  }

  private fun publishDuplicateTelemetry(
    successOrDuplicate: SuccessOrDuplicate<ImprisonmentStatusMappingDto>,
    migrationId: String,
    mapping: LegalStatusMigrationMapping,
  ) {
    successOrDuplicate.errorResponse?.moreInfo?.let {
      publishTelemetry(
        "duplicate",
        mapOf(
          "offenderNo" to mapping.offenderNo,
          "migrationId" to migrationId,
          "duplicateDpsId" to it.duplicate.dpsId.toString(),
          "duplicateNomisBookingId" to it.duplicate.nomisBookingId.toString(),
          "duplicateNomisSequenceNumber" to it.duplicate.nomisSequenceNumber.toString(),
          "existingDpsId" to it.existing?.dpsId.toString(),
          "existingNomisBookingId" to it.existing?.nomisBookingId.toString(),
          "existingNomisSequenceNumber" to it.existing?.nomisSequenceNumber.toString(),
        ),
      )
    }
  }

  private fun publishTelemetry(type: String, telemetry: Map<String, String>) {
    telemetryClient.trackEvent("legalstatus-migration-entity-$type", telemetry)
  }

  // the mapping API does not yet support counting mappings by migration id
  override suspend fun getMigrationCount(migrationId: String): Long = 0

  override fun parseContextFilter(json: String): MigrationMessage<*, LegalStatusMigrationFilter> = jsonMapper.readValue(json)
  override fun parseContextPageFilter(json: String): MigrationMessage<*, MigrationPage<LegalStatusMigrationFilter, ByLastId<PrisonNumberAndRootOffenderId>>> = jsonMapper.readValue(json)
  override fun parseContextNomisId(json: String): MigrationMessage<*, PrisonNumberAndRootOffenderId> = jsonMapper.readValue(json)
  override fun parseContextMapping(json: String): MigrationMessage<*, LegalStatusMigrationMapping> = jsonMapper.readValue(json)
}

data class LegalStatusMigrationMapping(
  val offenderNo: String,
  val mappings: List<ImprisonmentStatusMappingDto>,
)
