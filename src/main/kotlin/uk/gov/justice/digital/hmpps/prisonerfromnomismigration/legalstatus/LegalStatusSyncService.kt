package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus

import com.microsoft.applicationinsights.TelemetryClient
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.data.NomisBookingDeletedEvent
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.data.PrisonerBookingMovedDomainEvent
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.data.PrisonerMergeDomainEvent
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.EventAudited
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.SuccessOrDuplicate
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.TelemetryEnabled
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.telemetryOf
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.track
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.trackEvent
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.valuesAsStrings
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus.model.SyncMigrationCreateImprisonmentStatusesRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.listeners.SynchronisationMessageType.RETRY_SYNCHRONISATION_MAPPING
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.ImprisonmentStatusMappingDto
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.service.InternalMessage
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.service.SynchronisationQueueService
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.service.SynchronisationType

private const val TELEMETRY_PREFIX = "legalstatus-synchronisation"

@Service
class LegalStatusSyncService(
  override val telemetryClient: TelemetryClient,
  private val nomisApiService: LegalStatusNomisApiService,
  private val dpsApiService: LegalStatusDpsApiService,
  private val mappingApiService: LegalStatusMappingApiService,
  private val queueService: SynchronisationQueueService,
) : TelemetryEnabled {
  private companion object {
    val log: Logger = LoggerFactory.getLogger(this::class.java)
  }

  suspend fun imprisonmentStatusInserted(event: ImprisonmentStatusEvent) {
    val telemetryName = "$TELEMETRY_PREFIX-created"
    val telemetry = event.asTelemetry()
    if (event.originatesInDps) {
      telemetryClient.trackEvent("$telemetryName-skipped", telemetry)
      return
    }
    val mapping = mappingApiService.getByNomisIdOrNull(event.bookingId, event.imprisonmentStatusSeq.toInt())
    if (mapping != null) {
      telemetry["dpsImprisonmentStatusId"] = mapping.dpsId
      telemetryClient.trackEvent("$telemetryName-ignored", telemetry)
      return
    }
    track(telemetryName, telemetry) {
      val nomisImprisonmentStatus = nomisApiService.getImprisonmentStatus(event.bookingId, event.imprisonmentStatusSeq)
      val dpsImprisonmentStatus = dpsApiService.createImprisonmentStatus(nomisImprisonmentStatus.toSyncCreateRequest())
      telemetry["dpsImprisonmentStatusId"] = dpsImprisonmentStatus.id
      tryToCreateMapping(
        ImprisonmentStatusMappingDto(
          dpsId = dpsImprisonmentStatus.id,
          nomisBookingId = event.bookingId,
          nomisSequenceNumber = event.imprisonmentStatusSeq.toInt(),
          mappingType = ImprisonmentStatusMappingDto.MappingType.NOMIS_CREATED,
        ),
        telemetry,
      )
    }
  }

  suspend fun imprisonmentStatusUpdated(event: ImprisonmentStatusEvent) {
    val telemetryName = "$TELEMETRY_PREFIX-updated"
    val telemetry = event.asTelemetry()
    if (event.originatesInDps) {
      telemetryClient.trackEvent("$telemetryName-skipped", telemetry)
      return
    }
    track(telemetryName, telemetry) {
      val mapping = mappingApiService.getByNomisId(event.bookingId, event.imprisonmentStatusSeq.toInt())
      telemetry["dpsImprisonmentStatusId"] = mapping.dpsId
      val nomisImprisonmentStatus = nomisApiService.getImprisonmentStatus(event.bookingId, event.imprisonmentStatusSeq)
      dpsApiService.updateImprisonmentStatus(mapping.dpsId, nomisImprisonmentStatus.toSyncUpdateRequest())
    }
  }

  suspend fun imprisonmentStatusDeleted(event: ImprisonmentStatusEvent) {
    val telemetryName = "$TELEMETRY_PREFIX-deleted"
    val telemetry = event.asTelemetry()
    val mapping = mappingApiService.getByNomisIdOrNull(event.bookingId, event.imprisonmentStatusSeq.toInt())
    if (mapping == null) {
      telemetryClient.trackEvent("$telemetryName-ignored", telemetry)
      return
    }
    track(telemetryName, telemetry) {
      telemetry["dpsImprisonmentStatusId"] = mapping.dpsId
      dpsApiService.deleteImprisonmentStatus(mapping.dpsId)
      tryToDeleteMapping(event, telemetry)
    }
  }

  private suspend fun tryToDeleteMapping(event: ImprisonmentStatusEvent, telemetry: MutableMap<String, Any>) = runCatching {
    mappingApiService.deleteByNomisId(event.bookingId, event.imprisonmentStatusSeq.toInt())
  }.onFailure { e ->
    telemetryClient.trackEvent("$TELEMETRY_PREFIX-mapping-deleted-failed", telemetry)
    log.warn("Unable to delete mapping for imprisonment status booking ${event.bookingId}, sequence ${event.imprisonmentStatusSeq}. Please delete manually", e)
  }

  suspend fun prisonerMerged(event: PrisonerMergeDomainEvent) {
    val offenderNo = event.additionalInformation.nomsNumber
    val removedOffenderNo = event.additionalInformation.removedNomsNumber
    val telemetry = telemetryOf(
      "offenderNo" to offenderNo,
      "removedOffenderNo" to removedOffenderNo,
      "bookingId" to event.additionalInformation.bookingId,
    )
    track("$TELEMETRY_PREFIX-merge", telemetry) {
      // the removed prisoner no longer exists in NOMIS so send an empty list to remove all their imprisonment statuses
      dpsApiService.createImprisonmentStatuses(
        removedOffenderNo,
        SyncMigrationCreateImprisonmentStatusesRequest(imprisonmentStatuses = emptyList()),
      )
      telemetry["imprisonmentStatusCount"] = synchronisePrisonerImprisonmentStatuses(offenderNo)
    }
  }

  suspend fun prisonerBookingMoved(event: PrisonerBookingMovedDomainEvent) {
    val movedFromOffenderNo = event.additionalInformation.movedFromNomsNumber
    val movedToOffenderNo = event.additionalInformation.movedToNomsNumber
    val telemetry = telemetryOf(
      "bookingId" to event.additionalInformation.bookingId,
      "movedFromOffenderNo" to movedFromOffenderNo,
      "movedToOffenderNo" to movedToOffenderNo,
    )
    track("$TELEMETRY_PREFIX-booking-moved", telemetry) {
      telemetry["movedFromImprisonmentStatusCount"] = synchronisePrisonerImprisonmentStatuses(movedFromOffenderNo)
      telemetry["movedToImprisonmentStatusCount"] = synchronisePrisonerImprisonmentStatuses(movedToOffenderNo)
    }
  }

  suspend fun bookingDeleted(event: NomisBookingDeletedEvent) {
    val telemetry = telemetryOf(
      "bookingId" to event.bookingId,
      "offenderNo" to event.offenderIdDisplay,
    )
    track("$TELEMETRY_PREFIX-booking-deleted", telemetry) {
      telemetry["imprisonmentStatusCount"] = synchronisePrisonerImprisonmentStatuses(event.offenderIdDisplay)
    }
  }

  // sync version of LegalStatusMigrationService.migrateNomisEntity, used by merge, booking moved and booking deleted
  // returns the number of imprisonment statuses synchronised
  suspend fun synchronisePrisonerImprisonmentStatuses(offenderNo: String): Int {
    val imprisonmentStatuses = nomisApiService.getImprisonmentStatuses(offenderNo)
    val response =
      dpsApiService.createImprisonmentStatuses(offenderNo, imprisonmentStatuses.toCreateImprisonmentStatusesRequest())
    val mappings = response.createdImprisonmentStatusIds.map {
      ImprisonmentStatusMappingDto(
        dpsId = it.dpsId,
        nomisBookingId = it.nomisBookingId,
        nomisSequenceNumber = it.nomisSequenceNumber.toInt(),
        mappingType = ImprisonmentStatusMappingDto.MappingType.NOMIS_CREATED,
      )
    }
    // if fails this will force a retry of the whole batch, which is acceptable as it is all idempotent
    createMappings(mappings)
    return mappings.size
  }

  suspend fun retryCreateMapping(retryMessage: InternalMessage<ImprisonmentStatusMappingDto>) {
    createMapping(retryMessage.body)
    telemetryClient.trackEvent("$TELEMETRY_PREFIX-mapping-created", retryMessage.telemetryAttributes)
  }

  private suspend fun createMappings(mappings: List<ImprisonmentStatusMappingDto>) {
    mappingApiService.createMappings(mappings).takeIf { it.isError }?.also { trackDuplicate(it) }
  }

  private suspend fun tryToCreateMapping(mapping: ImprisonmentStatusMappingDto, telemetry: Map<String, Any>) {
    try {
      createMapping(mapping)
    } catch (e: Exception) {
      log.error("Failed to create mapping for imprisonment status booking ${mapping.nomisBookingId}, sequence ${mapping.nomisSequenceNumber}", e)
      queueService.sendMessage(
        messageType = RETRY_SYNCHRONISATION_MAPPING.name,
        synchronisationType = SynchronisationType.LEGAL_STATUS,
        message = mapping,
        telemetryAttributes = telemetry.valuesAsStrings(),
      )
    }
  }

  private suspend fun createMapping(mapping: ImprisonmentStatusMappingDto) {
    mappingApiService.createMapping(mapping).takeIf { it.isError }?.also { trackDuplicate(it) }
  }

  private fun trackDuplicate(result: SuccessOrDuplicate<ImprisonmentStatusMappingDto>) {
    with(result.errorResponse!!.moreInfo) {
      telemetryClient.trackEvent(
        "from-nomis-sync-legalstatus-duplicate",
        telemetryOf(
          "duplicateNomisBookingId" to duplicate.nomisBookingId,
          "duplicateNomisSequenceNumber" to duplicate.nomisSequenceNumber,
          "duplicateDpsImprisonmentStatusId" to duplicate.dpsId,
        ).apply {
          existing?.let {
            put("existingNomisBookingId", it.nomisBookingId)
            put("existingNomisSequenceNumber", it.nomisSequenceNumber)
            put("existingDpsImprisonmentStatusId", it.dpsId)
          }
        },
      )
    }
  }
}

data class ImprisonmentStatusEvent(
  val bookingId: Long,
  val offenderIdDisplay: String,
  val imprisonmentStatusSeq: Long,
  override val auditModuleName: String?,
) : EventAudited

private fun ImprisonmentStatusEvent.asTelemetry() = telemetryOf(
  "bookingId" to bookingId,
  "offenderNo" to offenderIdDisplay,
  "nomisSequence" to imprisonmentStatusSeq,
)
