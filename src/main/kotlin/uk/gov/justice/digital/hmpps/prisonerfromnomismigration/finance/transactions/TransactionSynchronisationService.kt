package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.transactions

import com.microsoft.applicationinsights.TelemetryClient
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.core.ParameterizedTypeReference
import org.springframework.stereotype.Service
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.config.trackEvent
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.FinanceDpsApiService
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.FinanceNomisApiService
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.GLTransactionEvent
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.TransactionEvent
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.advances.AdvancesSynchronisationService
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.model.SyncOffenderTransactionRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.model.SyncTransactionReceipt
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.integration.history.DuplicateErrorResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.listeners.SynchronisationMessageType
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.listeners.SynchronisationMessageType.RETRY_SYNCHRONISATION_MAPPING
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.TransactionMappingDto
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.GeneralLedgerTransactionDto
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.OffenderTransactionDto
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.persistence.repository.TransactionIdBufferRepository
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.service.InternalMessage
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.service.NotFoundException
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.service.SynchronisationQueueService
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.service.SynchronisationType
import java.math.BigDecimal
import java.util.UUID

@Service
class TransactionSynchronisationService(
  private val nomisApiService: FinanceNomisApiService,
  private val advancesSynchronisationService: AdvancesSynchronisationService,
  private val transactionMappingService: TransactionMappingApiService,
  private val financeService: FinanceDpsApiService,
  private val telemetryClient: TelemetryClient,
  private val queueService: SynchronisationQueueService,
  private val transactionIdBufferRepository: TransactionIdBufferRepository,
  @Value($$"${finance.transactions.forwardingDelaySeconds}")
  private val forwardingDelaySeconds: Int,
  @Value($$"${offender_transactions.process.hold:false}") private val processHoldTransaction: Boolean,
  @Value($$"${offender_transactions.process.advances:false}") private val processAdvanceTransaction: Boolean,
) {
  private companion object {
    val log: Logger = LoggerFactory.getLogger(this::class.java)
  }

  suspend fun transactionIdCheck(event: TransactionEvent, requestId: UUID, eventType: String = "created") {
    if (transactionIdBufferRepository.existsById(event.transactionId)) {
      log.debug("Skipping synchronisation of transaction ${event.transactionId} as id already recorded")
      return
    }

    if (transactionIdBufferRepository.addId(event.transactionId) == 0) {
      log.debug("Skipping synchronisation of transaction ${event.transactionId} as failed to record id")
      return
    }

    try {
      queueService.sendMessage(
        messageType = SynchronisationMessageType.PERFORM_TRANSACTION_SYNC.name,
        synchronisationType = SynchronisationType.FINANCE,
        message = EncapsulatedTransaction(event, requestId, eventType),
        telemetryAttributes = mapOf("transactionId" to event.transactionId.toString()),
        delaySeconds = forwardingDelaySeconds,
      )
    } catch (e: Exception) {
      log.error("Unexpected error from queuing transaction ${event.transactionId}", e)
      transactionIdBufferRepository.deleteById(event.transactionId)
      throw e
    }
  }

  suspend fun prisonerTransactionInserted(event: TransactionEvent, requestId: UUID) {
    if (event.originatesInDps) {
      telemetryClient.trackEvent("transactions-synchronisation-created-skipped", event.toTelemetryProperties())
      return
    }
    transactionIdCheck(event, requestId)
  }

  suspend fun prisonerTransactionUpdated(event: TransactionEvent, requestId: UUID) {
    if (event.originatesInDps) {
      telemetryClient.trackEvent("transactions-synchronisation-updated-skipped", event.toTelemetryProperties())
      return
    }
    // It is safe to sync an update which has no Dps mapping (it could be a historical update i.e. insert occurred before sync to dps began)
    // We treat it like an insert and Dps uses the Timestamp to determine whether to adjust the balance
    transactionMappingService.getMappingGivenNomisIdOrNull(event.transactionId)
      ?: telemetryClient.trackEvent("transactions-synchronisation-updated-missing-mapping", event.toTelemetryProperties())

    transactionIdCheck(event, requestId, "updated")
  }

  suspend fun resynchronisePrisonerTransaction(nomisTransactionId: Long) {
    val transactionEvent = nomisApiService.getPrisonerTransactions(nomisTransactionId).firstOrNull()
      ?.toTransactionEvent()
      ?: throw NotFoundException("No prisoner transaction found in nomis for transactionId=$nomisTransactionId")
    transactionUpserted(transactionEvent, UUID.randomUUID(), "repair")
  }

  suspend fun resynchronisePrisonTransaction(nomisTransactionId: Long) {
    val transactionEvent = nomisApiService.getPrisonTransactions(nomisTransactionId).firstOrNull()
      ?.toTransactionEvent()
      ?: throw NotFoundException("No prison transaction found in nomis for transactionId=$nomisTransactionId")
    transactionUpserted(transactionEvent, UUID.randomUUID(), "repair")
  }

  suspend fun transactionUpserted(encapsulatedTransaction: InternalMessage<EncapsulatedTransaction>) {
    val (event, requestId, eventType) = encapsulatedTransaction.body
    try {
      val nomisTransactionId = event.transactionId
      transactionIdBufferRepository.deleteById(nomisTransactionId)
      transactionUpserted(event, requestId, eventType)
    } catch (e: Exception) {
      telemetryClient.trackEvent(
        "transactions-synchronisation-$eventType-failed",
        event.toTelemetryProperties() + mapOf("error" to (e.message ?: e.javaClass.toString())),
      )
      throw e
    }
  }

  private suspend fun transactionUpserted(event: TransactionEvent, requestId: UUID, eventType: String) {
    val nomisTransactionId = event.transactionId

    val mapping = transactionMappingService.getMappingGivenNomisIdOrNull(nomisTransactionId)
    val nomisTransactions = nomisApiService.getPrisonerTransactions(nomisTransactionId)
    if (nomisTransactions.isEmpty()) {
      // We just have gl_transactions, with no associated offender_transaction
      glTransactionOnlyProcessing(event, eventType)
    } else {
      financeService.syncPrisonerTransactions(
        nomisTransactions.toSyncOffenderTransactionRequest(requestId),
      )
        .also { financeResponse ->
          val dpsTransactionId = financeResponse.synchronizedTransactionId
          assertMappingExistenceMatchesAction(mapping, financeResponse)
          if (mapping == null) {
            val mappingResponse = maybeCreateTransactionMapping(event, dpsTransactionId)
            telemetryClient.trackEvent(
              "transactions-synchronisation-$eventType-success",
              event.toTelemetryProperties(
                dpsTransactionId = dpsTransactionId,
                mappingFailed = mappingResponse == MappingResponse.MAPPING_FAILED,
              ),
            )
          } else {
            telemetryClient.trackEvent(
              "transactions-synchronisation-$eventType-success-additional",
              event.toTelemetryProperties(
                dpsTransactionId = dpsTransactionId,
                mappingFailed = false,
              ),
            )
          }
          additionalOffenderTransactionProcessing(
            nomisTransactions,
            event.toTelemetryProperties(
              dpsTransactionId = dpsTransactionId,
            ),
            eventType,
          )
        }
    }
  }

  suspend fun additionalOffenderTransactionProcessing(
    transactions: List<OffenderTransactionDto>,
    telemetry: Map<String, String>,
    eventType: String,
  ) {
    if (processHoldTransaction && transactions.first().isHoldTransaction()) {
      sendHoldTransactionToDps(transactions.first(), telemetry, eventType)
    }
    if (processAdvanceTransaction) {
      transactions.filter { it.isRepaymentTransaction() }
        .forEach { advancesSynchronisationService.sendRepaymentToDps(it) }
    }
  }

  suspend fun glTransactionOnlyProcessing(event: TransactionEvent, eventType: String) {
    if (processAdvanceTransaction && event.isWrittenOffTransaction()) {
      val writeOffEntries = nomisApiService.getPrisonTransactions(event.transactionId)
        .filter { it.type == "WRT" }
        .ifEmpty { throw NotFoundException("No WRT GL transaction found in nomis for transactionId=${event.transactionId}") }
      val entry = writeOffEntries.firstOrNull { it.isWriteOffReversalAccountEntry() } ?: writeOffEntries.first()
      advancesSynchronisationService.sendWriteOffAdvanceToDps(entry, isReversal = entry.isWriteOffReversalAccountEntry())
    } else {
      telemetryClient.trackEvent(
        "transactions-synchronisation-gl-$eventType-ignored",
        event.toTelemetryProperties(
          mappingFailed = false,
        ),
      )
    }
  }

  suspend fun sendHoldTransactionToDps(nomisTransaction: OffenderTransactionDto, telemetry: Map<String, String>, eventType: String) {
    if (nomisTransaction.isAddHoldTransaction()) {
      if (nomisTransaction.holdDetails!!.holdCleared) {
        telemetryClient.trackEvent(
          "transactions-synchronisation-$eventType-add-hold-overriding-released-hold-flag",
          telemetry,
        )
      }
      financeService.syncAddHoldTransaction(nomisTransaction.toSyncAddHoldRequest())
      telemetryClient.trackEvent(
        "transactions-synchronisation-$eventType-add-hold-success",
        telemetry,
      )
    } else if (nomisTransaction.isReleaseHoldTransaction()) {
      // holdNumber is now present on all new release transactions, so we can safely use !! here
      financeService.syncReleaseHoldTransaction(
        holdNumber = nomisTransaction.holdDetails!!.holdNumber!!,
        request = nomisTransaction.toSyncReleaseHoldRequest(),
      )
      telemetryClient.trackEvent(
        "transactions-synchronisation-$eventType-release-hold-success",
        telemetry,
      )
    }
  }

  suspend fun glTransactionInserted(event: GLTransactionEvent, requestId: UUID) {
    if (event.originatesInDps) {
      val telemetry = event.toTransactionEvent().toTelemetryProperties() +
        mapOf("glSequence" to event.gLEntrySequence.toString())
      telemetryClient.trackEvent("transactions-synchronisation-created-skipped", telemetry)
      return
    }
    transactionIdCheck(event.toTransactionEvent(), requestId)
  }

  suspend fun glTransactionUpdated(event: GLTransactionEvent, requestId: UUID) {
    if (event.originatesInDps) {
      val telemetry = event.toTransactionEvent().toTelemetryProperties() +
        mapOf("glSequence" to event.gLEntrySequence.toString())
      telemetryClient.trackEvent("transactions-synchronisation-updated-skipped", telemetry)
      return
    }

    // It is safe to sync an update which has no Dps mapping (it could be a historical update i.e. insert occurred before sync to dps began)
    // We treat it like an insert and Dps uses the Timestamp to determine whether to adjust the balance
    transactionMappingService.getMappingGivenNomisIdOrNull(event.transactionId)
      ?: telemetryClient.trackEvent("transactions-synchronisation-updated-missing-mapping", event.toTransactionEvent().toTelemetryProperties())

    transactionIdCheck(event.toTransactionEvent(), requestId, "updated")
  }

  enum class MappingResponse {
    MAPPING_CREATED,
    MAPPING_FAILED,
  }

  suspend fun maybeCreateTransactionMapping(
    event: TransactionEvent,
    dpsId: UUID,
  ): MappingResponse {
    val mapping = TransactionMappingDto(
      dpsTransactionId = dpsId.toString(),
      nomisTransactionId = event.transactionId,
      nomisBookingId = event.bookingId ?: 0, // This can be null in the db - is this acceptable or should mapping table allow nulls?
      offenderNo = event.offenderIdDisplay,
      mappingType = TransactionMappingDto.MappingType.NOMIS_CREATED,
    )
    return try {
      transactionMappingService.createMapping(
        mapping,
        object : ParameterizedTypeReference<DuplicateErrorResponse<TransactionMappingDto>>() {},
      )
        .also { response ->
          if (response.isError) {
            val duplicateErrorDetails = (response.errorResponse!!).moreInfo
            telemetryClient.trackEvent(
              "transaction-from-nomis-synch-duplicate",
              mapOf(
                "duplicateDpsTransactionId" to duplicateErrorDetails.duplicate.dpsTransactionId,
                "duplicateNomisTransactionId" to duplicateErrorDetails.duplicate.nomisTransactionId.toString(),
                "existingDpsTransactionId" to duplicateErrorDetails.existing.dpsTransactionId,
                "existingNomisTransactionId" to duplicateErrorDetails.existing.nomisTransactionId.toString(),
              ),
            )
          }
        }
      MappingResponse.MAPPING_CREATED
    } catch (e: Exception) {
      log.error(
        "Failed to create mapping for dpsTransaction $dpsId, nomisTransactionId ${event.transactionId}",
        e,
      )
      queueService.sendMessage(
        messageType = RETRY_SYNCHRONISATION_MAPPING.name,
        synchronisationType = SynchronisationType.FINANCE,
        message = mapping,
        telemetryAttributes = event.toTelemetryProperties(dpsId),
      )
      MappingResponse.MAPPING_FAILED
    }
  }

  suspend fun retryCreateTransactionMapping(retryMessage: InternalMessage<TransactionMappingDto>) {
    transactionMappingService.createMapping(
      retryMessage.body,
      object : ParameterizedTypeReference<DuplicateErrorResponse<TransactionMappingDto>>() {},
    ).also {
      telemetryClient.trackEvent(
        "transactions-mapping-created-synchronisation-success",
        retryMessage.telemetryAttributes,
      )
    }
  }

  suspend fun getPrisonerTransactionSyncPayload(nomisTransactionId: Long): SyncOffenderTransactionRequest = nomisApiService.getPrisonerTransactions(nomisTransactionId).toSyncOffenderTransactionRequest(UUID.randomUUID())
}

