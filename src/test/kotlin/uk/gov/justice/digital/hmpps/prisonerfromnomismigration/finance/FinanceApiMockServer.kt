package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance

import com.github.tomakehurst.wiremock.WireMockServer
import com.github.tomakehurst.wiremock.client.WireMock.aResponse
import com.github.tomakehurst.wiremock.client.WireMock.get
import com.github.tomakehurst.wiremock.client.WireMock.post
import com.github.tomakehurst.wiremock.matching.RequestPatternBuilder
import org.junit.jupiter.api.extension.AfterAllCallback
import org.junit.jupiter.api.extension.BeforeAllCallback
import org.junit.jupiter.api.extension.BeforeEachCallback
import org.junit.jupiter.api.extension.ExtensionContext
import org.springframework.http.HttpStatus.CREATED
import org.springframework.http.HttpStatus.INTERNAL_SERVER_ERROR
import org.springframework.test.context.junit.jupiter.SpringExtension
import tools.jackson.databind.json.JsonMapper
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.FinanceApiExtension.Companion.jsonMapper
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.model.AdvanceRecordResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.model.ErrorResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.model.GeneralLedgerBalancesSyncRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.model.GeneralLedgerPointInTimeBalance
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.model.PrisonerAccountPointInTimeBalance
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.model.PrisonerBalancesSyncRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.model.SyncAdvanceRepayResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.model.SyncAdvanceWriteOffResponse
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
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.model.SyncReleaseHoldRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.model.SyncReleasedHoldResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.model.SyncTransactionReceipt
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.model.SyncUpdateSubscriptionRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.model.SyncUpdateSubscriptionResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.wiremock.getRequestBodies
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.wiremock.getRequestBody
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.Month
import java.util.UUID

class FinanceApiExtension :
  BeforeAllCallback,
  AfterAllCallback,
  BeforeEachCallback {
  companion object {
    private var enableResetBeforeEach = true

    @JvmField
    val financeApi = FinanceApiMockServer()
    lateinit var jsonMapper: JsonMapper

    @Suppress("unused")
    inline fun <reified T> getRequestBody(pattern: RequestPatternBuilder): T = financeApi.getRequestBody(
      pattern,
      jsonMapper,
    )
    inline fun <reified T> getRequestBodies(pattern: RequestPatternBuilder): List<T> = financeApi.getRequestBodies(
      pattern,
      jsonMapper,
    )

    fun resetAndDisableResetBeforeEach() {
      enableResetBeforeEach = false
      financeApi.resetAll()
    }
  }

  override fun beforeAll(context: ExtensionContext) {
    financeApi.start()
    jsonMapper = (SpringExtension.getApplicationContext(context).getBean("jacksonJsonMapper") as JsonMapper)
  }

  override fun beforeEach(context: ExtensionContext) {
    if (enableResetBeforeEach) financeApi.resetAll()
  }

  override fun afterAll(context: ExtensionContext) {
    financeApi.stop()
    enableResetBeforeEach = true
  }
}

