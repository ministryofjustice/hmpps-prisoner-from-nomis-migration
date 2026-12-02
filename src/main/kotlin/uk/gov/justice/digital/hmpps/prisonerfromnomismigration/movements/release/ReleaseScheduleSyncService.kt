package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.movements.release

import com.microsoft.applicationinsights.TelemetryClient
import org.springframework.stereotype.Service
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.EventAudited
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.telemetryOf
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.trackEvent

private const val TELEMETRY_PREFIX = "releaseschedule-synchronisation"

@Service
class ReleaseScheduleSyncService(private val telemetryClient: TelemetryClient) {

  suspend fun releaseDetailsInserted(event: ReleaseDetailsEvent) = trackReceived("inserted", event)

  suspend fun releaseDetailsUpdated(event: ReleaseDetailsEvent) = trackReceived("updated", event)

  suspend fun releaseDetailsDeleted(event: ReleaseDetailsEvent) = trackReceived("deleted", event)

  private fun trackReceived(action: String, event: ReleaseDetailsEvent) {
    telemetryClient.trackEvent(
      "$TELEMETRY_PREFIX-$action-received",
      telemetryOf("bookingId" to event.bookingId, "offenderNo" to event.offenderIdDisplay),
    )
  }
}

data class ReleaseDetailsEvent(
  val bookingId: Long,
  val offenderIdDisplay: String,
  override val auditModuleName: String?,
) : EventAudited
