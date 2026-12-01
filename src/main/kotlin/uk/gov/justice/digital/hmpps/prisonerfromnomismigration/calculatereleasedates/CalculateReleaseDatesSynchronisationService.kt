package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.calculatereleasedates

import com.microsoft.applicationinsights.TelemetryClient
import org.springframework.stereotype.Service
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.calculatereleasedates.model.LegacySentenceCalculationToCrdsMappingResult
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.TelemetryEnabled
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.telemetryOf
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.track
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.trackEvent

private const val TELEMETRY_PREFIX = "calculatereleasedates-synchronisation-sentence-calculation"

@Service
class CalculateReleaseDatesSynchronisationService(
  override val telemetryClient: TelemetryClient,
  private val nomisApiService: CalculateReleaseDatesNomisApiService,
  private val dpsApiService: CalculateReleaseDatesApiService,
) : TelemetryEnabled {

  suspend fun sentenceCalculationInserted(event: SentenceCalculationEvent) {
    val telemetry = event.toTelemetry()
    if (event.originatesInDps) {
      telemetryClient.trackEvent("$TELEMETRY_PREFIX-created-skipped", telemetry)
    } else {
      track("$TELEMETRY_PREFIX-created", telemetry) {
        val calculation = nomisApiService.getSentenceCalculation(event.sentenceCalculationId)
        dpsApiService.syncNew(calculation.toLegacySentenceCalculation())
          .also { telemetry.addCrdsCalculationId(it) }
      }
    }
  }

  suspend fun sentenceCalculationUpdated(event: SentenceCalculationEvent) {
    val telemetry = event.toTelemetry()
    if (event.originatesInDps) {
      telemetryClient.trackEvent("$TELEMETRY_PREFIX-updated-skipped", telemetry)
    } else {
      track("$TELEMETRY_PREFIX-updated", telemetry) {
        val calculation = nomisApiService.getSentenceCalculation(event.sentenceCalculationId)
        dpsApiService.syncUpdated(calculation.toLegacySentenceCalculation())
          .also { telemetry.addCrdsCalculationId(it) }
      }
    }
  }

  suspend fun sentenceCalculationDeleted(event: SentenceCalculationEvent) {
    val telemetry = event.toTelemetry()
    if (event.originatesInDps) {
      telemetryClient.trackEvent("$TELEMETRY_PREFIX-deleted-skipped", telemetry)
    } else {
      track("$TELEMETRY_PREFIX-deleted", telemetry) {
        dpsApiService.syncDeleted(event.sentenceCalculationId)
      }
    }
  }

  private fun SentenceCalculationEvent.toTelemetry() = telemetryOf(
    "offenderNo" to offenderIdDisplay,
    "bookingId" to bookingId,
    "nomisCalculationId" to sentenceCalculationId,
  )

  private fun MutableMap<String, Any>.addCrdsCalculationId(result: LegacySentenceCalculationToCrdsMappingResult) {
    result.crdsCalculationId?.let { this["crdsCalculationId"] = it }
  }
}