class FinanceApiMockServer : WireMockServer(WIREMOCK_PORT) {
  companion object {
    private const val WIREMOCK_PORT = 8102

    fun prisonerBalanceMigrationDto() = PrisonerBalancesSyncRequest(
      accountBalances = listOf(
        PrisonerAccountPointInTimeBalance(
          prisonId = "ASI",
          accountCode = 2101,
          balance = BigDecimal.valueOf(23.50),
          holdBalance = BigDecimal.valueOf(1.25),
          transactionId = 173,
          asOfTimestamp = LocalDateTime.parse("2025-06-02T02:02:03"),
        ),
        PrisonerAccountPointInTimeBalance(
          prisonId = "ASI",
          accountCode = 2102,
          balance = BigDecimal.valueOf(11.50),
          holdBalance = BigDecimal.ZERO,
          transactionId = 174,
          asOfTimestamp = LocalDateTime.parse("2025-06-01T01:02:03"),
        ),
      ),
    )
    fun prisonBalanceMigrationDto() = GeneralLedgerBalancesSyncRequest(
      accountBalances = listOf(
        GeneralLedgerPointInTimeBalance(
          accountCode = 2101,
          balance = BigDecimal.valueOf(23.50),
          LocalDateTime.parse("2025-06-01T01:02:03"),
        ),
        GeneralLedgerPointInTimeBalance(
          accountCode = 2102,
          balance = BigDecimal.valueOf(11.50),
          LocalDateTime.parse("2025-06-02T02:02:03"),
        ),
      ),
    )

    fun addHoldDto() = SyncCreateHoldRequest(
      prisonNumber = "A1234BC",
      subAccountCode = 2101,
      holdNumber = 12345,
      holdTransactionId = 12344,
      createdAt = LocalDateTime.parse("2025-06-01T01:02:03"),
      createdBy = "testUser",
      holdFromDate = LocalDateTime.parse("2025-06-01T01:02:03"),
      isReleased = false,
      holdType = "HOA",
      holdLocation = "Some location",
      amount = BigDecimal.valueOf(10.00),
      holdUntilDate = LocalDateTime.parse("2025-09-09T04:05:06"),
      description = "This is a hold",
    )
    fun releaseHoldDto() = SyncReleaseHoldRequest(
      releaseDateTime = LocalDateTime.parse("2025-06-04T05:06:07"),
      releaseTransactionId = 12345,
    )

    fun migrateAdvanceDto(prisonNumber: String = "A0001BC") = SyncMigrateAdvanceRecordRequest(
      legacyPaymentProfileId = 12345,
      legacyInformationNumber = "9876-1",
      legacyTransactionId = 2345,
      prisonNumber = prisonNumber,
      prisonID = "LEI",
      amountIssued = BigDecimal.valueOf(2.10),
      amountOutstanding = BigDecimal.valueOf(0.05),
      repaymentAmount = BigDecimal.valueOf(0.5),
      repaymentStartDate = LocalDateTime.of(2024, Month.JUNE, 18, 0, 0, 0),
      reference = "description of the advance",
      comment = "This is a comment",
      status = SyncMigrateAdvanceRecordRequest.Status.ACTIVE,
      balanceCalculationTime = LocalDateTime.of(2024, Month.JULY, 17, 11, 9),
      createdBy = "JD12345",
      createdOn = LocalDateTime.of(2024, Month.JUNE, 18, 12, 10),
    )
    fun createAdvanceDto(prisonNumber: String = "A0001BC") = SyncCreateAdvanceRecordRequest(
      legacyPaymentProfileId = 12345,
      legacyInformationNumber = "9876-1",
      legacyTransactionId = 2345,
      prisonNumber = prisonNumber,
      prisonID = "LEI",
      amount = BigDecimal.valueOf(2.10),
      repaymentAmount = BigDecimal.valueOf(0.5),
      repaymentStartDate = LocalDateTime.of(2024, Month.JUNE, 18, 0, 0, 0),
      reference = "description of the advance",
      comment = "This is a comment",
      status = SyncCreateAdvanceRecordRequest.Status.ACTIVE,
      createdBy = "JD12345",
      createdOn = LocalDateTime.of(2024, Month.JUNE, 18, 12, 10),
    )
    fun repayAdvanceDto() = SyncCreateAdvanceRepayRequest(
      amount = BigDecimal.TWO,
      transactionId = 3456,
      caseloadId = "LEI",
      entrySequence = 2,
      isReversal = false,
      description = "Repayment of advance",
      createdBy = "KE12345",
      createdAt = LocalDateTime.of(2024, Month.JUNE, 20, 11, 30),
    )
    fun writeOffAdvanceDto() = SyncCreateAdvanceWriteOffRequest(
      writtenOffAmount = BigDecimal.TWO,
      writtenOffBy = "LF12345",
      writeOffDateTime = LocalDateTime.of(2024, Month.JUNE, 29, 9, 15),
      isReversal = false,
    )
    fun advanceResponseDto(advanceUuid: UUID = UUID.randomUUID()) = AdvanceRecordResponse(
      id = advanceUuid,
      legacyPaymentProfileId = 12345,
      legacyInformationNumber = "9876-1",
      prisonNumber = "A0001BC",
      prisonID = "LEI",
      amount = 210,
      repaymentAmount = 5,
      repaymentStartDate = LocalDateTime.of(2024, Month.JUNE, 18, 0, 0, 0),
      reference = "description of the advance",
      comment = "This is a comment",
      status = AdvanceRecordResponse.Status.ACTIVE,
      createdBy = "JD12345",
      createdOn = LocalDateTime.of(2024, Month.JUNE, 18, 12, 10),
      updatedBy = "LF12345",
      updatedAt = LocalDateTime.of(2024, Month.JULY, 17, 11, 9),
    )

    fun syncScheduledPaymentDto(prisonNumber: String = "A0001BC") = SyncCreateSubscriptionRequest(
      legacyPaymentProfileId = 12345,
      amount = BigDecimal.valueOf(2.10),
      paymentSchedule = SyncCreateSubscriptionRequest.PaymentSchedule.TUESDAY,
      startDate = LocalDate.of(2024, Month.JUNE, 18),
      endDate = LocalDate.of(2024, Month.JULY, 30),
      subscriptionType = "TV",
      createdBy = "JD12345",
      createdAt = LocalDateTime.of(2024, Month.JUNE, 18, 12, 10),
      prisonId = "LEI",
      prisonNumber = prisonNumber,
      subAccountCode = 2101,
      reference = "description of the scheduled payment",
    )

    fun payScheduledPaymentDto() = SyncCreateSubscriptionPaymentRequest(
      amount = BigDecimal("1.50"),
      legacyTransactionId = 3456,
      entrySequence = 2,
      isReversal = false,
      description = "Scheduled payment",
      createdBy = "KE12345",
      createdAt = LocalDate.of(2024, Month.JUNE, 20),
      prisonSubAccountReference = "2505:TELE",
    )

    fun syncUpdateScheduledPaymentDto() = SyncUpdateSubscriptionRequest(
      startDate = LocalDate.of(2024, Month.JUNE, 16),
      endDate = LocalDate.of(2024, Month.AUGUST, 6),
      comment = "This is a comment",
      updatedBy = "FRED_SMITH",
    )
  }