private fun OffenderTransactionDto.toTransactionEvent() = TransactionEvent(
  transactionId = transactionId,
  entrySequence = transactionEntrySequence,
  caseload = caseloadId,
  offenderIdDisplay = offenderNo,
  bookingId = bookingId,
  transactionType = type,
  auditModuleName = null,
)

private fun GeneralLedgerTransactionDto.toTransactionEvent() = TransactionEvent(
  transactionId = transactionId,
  entrySequence = transactionEntrySequence,
  caseload = caseloadId,
  transactionType = type,
  auditModuleName = null,
)

private fun GLTransactionEvent.toTransactionEvent() = TransactionEvent(
  transactionId = transactionId,
  entrySequence = entrySequence,
  caseload = caseload,
  offenderIdDisplay = offenderIdDisplay,
  bookingId = bookingId,
  transactionType = transactionType,
  auditModuleName = auditModuleName,
)

private fun assertMappingExistenceMatchesAction(
  mapping: TransactionMappingDto?,
  receipt: SyncTransactionReceipt,
) {
//  if ((mapping == null) != (receipt.action == SyncTransactionReceipt.Action.CREATED)) {
//    throw RuntimeException("Mismatch of mapping existence vs Action, mapping=$mapping, receipt=$receipt")
//  }
}

