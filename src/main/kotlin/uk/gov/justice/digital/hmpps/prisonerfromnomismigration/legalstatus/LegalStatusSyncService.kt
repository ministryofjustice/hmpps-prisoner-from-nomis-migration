package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus

import com.microsoft.applicationinsights.TelemetryClient
import org.springframework.stereotype.Service
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.EventAudited
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.telemetryOf
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.trackEvent

private const val TELEMETRY_PREFIX = "legalstatus-synchronisation"

@Service
class LegalStatusSyncService(private val telemetryClient: TelemetryClient) {

  suspend fun imprisonmentStatusInserted(event: ImprisonmentStatusEvent) = trackReceived("inserted", event)

  suspend fun imprisonmentStatusUpdated(event: ImprisonmentStatusEvent) = trackReceived("updated", event)

  suspend fun imprisonmentStatusDeleted(event: ImprisonmentStatusEvent) = trackReceived("deleted", event)

  private fun trackReceived(action: String, event: ImprisonmentStatusEvent) {
    telemetryClient.trackEvent(
      "$TELEMETRY_PREFIX-$action-received",
      telemetryOf("bookingId" to event.bookingId, "offenderNo" to event.offenderIdDisplay).apply {
        event.imprisonmentStatusSeq?.let { put("nomisSequence", it) }
      },
    )
  }
}

data class ImprisonmentStatusEvent(
  val bookingId: Long,
  val offenderIdDisplay: String,
  val imprisonmentStatusSeq: Long?,
  override val auditModuleName: String?,
) : EventAudited
