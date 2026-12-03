package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.movements.release

import com.microsoft.applicationinsights.TelemetryClient
import org.springframework.stereotype.Service
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.EventAudited
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.TelemetryEnabled
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.originatesInDps
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.telemetryOf
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.track
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.trackEvent
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.movements.toDpsUser
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.ReleaseDetailsMappingDto
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.ReleaseDetailsMappingDto.MappingType.NOMIS_CREATED
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.ReleaseDetailsResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.releaseschedule.model.SyncRelease
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.releaseschedule.model.SyncReleaseRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.releaseschedule.model.SyncUser

private const val TELEMETRY_PREFIX = "releaseschedule-sync"

@Service
class ReleaseScheduleSyncService(
  private val nomisApiService: ReleaseScheduleNomisApiService,
  private val dpsApiService: ReleaseScheduleDpsApiService,
  private val mappingApiService: ReleaseScheduleMappingApiService,
  override val telemetryClient: TelemetryClient,
) : TelemetryEnabled {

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
      val nomisReleaseDetails = nomisApiService.getReleaseDetails(event.bookingId)
      val dpsId = dpsApiService.syncRelease(event.offenderIdDisplay, nomisReleaseDetails.toDpsRequest()).dpsId
        .also { telemetry["dpsReleaseId"] = it }
      mappingApiService.upsertReleaseDetailsMapping(
        ReleaseDetailsMappingDto(event.bookingId, dpsId, NOMIS_CREATED),
      )
    }
  }

  suspend fun releaseDetailsUpdated(event: ReleaseDetailsEvent) = trackReceived("updated", event)

  suspend fun releaseDetailsDeleted(event: ReleaseDetailsEvent) = trackReceived("deleted", event)

  private fun trackReceived(action: String, event: ReleaseDetailsEvent) {
    telemetryClient.trackEvent(
      "$TELEMETRY_PREFIX-$action-received",
      telemetryOf("bookingId" to event.bookingId, "offenderNo" to event.offenderIdDisplay),
    )
  }
}

private fun ReleaseDetailsResponse.toDpsRequest(): SyncReleaseRequest {
  val (occurredAt, username) = audit.modifyDatetime
    ?.let { audit.modifyDatetime to audit.modifyUserId!! }
    ?: (audit.createDatetime to audit.createUsername)
  return SyncReleaseRequest(
    occurredAt = occurredAt,
    syncUser = SyncUser(username.toDpsUser(), userActiveCaseloadId),
    release = SyncRelease(
      verified = verified,
      legacyBookingId = bookingId,
      legacySequenceNumber = null,
      dpsId = null,
      releaseDate = releaseDate,
      reasonCode = reasonCode,
      statusCode = statusCode,
      comments = comments,
      approvedReleaseDate = approvedReleaseDate,
      autoReleaseDate = autoReleaseDate,
      dtoApprovedDate = dtoApprovedDate,
      dtoMidTermDate = dtoMidTermDate,
    ),
  )
}

data class ReleaseDetailsEvent(
  val bookingId: Long,
  val offenderIdDisplay: String,
  override val auditModuleName: String?,
) : EventAudited