private fun TransactionEvent.toTelemetryProperties(
  dpsTransactionId: UUID? = null,
  mappingFailed: Boolean? = null,
): Map<String, String> = mapOf(
  "nomisTransactionId" to this.transactionId.toString(),
  "bookingId" to this.bookingId.toString(),
) +
  (offenderIdDisplay?.let { mapOf("offenderNo" to it) } ?: emptyMap()) +
  (dpsTransactionId?.let { mapOf("dpsTransactionId" to it.toString()) } ?: emptyMap()) +
  (if (mappingFailed == true) mapOf("mapping" to "initial-failure") else emptyMap())

fun OffenderTransactionDto.isHoldTransaction() = isAddHoldTransaction() || isReleaseHoldTransaction()
fun OffenderTransactionDto.isAddHoldTransaction() = type == "HOA" || type == "WHF"
fun OffenderTransactionDto.isReleaseHoldTransaction() = type == "HOR" || type == "WFR"
fun OffenderTransactionDto.isRepaymentTransaction() = type == "DED" && amount.compareTo(BigDecimal.ZERO) != 0
fun TransactionEvent.isWrittenOffTransaction() = transactionType == "WRT"
private fun GeneralLedgerTransactionDto.isWriteOffReversalAccountEntry() = accountCode == 4104 && postingType == GeneralLedgerTransactionDto.PostingType.DR

data class EncapsulatedTransaction(val transactionEvent: TransactionEvent, val requestId: UUID, val eventType: String)
