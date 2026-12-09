package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.advances

import com.microsoft.applicationinsights.TelemetryClient
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.core.ParameterizedTypeReference
import org.springframework.stereotype.Service
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.config.trackEvent
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.AdvanceEvent
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.FinanceDpsApiService
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.FinanceSynchronisationMessageType.RETRY_SYNCHRONISATION_ADVANCE_MAPPING
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.IdempotencyKeySupport
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.MoneySupport
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.model.AdvanceUpdateRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.model.SyncCreateAdvanceRecordRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.model.SyncCreateAdvanceRepayRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.model.SyncCreateAdvanceWriteOffRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.transactions.transactionTimestamp
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.TelemetryEnabled
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.telemetryOf
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.track
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.trackEvent
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.valuesAsStrings
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.integration.history.DuplicateErrorResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.AdvanceMappingDto
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.GeneralLedgerTransactionDto
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.OffenderTransactionDto
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.PrisonerAdvanceDto
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.service.InternalMessage
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.service.NotFoundException
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.service.SynchronisationQueueService
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.service.SynchronisationType
import java.util.UUID
import kotlin.collections.set

private const val TELEMETRY_PREFIX = "finance-advances-synchronisation"

@Service
class AdvancesSynchronisationService(
  private val nomisApiService: AdvancesNomisApiService,
  private val dpsApiService: FinanceDpsApiService,
  private val mappingService: AdvancesMappingService,
  private val queueService: SynchronisationQueueService,
  override val telemetryClient: TelemetryClient,
) : TelemetryEnabled {

  private companion object {
    val log: Logger = LoggerFactory.getLogger(this::class.java)
  }

  suspend fun resynchroniseAdvance(advanceId: Long) {
    val nomisAdvance = nomisApiService.getAdvanceOrNull(advanceId)
      ?: throw NotFoundException("advanceId $advanceId not found")

    val dpsAdvance = dpsApiService.createAdvance(nomisAdvance.toSyncAdvanceDto())
    mappingService.replaceOrCreateMapping(
      AdvanceMappingDto(
        nomisAdvanceId = nomisAdvance.id,
        dpsId = dpsAdvance.advanceId.toString(),
        mappingType = AdvanceMappingDto.MappingType.NOMIS_CREATED,
      ),
    )
  }

  suspend fun advanceInserted(event: AdvanceEvent) {
    val advanceId = event.offenderAdvanceId
    val telemetry = telemetryOf("nomisAdvanceId" to advanceId, "prisonNumber" to event.offenderIdDisplay)

    if (event.originatesInDpsOrHasMissingAudit) {
      telemetryClient.trackEvent("$TELEMETRY_PREFIX-created-skipped", telemetry)
      return
    }
    mappingService.getByNomisIdOrNull(nomisId = advanceId)?.also {
      telemetryClient.trackEvent(
        "$TELEMETRY_PREFIX-created-ignored",
        telemetry + ("dpsAdvanceId" to it.dpsId),
      )
    } ?: run {
      track("$TELEMETRY_PREFIX-created", telemetry) {
        nomisApiService.getAdvance(advanceId)
          .also { nomisAdvance ->
            val dpsAdvance = dpsApiService.createAdvance(nomisAdvance.toSyncAdvanceDto())
              .also {
                telemetry["dpsAdvanceId"] = it.advanceId
              }

            tryToCreateMapping(
              AdvanceMappingDto(
                nomisAdvanceId = nomisAdvance.id,
                dpsId = dpsAdvance.advanceId.toString(),
                mappingType = AdvanceMappingDto.MappingType.NOMIS_CREATED,
              ),
              telemetry,
            )
          }
      }
    }
  }

  suspend fun advanceUpdated(event: AdvanceEvent) {
    val nomisAdvanceId = event.offenderAdvanceId
    val telemetry = telemetryOf("nomisAdvanceId" to nomisAdvanceId, "prisonNumber" to event.offenderIdDisplay)

    if (event.originatesInDpsOrHasMissingAudit) {
      telemetryClient.trackEvent("$TELEMETRY_PREFIX-updated-skipped", telemetry)
      return
    }
    track("$TELEMETRY_PREFIX-updated", telemetry) {
      val mapping = mappingService.getByNomisId(nomisAdvanceId)
      telemetry["dpsAdvanceId"] = mapping.dpsId
      val nomisAdvance = nomisApiService.getAdvance(nomisAdvanceId)
      dpsApiService.updateAdvance(
        UUID.fromString(mapping.dpsId),
        AdvanceUpdateRequest(
          comment = nomisAdvance.comment,
          updatedBy = nomisAdvance.lastModifiedBy ?: nomisAdvance.createdBy,
        ),
      )
    }
  }

  suspend fun sendWriteOffAdvanceToDps(nomisTransaction: GeneralLedgerTransactionDto) {
    val telemetry = telemetryOf(
      "nomisTransactionId" to nomisTransaction.transactionId,
      "nomisTransactionEntrySequence" to nomisTransaction.transactionEntrySequence,
      "nomisGLEntrySequence" to nomisTransaction.generalLedgerEntrySequence,
      "amount" to nomisTransaction.amount,
      "transactionType" to nomisTransaction.type,
    )
    val deductionId = nomisTransaction.offenderDeductionId!!
    telemetry["offenderDeductionId"] = deductionId

    track("$TELEMETRY_PREFIX-updated", telemetry) {
      val advance = nomisApiService.getAdvanceByDeductionId(deductionId)
      val mapping = mappingService.getByNomisId(advance.id)
      telemetry["dpsAdvanceId"] = mapping.dpsId

      dpsApiService.writeOffAdvance(
        UUID.fromString(mapping.dpsId),
        request = SyncCreateAdvanceWriteOffRequest(
          writeOffDateTime = nomisTransaction.transactionTimestamp,
          writtenOffBy = nomisTransaction.lastModifiedBy ?: nomisTransaction.createdBy,
          writtenOffAmount = nomisTransaction.amount,
          isReversal = nomisTransaction.postingType == GeneralLedgerTransactionDto.PostingType.CR,
        ),
        idempotencyKey = IdempotencyKeySupport.genGLTransactionIdempotencyKey(
          transactionId = nomisTransaction.transactionId,
          entrySequence = nomisTransaction.transactionEntrySequence,
        ),
      )
    }
  }

  suspend fun sendRepaymentToDps(nomisTransaction: OffenderTransactionDto) {
    val telemetry = telemetryOf(
      "prisonNumber" to nomisTransaction.offenderNo,
      "nomisTransactionId" to nomisTransaction.transactionId,
      "nomisTransactionEntrySequence" to nomisTransaction.transactionEntrySequence,
      "nomisTransactionAmount" to nomisTransaction.amount,
      "nomisTransactionType" to nomisTransaction.type,
    )
    val deductionId = nomisTransaction.generalLedgerTransactions.first().offenderDeductionId!!
    telemetry["offenderDeductionId"] = deductionId
    track("$TELEMETRY_PREFIX-updated", telemetry) {
      val advance = nomisApiService.getAdvanceByDeductionId(deductionId)
      val mapping = mappingService.getByNomisId(advance.id)
      telemetry["dpsAdvanceId"] = mapping.dpsId

      with(nomisTransaction) {
        dpsApiService.repayAdvance(
          UUID.fromString(mapping.dpsId),
          SyncCreateAdvanceRepayRequest(
            transactionId = transactionId,
            entrySequence = transactionEntrySequence,
            amount = amount,
            caseloadId = caseloadId,
            description = description,
            createdBy = createdBy,
            createdAt = transactionTimestamp,
            isReversal = postingType == OffenderTransactionDto.PostingType.CR,
          ),
        )
      }
    }
  }

  private suspend fun tryToCreateMapping(
    mapping: AdvanceMappingDto,
    telemetry: Map<String, Any>,
  ) {
    try {
      createMapping(mapping)
    } catch (e: Exception) {
      log.error("Failed to create mapping for advance id ${mapping.nomisAdvanceId},${mapping.dpsId}", e)
      queueService.sendMessage(
        messageType = RETRY_SYNCHRONISATION_ADVANCE_MAPPING.name,
        synchronisationType = SynchronisationType.FINANCE,
        message = mapping,
        telemetryAttributes = telemetry.valuesAsStrings(),
      )
    }
  }

  suspend fun retryCreateMapping(retryMessage: InternalMessage<AdvanceMappingDto>) {
    createMapping(retryMessage.body)
    telemetryClient.trackEvent(
      "$TELEMETRY_PREFIX-mapping-created",
      retryMessage.telemetryAttributes,
    )
  }

  private suspend fun createMapping(mapping: AdvanceMappingDto) {
    val result = mappingService.createMapping(
      mapping,
      object : ParameterizedTypeReference<DuplicateErrorResponse<AdvanceMappingDto>>() {},
    )
    result.errorResponse?.moreInfo?.let { (duplicate, existing) ->
      telemetryClient.trackEvent(
        "$TELEMETRY_PREFIX-duplicate",
        mapOf(
          "existingDpsAdvanceId" to existing.dpsId,
          "existingNomisAdvanceId" to existing.nomisAdvanceId,
          "duplicateDpsAdvanceId" to duplicate.dpsId,
          "duplicateNomisAdvanceId" to duplicate.nomisAdvanceId,
        ),
      )
    }
  }
}

fun PrisonerAdvanceDto.toSyncAdvanceDto() = SyncCreateAdvanceRecordRequest(
  legacyPaymentProfileId = id,
  prisonNumber = prisonNumber,
  prisonID = caseloadId,
  amount = MoneySupport.penceToPounds(advanceAmount),
  repaymentStartDate = startDate.atStartOfDay(),
  repaymentAmount = MoneySupport.penceToPounds(repaymentAmount),
  reference = reference,
  comment = comment,
  status = SyncCreateAdvanceRecordRequest.Status.valueOf(status.name),
  createdOn = createDatetime,
  createdBy = createdBy,
  legacyInformationNumber = informationNumber,
  legacyTransactionId = advanceCreateTransactionId!!,
)