  fun stubHealthPing(status: Int) {
    stubFor(
      get("/health/ping").willReturn(
        aResponse()
          .withHeader("Content-Type", "application/json")
          .withBody(if (status == 200) "pong" else "some error")
          .withStatus(status),
      ),
    )
  }

  fun stubPostPrisonerTransaction(response: SyncTransactionReceipt) {
    stubFor(
      post("/sync/offender-transactions").willReturn(
        aResponse()
          .withHeader("Content-Type", "application/json")
          .withStatus(CREATED.value())
          .withBody(jsonMapper.writeValueAsString(response)),
      ),
    )
  }

  fun stubPostOffenderTransactionFailure() {
    stubFor(
      post("/sync/offender-transactions").willReturn(
        aResponse()
          .withHeader("Content-Type", "application/json")
          .withStatus(INTERNAL_SERVER_ERROR.value())
          .withBody(
            jsonMapper.writeValueAsString(
              ErrorResponse(
                status = 500,
                userMessage = "test message",
                developerMessage = "dev message",
              ),
            ),
          ),
      ),
    )
  }

  fun stubPostAddHold(response: SyncCreateHoldResponse) {
    stubFor(
      post("/sync/holds").willReturn(
        aResponse()
          .withHeader("Content-Type", "application/json")
          .withStatus(CREATED.value())
          .withBody(jsonMapper.writeValueAsString(response)),
      ),
    )
  }

  fun stubPostReleaseHold(response: SyncReleasedHoldResponse) {
    stubFor(
      post("/sync/holds/${response.holdNumber}/release").willReturn(
        aResponse()
          .withHeader("Content-Type", "application/json")
          .withStatus(CREATED.value())
          .withBody(jsonMapper.writeValueAsString(response)),
      ),
    )
  }

  fun stubMigratePrisonerBalance(prisonNumber: String = "A1234BC") {
    stubFor(
      post("/migrate/prisoner-balances/$prisonNumber")
        .willReturn(
          aResponse()
            .withStatus(200),
        ),
    )
  }

  fun stubMigratePrisonBalance(prisonId: String = "MDI") {
    stubFor(
      post("/migrate/general-ledger-balances/$prisonId")
        .willReturn(
          aResponse()
            .withStatus(200),
        ),
    )
  }

  fun stubMigrateHold(
    response: SyncCreateHoldResponse = SyncCreateHoldResponse(
      holdUuid = UUID.randomUUID(),
      holdNumber = 12345,
    ),
  ) {
    stubFor(
      post("/migrate/holds")
        .willReturn(
          aResponse()
            .withStatus(200)
            .withHeader("Content-Type", "application/json")
            .withBody(jsonMapper.writeValueAsString(response)),
        ),
    )
  }

  fun stubAddHold(
    response: SyncCreateHoldResponse = SyncCreateHoldResponse(
      holdUuid = UUID.randomUUID(),
      holdNumber = 12345,
    ),
  ) {
    stubFor(
      post("/sync/holds")
        .willReturn(
          aResponse()
            .withStatus(200)
            .withHeader("Content-Type", "application/json")
            .withBody(jsonMapper.writeValueAsString(response)),
        ),
    )
  }

