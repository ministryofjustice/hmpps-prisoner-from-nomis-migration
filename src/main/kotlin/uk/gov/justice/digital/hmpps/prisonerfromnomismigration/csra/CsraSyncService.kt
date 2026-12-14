package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.csra

import com.microsoft.applicationinsights.TelemetryClient
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.core.ParameterizedTypeReference
import org.springframework.stereotype.Service
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.config.trackEvent
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.csra.model.CsraSyncRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.csra.model.SyncResult
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.data.PrisonerBookingMovedDomainEvent
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.data.PrisonerMergeDomainEvent
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.TelemetryEnabled
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.telemetryOf
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.track
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.trackEvent
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.valuesAsStrings
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.integration.history.DuplicateErrorResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.listeners.SynchronisationMessageType
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.listeners.SynchronisationMessageType.RETRY_SYNCHRONISATION_MAPPING
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.CsraMappingDto
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.CsraGetDto
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.service.InternalMessage
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.service.SynchronisationQueueService
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.service.SynchronisationType
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.service.Telemetry
import java.time.LocalDateTime
import java.util.UUID

private const val TELEMETRY_PREFIX = "csra-synchronisation"

@Service
class CsraSyncService(
  private val csraNomisApiService: CsraNomisApiService,
  private val csraDpsApiService: CsraDpsApiService,
  private val csraMappingApiService: CsraMappingApiService,
  override val telemetryClient: TelemetryClient,
  private val queueService: SynchronisationQueueService,
) : TelemetryEnabled {
  private companion object {
    val log: Logger = LoggerFactory.getLogger(this::class.java)
  }

  suspend fun create(event: AssessmentEvent) {
    val telemetryName = "$TELEMETRY_PREFIX-created"
    val (_, _, offenderIdDisplay, bookingId, assessmentSeq, assessmentType) = event
    val telemetry = telemetryOf(
      "bookingId" to bookingId.toString(),
      "sequence" to assessmentSeq.toString(),
      "offenderNo" to offenderIdDisplay,
      "assessmentType" to assessmentType.toString(),
    )
    if (assessmentType == "CATEGORY") {
      telemetryClient.trackEvent("$telemetryName-skipped-category", telemetry)
      return
    }
    if (event.originatesInDpsOrHasMissingAudit) {
      telemetryClient.trackEvent("$telemetryName-skipped", telemetry)
      return
    }
    track(telemetryName, telemetry) {
      val nomisCsra = csraNomisApiService.getCsraOrNull(event.bookingId, event.assessmentSeq)
      val mapping = csraMappingApiService.getMappingByNomisIdOrNull(bookingId, assessmentSeq)
      if (nomisCsra == null) {
        telemetry["nomis-exists"] = "false"
        if (mapping == null) {
          // ignore, as this is a 'ghost' creation + deletion of a CSRA in NOMIS in same transaction
          telemetry["mapping-exists"] = "false"
          telemetry["ignored"] = "no-nomis-csra-and-no-mapping"
        } else {
          // ignore, as this is a mapping for a CSRA that has been deleted in NOMIS
          telemetry["mapping-exists"] = "true"
          telemetry["dpsCsraId"] = mapping.dpsCsraId
          telemetry["ignored"] = "no-nomis-csra-but-mapping-exists"
        }
      } else {
        telemetry["nomis-exists"] = "true"
        if (mapping == null) {
          telemetry["mapping-exists"] = "false"
          doCreate(event, nomisCsra, telemetry)
        } else {
          // CSRA has been replaced: Do an update to overwrite the old CSRA in DPS
          telemetry["mapping-exists"] = "true"
          telemetry["dpsCsraId"] = mapping.dpsCsraId
          csraDpsApiService.sync(
            offenderIdDisplay,
            CsraSyncRequest(review = nomisCsra.toDPSCsra(), csraReviewId = UUID.fromString(mapping.dpsCsraId)),
          )
        }
      }
    }
  }

  private suspend fun doCreate(
    event: AssessmentEvent,
    nomisCsra: CsraGetDto,
    telemetry: MutableMap<String, Any>,
  ): SyncResult = csraDpsApiService.sync(event.offenderIdDisplay, CsraSyncRequest(nomisCsra.toDPSCsra()))
    .apply {
      if (!this.created) {
        throw IllegalStateException("Csra ${event.bookingId} already exists in DPS")
// probably redundant as this just depends on sending a UUID
      }
      telemetry["dpsCsraId"] = this.csraReviewId.toString()
      tryToCreateMapping(event, this.csraReviewId.toString(), telemetry)
        .also { mappingCreateResult ->
          if (mappingCreateResult == MappingResponse.MAPPING_FAILED) {
            telemetry["mapping"] = "initial-failure"
          }
        }
    }

  suspend fun update(event: AssessmentEvent) {
    val telemetryName = "$TELEMETRY_PREFIX-updated"
    val (_, _, offenderIdDisplay, bookingId, assessmentSeq, assessmentType) = event
    val telemetry = telemetryOf(
      "bookingId" to bookingId.toString(),
      "sequence" to assessmentSeq.toString(),
      "offenderNo" to offenderIdDisplay,
      "assessmentType" to assessmentType.toString(),
    )
    if (assessmentType == "CATEGORY") {
      telemetryClient.trackEvent("$telemetryName-skipped-category", telemetry)
      return
    }
    if (event.originatesInDpsOrHasMissingAudit) {
      telemetryClient.trackEvent("$telemetryName-skipped", telemetry)
      return
    }
    track(telemetryName, telemetry) {
      val nomisData = csraNomisApiService.getCsra(bookingId, assessmentSeq)
      val mapping = csraMappingApiService.getMappingByNomisId(bookingId, assessmentSeq)
      telemetry["dpsCsraId"] = mapping.dpsCsraId
      csraDpsApiService.sync(
        offenderIdDisplay,
        CsraSyncRequest(review = nomisData.toDPSCsra(), csraReviewId = UUID.fromString(mapping.dpsCsraId)),
      )
    }
  }

  suspend fun delete(event: AssessmentEvent) {
    val telemetryName = "$TELEMETRY_PREFIX-deleted"
    val (_, _, offenderIdDisplay, bookingId, assessmentSeq, assessmentType) = event
    val telemetry = telemetryOf(
      "bookingId" to bookingId.toString(),
      "sequence" to assessmentSeq.toString(),
      "offenderNo" to offenderIdDisplay,
      "assessmentType" to assessmentType.toString(),
    )
    if (event.assessmentType == "CATEGORY") {
      telemetryClient.trackEvent("$telemetryName-skipped-category", telemetry)
      return
    }
    if (event.originatesInDpsOrHasMissingAudit) {
      telemetryClient.trackEvent("$telemetryName-skipped", telemetry)
      return
    }

    track(telemetryName, telemetry) {
      val nomisCsra = csraNomisApiService.getCsraOrNull(event.bookingId, event.assessmentSeq)
      val mapping = csraMappingApiService.getMappingByNomisIdOrNull(bookingId, assessmentSeq)
      if (nomisCsra == null) {
        telemetry["nomis-exists"] = "false"
        if (mapping == null) {
          // ignore, as this is a 'ghost' creation + deletion of a CSRA in NOMIS in same transaction
          telemetry["mapping-exists"] = "false"
          telemetry["ignored"] = "no-nomis-csra-and-no-mapping"
        } else {
          telemetry["mapping-exists"] = "true"
          telemetry["dpsCsraId"] = mapping.dpsCsraId
          TODO() // should not be needed ... except in scripts ? But booking-deleted should handle that?
        }
      } else {
        telemetry["nomis-exists"] = "true"
        if (mapping == null) {
          telemetry["mapping-exists"] = "false"
          throw IllegalStateException("CSRA found in NOMIS but no mapping for bookingId=${event.bookingId}, sequence=${event.assessmentSeq}")
        } else {
          // CSRA has been replaced: an update is needed
          telemetry["mapping-exists"] = "true"
          telemetry["dpsCsraId"] = mapping.dpsCsraId
          csraDpsApiService.sync(
            offenderIdDisplay,
            CsraSyncRequest(review = nomisCsra.toDPSCsra(), csraReviewId = UUID.fromString(mapping.dpsCsraId)),
          )
        }
      }
    }
  }

  suspend fun handlePrisonerMerged(event: PrisonerMergeDomainEvent) {
    val telemetryName = "$TELEMETRY_PREFIX-prisoner-merged"
    val (nomsNumber, removedNomsNumber, bookingId) = event.additionalInformation
    val telemetry = telemetryOf(
      "bookingId" to bookingId.toString(),
      "nomsNumber" to nomsNumber,
      "removedNomsNumber" to removedNomsNumber,
    )
    track(telemetryName, telemetry) {
      csraMappingApiService.updateMappingsByNomisId(removedNomsNumber, nomsNumber)

      // Also find any csras that have been copied to the new booking and sync them to DPS

      // get from nomis for this booking id and where audit module name is 'MERGE', and no mapping exists
      val mergeCsras = csraNomisApiService.getCsras(nomsNumber).csras
        .filter { it.bookingId == bookingId && it.auditModuleName == "MERGE" }
        .filter { csraMappingApiService.getMappingByNomisIdOrNull(it.bookingId, it.sequence) == null }
      mergeCsras.forEach {
        doCreate(
          AssessmentEvent(
            eventType = "prison-offender-events.prisoner.merged",
            eventDatetime = LocalDateTime.now(),
            offenderIdDisplay = nomsNumber,
            bookingId = it.bookingId,
            assessmentSeq = it.sequence,
          ),
          nomisCsra = it,
          telemetry = telemetry,
        )
        telemetry["merge-csra-${it.sequence}-dpsCsraId"] = telemetry["dpsCsraId"]!!
      }
      telemetry.remove("dpsCsraId")
    }
  }

  suspend fun handleBookingMoved(prisonerMergeEvent: PrisonerBookingMovedDomainEvent) {
    val (movedToNomsNumber, movedFromNomsNumber, bookingId) = prisonerMergeEvent.additionalInformation

    val telemetry = telemetryOf(
      "bookingId" to bookingId.toString(),
      "movedToNomsNumber" to movedToNomsNumber,
      "movedFromNomsNumber" to movedFromNomsNumber,
    )
    track("csra-booking-moved", telemetry) {
      val csras = csraMappingApiService.updateMappingsByBookingId(bookingId, movedFromNomsNumber, movedToNomsNumber)
      val idsToResynchronise = csras.map { UUID.fromString(it.dpsCsraId) }
      telemetry["count"] = idsToResynchronise.size

      queueService.sendMessage(
        messageType = SynchronisationMessageType.RESYNCHRONISE_MOVE_BOOKING_TARGET.name,
        synchronisationType = SynchronisationType.CSRAS,
        message = CsraMoveBookingMessage(
          movedFromNomsNumber = movedFromNomsNumber,
          movedToNomsNumber = movedToNomsNumber,
          csraIds = idsToResynchronise,
        ),
        telemetryAttributes = telemetry.valuesAsStrings(),
      )
    }
  }

  suspend fun moveCsras(message: InternalMessage<CsraMoveBookingMessage>) {
    val (movedFromNomsNumber, movedToNomsNumber, csraIds) = message.body
    csraDpsApiService.moveCsras(movedFromNomsNumber, movedToNomsNumber, csras = csraIds)
    telemetryClient.trackEvent("csra-booking-moved-resynchronise-success", message.telemetryAttributes)
  }

  enum class MappingResponse {
    MAPPING_CREATED,
    MAPPING_FAILED,
  }

  private suspend fun tryToCreateMapping(event: AssessmentEvent, csraId: String, telemetry: Telemetry): MappingResponse {
    val mapping = CsraMappingDto(
      dpsCsraId = csraId,
      nomisBookingId = event.bookingId,
      nomisSequence = event.assessmentSeq,
      offenderNo = event.offenderIdDisplay,
      mappingType = CsraMappingDto.MappingType.NOMIS_CREATED,
    )
    try {
      createMapping(mapping)
      return MappingResponse.MAPPING_CREATED
    } catch (e: Exception) {
      log.error(
        "Failed to create mapping for dpsCsra id $csraId, booking ${event.bookingId}, seq ${event.assessmentSeq}, assessment ${event.assessmentSeq}",
        e,
      )
      telemetry["original-error"] = e.message ?: e.javaClass.name
      queueService.sendMessage(
        messageType = RETRY_SYNCHRONISATION_MAPPING.name,
        synchronisationType = SynchronisationType.CSRAS,
        message = mapping,
        telemetryAttributes = telemetry.valuesAsStrings(),
      )
      return MappingResponse.MAPPING_FAILED
    }
  }

  private suspend fun createMapping(mapping: CsraMappingDto) {
    csraMappingApiService.createMapping(
      mapping,
      object : ParameterizedTypeReference<DuplicateErrorResponse<CsraMappingDto>>() {},
    ).also {
      if (it.isError) {
        val duplicateErrorDetails = (it.errorResponse!!).moreInfo
        telemetryClient.trackEvent(
          "csra-from-nomis-sync-duplicate",
          mapOf(
            "duplicateDpsCsraId" to duplicateErrorDetails.duplicate.dpsCsraId,
            "duplicateBookingId" to duplicateErrorDetails.duplicate.nomisBookingId.toString(),
            "duplicateSequence" to duplicateErrorDetails.duplicate.nomisSequence.toString(),
            "existingDpsCsraId" to duplicateErrorDetails.existing.dpsCsraId,
            "existingBookingId" to duplicateErrorDetails.existing.nomisBookingId.toString(),
            "existingSequence" to duplicateErrorDetails.existing.nomisSequence.toString(),
          ),
        )
      }
    }
  }

  suspend fun retryCreateMapping(retryMessage: InternalMessage<CsraMappingDto>) {
    try {
      createMapping(retryMessage.body)
      telemetryClient.trackEvent("csra-mapping-created-success", retryMessage.telemetryAttributes)
    } catch (e: Exception) {
      telemetryClient.trackEvent(
        "csra-mapping-created-failure",
        retryMessage.telemetryAttributes + ("error" to (e.message ?: e.javaClass.name)),
      )
      throw e
    }
  }
}

data class CsraMoveBookingMessage(
  val movedFromNomsNumber: String,
  val movedToNomsNumber: String,
  val csraIds: List<UUID>,
)
