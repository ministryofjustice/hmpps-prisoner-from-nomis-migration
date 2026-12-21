package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance

import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Service
import org.springframework.web.reactive.function.client.WebClient
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.api.AdvancesApi
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.api.HoldsApi
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.api.NOMISSyncApi
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.api.SubscriptionsApi
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.model.AdvanceRecordResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.model.AdvanceUpdateRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.model.GeneralLedgerBalancesSyncRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.model.PrisonerBalancesSyncRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.model.SyncCreateAdvanceRecordRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.model.SyncCreateAdvanceRecordResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.model.SyncCreateAdvanceRepayRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.model.SyncCreateAdvanceWriteOffRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.model.SyncCreateHoldRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.model.SyncCreateHoldResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.model.SyncCreateSubscriptionPaymentRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.model.SyncCreateSubscriptionRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.model.SyncCreateSubscriptionResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.model.SyncMigrateAdvanceRecordRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.model.SyncOffenderTransactionRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.model.SyncReleaseHoldRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.model.SyncReleasedHoldResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.model.SyncTransactionReceipt
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.model.SyncUpdateSubscriptionRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.model.SyncUpdateSubscriptionResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.awaitOrLogAndRethrowBadRequest
import java.util.UUID

@Service
class FinanceDpsApiService(@Qualifier("financeApiWebClient") private val webClient: WebClient) {
  private val syncApi = NOMISSyncApi(webClient)
  private val holdsApi = HoldsApi(webClient)
  private val advancesApi = AdvancesApi(webClient)
  private val subscriptionsApi = SubscriptionsApi(webClient)

  suspend fun syncPrisonerTransactions(request: SyncOffenderTransactionRequest): SyncTransactionReceipt = syncApi.postOffenderTransaction(request)
    .awaitOrLogAndRethrowBadRequest()

  suspend fun migratePrisonerBalance(prisonNumber: String, migrationDto: PrisonerBalancesSyncRequest) {
    syncApi.migratePrisonerBalances(prisonNumber, migrationDto)
      .awaitOrLogAndRethrowBadRequest()
  }

  suspend fun migratePrisonBalance(prisonId: String, migrationDto: GeneralLedgerBalancesSyncRequest) {
    syncApi.migrateGeneralLedgerBalances(prisonId, migrationDto)
      .awaitOrLogAndRethrowBadRequest()
  }

  suspend fun migrateHold(request: SyncCreateHoldRequest): SyncCreateHoldResponse = holdsApi.migrateHolds(request)
    .awaitOrLogAndRethrowBadRequest()

  suspend fun syncAddHoldTransaction(request: SyncCreateHoldRequest): SyncCreateHoldResponse = holdsApi.postHolds(request)
    .awaitOrLogAndRethrowBadRequest()

  suspend fun syncReleaseHoldTransaction(holdNumber: Long, request: SyncReleaseHoldRequest): SyncReleasedHoldResponse = holdsApi.releaseHold(holdNumber, request)
    .awaitOrLogAndRethrowBadRequest()

  suspend fun migrateAdvance(request: SyncMigrateAdvanceRecordRequest): SyncCreateAdvanceRecordResponse = advancesApi.migrateAdvance(request)
    .awaitOrLogAndRethrowBadRequest()

  suspend fun createAdvance(request: SyncCreateAdvanceRecordRequest): SyncCreateAdvanceRecordResponse = advancesApi.postAdvance(request)
    .awaitOrLogAndRethrowBadRequest()

  suspend fun updateAdvance(advanceUuid: UUID, request: AdvanceUpdateRequest): AdvanceRecordResponse = advancesApi.updateAdvance(advanceUuid, request)
    .awaitOrLogAndRethrowBadRequest()

  suspend fun repayAdvance(advanceUuid: UUID, request: SyncCreateAdvanceRepayRequest) {
    advancesApi.postAdvanceRepay(advanceId = advanceUuid, syncCreateAdvanceRepayRequest = request)
      .awaitOrLogAndRethrowBadRequest()
  }

  suspend fun writeOffAdvance(advanceUuid: UUID, request: SyncCreateAdvanceWriteOffRequest, idempotencyKey: UUID) {
    advancesApi.postAdvanceWriteOff(advanceId = advanceUuid, idempotencyKey = idempotencyKey, syncCreateAdvanceWriteOffRequest = request)
      .awaitOrLogAndRethrowBadRequest()
  }

  suspend fun createScheduledPayment(request: SyncCreateSubscriptionRequest): SyncCreateSubscriptionResponse = subscriptionsApi.createSubscription(request)
    .awaitOrLogAndRethrowBadRequest()

  suspend fun updateScheduledPayment(subscriptionId: UUID, request: SyncUpdateSubscriptionRequest): SyncUpdateSubscriptionResponse = subscriptionsApi.updateSubscription(subscriptionId, request)
    .awaitOrLogAndRethrowBadRequest()

  suspend fun payScheduledPayment(subscriptionId: UUID, request: SyncCreateSubscriptionPaymentRequest) {
    subscriptionsApi.paySubscription(subscriptionId = subscriptionId, syncCreateSubscriptionPaymentRequest = request)
      .awaitOrLogAndRethrowBadRequest()
  }
}