  fun stubReleaseHold(
    holdNumber: Long = 12345,
    response: SyncReleasedHoldResponse = SyncReleasedHoldResponse(
      prisonNumber = "A1234BC",
      holdNumber = holdNumber,
      amountReleased = BigDecimal(12.5),
      releasedAt = LocalDateTime.parse("2025-06-06T04:05:06"),
    ),
  ) {
    stubFor(
      post("/sync/holds/$holdNumber/release")
        .willReturn(
          aResponse()
            .withStatus(200)
            .withHeader("Content-Type", "application/json")
            .withBody(jsonMapper.writeValueAsString(response)),
        ),
    )
  }

  fun stubMigrateAdvance(
    advanceUuid: UUID = UUID.randomUUID(),
    response: SyncCreateAdvanceRecordResponse = SyncCreateAdvanceRecordResponse(1234, advanceUuid),
  ) {
    stubFor(
      post("/migrate/advances")
        .willReturn(
          aResponse()
            .withStatus(200)
            .withHeader("Content-Type", "application/json")
            .withBody(jsonMapper.writeValueAsString(response)),
        ),
    )
  }

  fun stubCreateAdvance(
    advanceUuid: UUID = UUID.randomUUID(),
    response: SyncCreateAdvanceRecordResponse = SyncCreateAdvanceRecordResponse(1234, advanceUuid),
  ) {
    stubFor(
      post("/sync/advances")
        .willReturn(
          aResponse()
            .withStatus(200)
            .withHeader("Content-Type", "application/json")
            .withBody(jsonMapper.writeValueAsString(response)),
        ),
    )
  }

  fun stubUpdateAdvance(
    advanceUuid: UUID = UUID.randomUUID(),
    response: AdvanceRecordResponse = advanceResponseDto(advanceUuid = advanceUuid),
  ) {
    stubFor(
      post("/sync/advances/$advanceUuid/update")
        .willReturn(
          aResponse()
            .withStatus(200)
            .withHeader("Content-Type", "application/json")
            .withBody(jsonMapper.writeValueAsString(response)),
        ),
    )
  }

  fun stubRepayAdvance(
    advanceUuid: UUID = UUID.randomUUID(),
    repaymentTransactionId: UUID = UUID.randomUUID(),
    response: SyncAdvanceRepayResponse = SyncAdvanceRepayResponse(repaymentTransactionId),
  ) {
    stubFor(
      post("/sync/advances/$advanceUuid/repay")
        .willReturn(
          aResponse()
            .withStatus(200)
            .withHeader("Content-Type", "application/json")
            .withBody(jsonMapper.writeValueAsString(response)),
        ),
    )
  }

  fun stubWriteOffAdvance(
    advanceUuid: UUID = UUID.randomUUID(),
    response: SyncAdvanceWriteOffResponse = SyncAdvanceWriteOffResponse(
      advanceId = advanceUuid,
      advanceStatus = SyncAdvanceWriteOffResponse.AdvanceStatus.WRITTEN_OFF,
      writtenOffAmount = BigDecimal.TWO,
    ),
  ) {
    stubFor(
      post("/sync/advances/$advanceUuid/write-off")
        .willReturn(
          aResponse()
            .withStatus(CREATED.value())
            .withHeader("Content-Type", "application/json")
            .withBody(jsonMapper.writeValueAsString(response)),
        ),
    )
  }

  fun stubCreateScheduledPayment(
    subscriptionId: UUID = UUID.randomUUID(),
    response: SyncCreateSubscriptionResponse = SyncCreateSubscriptionResponse(subscriptionId),
  ) {
    stubFor(
      post("/sync/subscriptions")
        .willReturn(
          aResponse()
            .withStatus(CREATED.value())
            .withHeader("Content-Type", "application/json")
            .withBody(jsonMapper.writeValueAsString(response)),
        ),
    )
  }

  fun stubUpdateScheduledPayment(
    subscriptionId: UUID,
    response: SyncUpdateSubscriptionResponse = SyncUpdateSubscriptionResponse(
      startDate = LocalDate.of(2024, Month.JUNE, 16),
      endDate = LocalDate.of(2024, Month.AUGUST, 6),
    ),
  ) {
    stubFor(
      post("/sync/subscriptions/$subscriptionId/update")
        .willReturn(
          aResponse()
            .withStatus(200)
            .withHeader("Content-Type", "application/json")
            .withBody(jsonMapper.writeValueAsString(response)),
        ),
    )
  }

  fun stubPayScheduledPayment(subscriptionId: UUID) {
    stubFor(
      post("/sync/subscriptions/$subscriptionId/pay")
        .willReturn(
          aResponse()
            .withStatus(CREATED.value())
            .withHeader("Content-Type", "application/json"),
        ),
    )
  }
}
