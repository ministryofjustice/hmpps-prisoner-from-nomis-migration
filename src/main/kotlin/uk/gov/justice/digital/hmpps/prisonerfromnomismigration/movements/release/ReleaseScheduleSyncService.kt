package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.movements.release

import com.microsoft.applicationinsights.TelemetryClient
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.EventAudited
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.TelemetryEnabled
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.originatesInDps
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.telemetryOf
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.track
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.trackEvent
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.valuesAsStrings
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.movements.release.ReleaseDetailsRetryMappingMessageTypes.RETRY_MAPPING_RELEASE_DETAILS
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.movements.toDpsUser
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.ReleaseDetailsMappingDto
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.ReleaseDetailsMappingDto.MappingType.NOMIS_CREATED
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.ReleaseDetailsResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.releaseschedule.model.SyncRelease
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.releaseschedule.model.SyncReleaseRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.releaseschedule.model.SyncUser
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.service.InternalMessage
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.service.SynchronisationQueueService
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.service.SynchronisationType
import java.util.UUID

private const val TELEMETRY_PREFIX = "releaseschedule-sync"

@Service
class ReleaseScheduleSyncService(
  private val nomisApiService: ReleaseScheduleNomisApiService,
  private val dpsApiService: ReleaseScheduleDpsApiService,
  private val mappingApiService: ReleaseScheduleMappingApiService,
  private val queueService: SynchronisationQueueService,
  override val telemetryClient: TelemetryClient,
) : TelemetryEnabled {
  private companion object {
    val log = LoggerFactory.getLogger(this::class.java)
  }

  /**
   * Always creates the release in DPS: when a prisoner returns to the same booking NOMIS deletes and recreates the
   * row, so the new DPS release replaces the mapping for the booking.
   */
  suspend fun releaseDetailsInserted(event: ReleaseDetailsEvent) {
    val telemetry = telemetryOf("offenderNo" to event.offenderIdDisplay, "bookingId" to event.bookingId)
    if (event.originatesInDps) {
      telemetryClient.trackEvent("$TELEMETRY_PREFIX-inserted-ignored", telemetry)
      return
    }
    track("$TELEMETRY_PREFIX-inserted", telemetry) {
      val dpsId = syncRelease(event).also { telemetry["dpsReleaseId"] = it }
      tryToCreateMapping(ReleaseDetailsMappingDto(event.bookingId, dpsId, NOMIS_CREATED), telemetry)
    }
  }

  suspend fun retryCreateMapping(retryMessage: InternalMessage<ReleaseDetailsMappingDto>) {
    if (createMapping(retryMessage.body, retryMessage.telemetryAttributes)) {
      telemetryClient.trackEvent("$TELEMETRY_PREFIX-mapping-retry-created", retryMessage.telemetryAttributes)
    }
  }

  private suspend fun tryToCreateMapping(mapping: ReleaseDetailsMappingDto, telemetry: MutableMap<String, Any>) {
    try {
      createMapping(mapping, telemetry)
    } catch (e: Exception) {
      log.error("Failed to create mapping for release details with NOMIS booking id ${mapping.nomisBookingId}", e)
      queueService.sendMessage(
        messageType = RETRY_MAPPING_RELEASE_DETAILS.name,
        synchronisationType = SynchronisationType.RELEASE_SCHEDULES,
        message = mapping,
        telemetryAttributes = telemetry.valuesAsStrings(),
      )
    }
  }

  /** Returns true if the mapping was created, false if it was a duplicate. */
  private suspend fun createMapping(mapping: ReleaseDetailsMappingDto, telemetry: Map<String, Any>): Boolean {
    val response = mappingApiService.upsertReleaseDetailsMapping(mapping)
    if (response.isError) {
      with(response.errorResponse!!.moreInfo) {
        telemetryClient.trackEvent(
          "$TELEMETRY_PREFIX-inserted-duplicate",
          telemetry + mapOf(
            "existingBookingId" to existing!!.nomisBookingId,
            "existingDpsId" to existing.dpsId,
            "duplicateBookingId" to duplicate.nomisBookingId,
            "duplicateDpsId" to duplicate.dpsId,
          ),
        )
      }
    }
    return !response.isError
  }

  suspend fun releaseDetailsUpdated(event: ReleaseDetailsEvent) {
    val telemetry = telemetryOf("offenderNo" to event.offenderIdDisplay, "bookingId" to event.bookingId)
    if (event.originatesInDps) {
      telemetryClient.trackEvent("$TELEMETRY_PREFIX-updated-ignored", telemetry)
      return
    }
    track("$TELEMETRY_PREFIX-updated", telemetry) {
      val dpsId = mappingApiService.getReleaseDetailsMappingOrNull(event.bookingId)?.dpsId
        ?.also { telemetry["dpsReleaseId"] = it }
        ?: throw IllegalStateException(
          "No mapping found when handling an update event for release details with booking id ${event.bookingId} - " +
            "hopefully messages are being processed out of order and this event will succeed on a retry once the " +
            "insert event is processed. Otherwise we need to understand why the original insert event was never processed.",
        )
      syncRelease(event, dpsId)
    }
  }

  private suspend fun syncRelease(event: ReleaseDetailsEvent, existingDpsId: UUID? = null): UUID = nomisApiService.getReleaseDetails(event.bookingId)
    .let { dpsApiService.syncRelease(event.offenderIdDisplay, it.toDpsRequest(existingDpsId)).dpsId }

  suspend fun releaseDetailsDeleted(event: ReleaseDetailsEvent) {
    telemetryClient.trackEvent(
      "$TELEMETRY_PREFIX-deleted-received",
      telemetryOf("bookingId" to event.bookingId, "offenderNo" to event.offenderIdDisplay),
    )
  }
}

internal fun ReleaseDetailsResponse.toSyncRelease(dpsId: UUID? = null, legacySequenceNumber: Int? = null) = SyncRelease(
  verified = verified,
  legacyBookingId = bookingId,
  legacySequenceNumber = legacySequenceNumber,
  dpsId = dpsId,
  releaseDate = releaseDate,
  reasonCode = reasonCode,
  statusCode = statusCode,
  comments = comments,
  approvedReleaseDate = approvedReleaseDate,
  autoReleaseDate = autoReleaseDate,
  dtoApprovedDate = dtoApprovedDate,
  dtoMidTermDate = dtoMidTermDate,
)

private fun ReleaseDetailsResponse.toDpsRequest(dpsId: UUID?): SyncReleaseRequest {
  val (occurredAt, username) = audit.modifyDatetime
    ?.let { audit.modifyDatetime to audit.modifyUserId!! }
    ?: (audit.createDatetime to audit.createUsername)
  return SyncReleaseRequest(
    occurredAt = occurredAt,
    syncUser = SyncUser(username.toDpsUser(), userActiveCaseloadId),
    release = toSyncRelease(dpsId),
  )
}

data class ReleaseDetailsEvent(
  val bookingId: Long,
  val offenderIdDisplay: String,
  override val auditModuleName: String?,
) : EventAudited
