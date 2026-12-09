package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.advances

import com.github.tomakehurst.wiremock.client.WireMock.anyUrl
import com.github.tomakehurst.wiremock.client.WireMock.equalTo
import com.github.tomakehurst.wiremock.client.WireMock.exactly
import com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.post
import com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.serverError
import com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo
import com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching
import kotlinx.coroutines.test.runTest
import org.assertj.core.api.Assertions.assertThat
import org.awaitility.kotlin.await
import org.awaitility.kotlin.matches
import org.awaitility.kotlin.untilCallTo
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.eq
import org.mockito.Mockito.atLeastOnce
import org.mockito.kotlin.check
import org.mockito.kotlin.isNull
import org.mockito.kotlin.verify
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpStatus
import org.springframework.test.context.TestPropertySource
import tools.jackson.databind.json.JsonMapper
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.FinanceApiExtension.Companion.financeApi
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.FinanceIntegrationTestBase
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.FinanceMappingApiMockServer
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.FinanceNomisApiMockServer
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.GLTransactionEvent
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.IdempotencyKeySupport
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.TransactionEvent
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.model.SyncTransactionReceipt
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.nomisGLTransactions
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.offenderTransactionDto
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance.prisonerAdvanceWithMultipleTxnTypes
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.integration.history.DuplicateErrorContent
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.integration.history.DuplicateErrorResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.integration.sendMessage
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.listeners.EventType
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.listeners.MessageAttributes
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.listeners.SQSMessage
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.TransactionMappingDto
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.GeneralLedgerTransactionDto
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.OffenderTransactionDto
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.persistence.repository.TransactionIdBufferRepository
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.wiremock.withRequestBodyJsonPath
import uk.gov.justice.hmpps.sqs.countAllMessagesOnQueue
import java.math.BigDecimal
import java.util.AbstractMap.SimpleEntry
import java.util.UUID

@TestPropertySource(properties = ["offender_transactions.process.advances=true"])
class AdvancesSynchronisationRepayWriteOffIntTest(
  @Autowired private val financeNomisApiMockServer: FinanceNomisApiMockServer,
  @Autowired private val jsonMapper: JsonMapper,
  @Autowired private val financeMappingApiMockServer: FinanceMappingApiMockServer,
  @Autowired private val transactionIdBufferRepository: TransactionIdBufferRepository,
  @Autowired private val advancesNomisApiMockServer: AdvancesNomisApiMockServer,
  @Autowired private val advancesMappingApiMockServer: AdvancesMappingApiMockServer,
) : FinanceIntegrationTestBase() {

  companion object {
    internal const val BOOKING_ID = 1234L
    internal const val NOMIS_TRANSACTION_ID = 2345678L
    internal const val OFFENDER_ID = 9876L
    internal const val OFFENDER_ID_DISPLAY = "A3864DZ"
    internal const val DPS_TRANSACTION_ID = "abcdef01-0000-1111-2222-000011112222"
    val dpsTransactionUuid: UUID = UUID.fromString(DPS_TRANSACTION_ID)
  }

  @BeforeEach
  fun clearTransactionIdBuffer() = runTest {
    transactionIdBufferRepository.deleteAll()
  }

  @Nested
  @DisplayName("Repay advance")
  inner class RepayAdvance {
    val dpsAdvanceId: UUID = UUID.randomUUID()
    val deductionId = 65432L
    val advance = prisonerAdvance(prisonNumber = OFFENDER_ID_DISPLAY)
    val receipt = SyncTransactionReceipt(
      synchronizedTransactionId = dpsTransactionUuid,
      requestId = UUID.randomUUID(),
      action = SyncTransactionReceipt.Action.CREATED,
    )
    val repaymentTransaction = offenderTransactionDto(bookingId = BOOKING_ID, transactionId = NOMIS_TRANSACTION_ID).let {
      it.copy(
        type = "DED",
        postingType = OffenderTransactionDto.PostingType.DR,
        generalLedgerTransactions = it.generalLedgerTransactions.map { gl ->
          gl.copy(offenderDeductionId = deductionId)
        },
      )
    }
    val multiEntryAdvanceMappings = listOf(
      Triple(3497205L, 7000L, UUID.fromString("70000000-0000-0000-0000-000000000001")),
      Triple(3497592L, 7001L, UUID.fromString("70000000-0000-0000-0000-000000000002")),
      Triple(3499845L, 7002L, UUID.fromString("70000000-0000-0000-0000-000000000003")),
    )
    val transactionWithMultipleTypes = prisonerAdvanceWithMultipleTxnTypes(
      bookingId = BOOKING_ID,
      transactionId = NOMIS_TRANSACTION_ID,
    )
    val multiEntryRepaymentTransaction = transactionWithMultipleTypes.first { it.transactionEntrySequence == 3 }

    @BeforeEach
    fun setUp() {
      financeNomisApiMockServer.stubGetPrisonerTransaction(
        bookingId = BOOKING_ID,
        transactionId = NOMIS_TRANSACTION_ID,
        response = listOf(repaymentTransaction),
      )
      financeApi.stubPostPrisonerTransaction(receipt)
      financeMappingApiMockServer.stubGetByNomisId(NOMIS_TRANSACTION_ID, mapping = null)
      financeMappingApiMockServer.stubPostMapping()
      advancesNomisApiMockServer.stubGetAdvanceByDeductionId(deductionId, advance)
      advancesMappingApiMockServer.stubGetAdvanceByNomisIdOrNull(
        nomisAdvanceId = advance.id,
        dpsId = dpsAdvanceId.toString(),
      )
      financeApi.stubRepayAdvance(advanceUuid = dpsAdvanceId)
    }

    @Nested
    @DisplayName("When the repayment originates in DPS")
    inner class DpsCreated {
      @BeforeEach
      fun setUp() {
        financeOffenderEventsQueue.sendMessage(
          offenderTransactionEvent(auditModuleName = "DPS_SYNCHRONISATION"),
        )
        waitForAnyProcessingToComplete("transactions-synchronisation-created-skipped")
      }

      @Test
      fun `will not look up or repay the advance`() {
        advancesNomisApiMockServer.verify(0, getRequestedFor(urlPathEqualTo("/finance/advances/deduction-id/$deductionId")))
        financeApi.verify(0, postRequestedFor(anyUrl()))
      }
    }

    @Nested
    @DisplayName("Happy path for advance repayment")
    inner class HappyPathRepayAdvance {
      @BeforeEach
      fun setUp() {
        sendRepaymentEvent()
        waitForAnyProcessingToComplete("transactions-synchronisation-created-success", "finance-advances-synchronisation-updated-success")
      }

      @Test
      fun `will create repayment transaction in DPS`() {
        val t1 = repaymentTransaction
        val g1 = t1.generalLedgerTransactions.first()
        financeApi.verify(
          1,
          postRequestedFor(urlPathEqualTo("/sync/offender-transactions"))
            .withRequestBodyJsonPath("transactionId", NOMIS_TRANSACTION_ID)
            .withRequestBodyJsonPath("requestId", "abcdef01-1111-2222-3333-111122223333")
            .withRequestBodyJsonPath("caseloadId", "SWI")
            .withRequestBodyJsonPath("transactionTimestamp", g1.transactionTimestamp)
            .withRequestBodyJsonPath("createdAt", t1.createdAt)
            .withRequestBodyJsonPath("createdBy", t1.createdBy)
            .withRequestBodyJsonPath("createdByDisplayName", t1.createdByDisplayName)
            .withRequestBodyJsonPath("lastModifiedAt", t1.lastModifiedAt.toString())
            .withRequestBodyJsonPath("lastModifiedBy", t1.lastModifiedBy.toString())
            .withRequestBodyJsonPath("lastModifiedByDisplayName", t1.lastModifiedByDisplayName.toString())
            .withRequestBodyJsonPath("offenderTransactions[0].entrySequence", t1.transactionEntrySequence)
            .withRequestBodyJsonPath("offenderTransactions[0].offenderId", OFFENDER_ID)
            .withRequestBodyJsonPath("offenderTransactions[0].offenderDisplayId", OFFENDER_ID_DISPLAY)
            .withRequestBodyJsonPath("offenderTransactions[0].subAccountType", t1.subAccountType.name)
            .withRequestBodyJsonPath("offenderTransactions[0].postingType", t1.postingType.name)
            .withRequestBodyJsonPath("offenderTransactions[0].type", "DED")
            .withRequestBodyJsonPath("offenderTransactions[0].description", t1.description)
            .withRequestBodyJsonPath("offenderTransactions[0].amount", "5.42")
            .withRequestBodyJsonPath("offenderTransactions[0].offenderBookingId", BOOKING_ID)
            .withRequestBodyJsonPath("offenderTransactions[0].reference", equalTo(t1.reference))
            .withRequestBodyJsonPath("offenderTransactions[0].generalLedgerEntries[0].entrySequence", g1.generalLedgerEntrySequence)
            .withRequestBodyJsonPath("offenderTransactions[0].generalLedgerEntries[0].code", g1.accountCode)
            .withRequestBodyJsonPath("offenderTransactions[0].generalLedgerEntries[0].postingType", g1.postingType.name)
            .withRequestBodyJsonPath("offenderTransactions[0].generalLedgerEntries[0].amount", "6.71"),
        )
      }

      @Test
      fun `will create mapping between DPS and NOMIS ids`() {
        financeMappingApiMockServer.verify(
          1,
          postRequestedFor(urlPathEqualTo("/mapping/transactions"))
            .withRequestBodyJsonPath("dpsTransactionId", DPS_TRANSACTION_ID)
            .withRequestBodyJsonPath("nomisBookingId", BOOKING_ID)
            .withRequestBodyJsonPath("offenderNo", OFFENDER_ID_DISPLAY)
            .withRequestBodyJsonPath("nomisTransactionId", NOMIS_TRANSACTION_ID)
            .withRequestBodyJsonPath("mappingType", "NOMIS_CREATED"),
        )
      }

      @Test
      fun `will track a transaction telemetry event for success`() {
        verify(telemetryClient).trackEvent(
          eq("transactions-synchronisation-created-success"),
          check {
            assertThat(it["offenderNo"]).isEqualTo(OFFENDER_ID_DISPLAY)
            assertThat(it["bookingId"]).isEqualTo(BOOKING_ID.toString())
            assertThat(it["nomisTransactionId"]).isEqualTo(NOMIS_TRANSACTION_ID.toString())
            assertThat(it["dpsTransactionId"]).isEqualTo(DPS_TRANSACTION_ID)
            assertThat(it).doesNotContain(SimpleEntry("mapping", "initial-failure"))
          },
          isNull(),
        )
      }

      @Test
      fun `will look up the advance by deduction id and repay it in DPS`() {
        advancesNomisApiMockServer.verify(
          1,
          getRequestedFor(urlPathEqualTo("/finance/advances/deduction-id/$deductionId")),
        )
        advancesMappingApiMockServer.verify(
          1,
          getRequestedFor(urlPathEqualTo("/mapping/advances/nomis-id/${advance.id}")),
        )
        verifyRepayment()
      }

      @Test
      fun `will track a repayment telemetry event for success`() {
        verify(telemetryClient).trackEvent(
          eq("finance-advances-synchronisation-updated-success"),
          check {
            assertThat(it["prisonNumber"]).isEqualTo(OFFENDER_ID_DISPLAY)
            assertThat(it["nomisTransactionId"]).isEqualTo(NOMIS_TRANSACTION_ID.toString())
            assertThat(it["nomisTransactionEntrySequence"]).isEqualTo(repaymentTransaction.transactionEntrySequence.toString())
            assertThat(it["nomisTransactionAmount"]).isEqualTo("5.42")
            assertThat(it["nomisTransactionType"]).isEqualTo("DED")
            assertThat(it["offenderDeductionId"]).isEqualTo(deductionId.toString())
            assertThat(it["dpsAdvanceId"]).isEqualTo(dpsAdvanceId.toString())
          },
          isNull(),
        )
      }

      @Test
      fun `will not call the add or release hold transaction in DPS`() {
        financeApi.verify(0, postRequestedFor(urlPathEqualTo("/sync/holds")))
        financeApi.verify(0, postRequestedFor(urlPathMatching("/sync/holds/.*/release")))
      }
    }

    @Nested
    @DisplayName("When the transaction contains multiple entry types")
    inner class MultipleEntryTypes {

      private fun stubMultiEntryTransaction() {
        financeNomisApiMockServer.stubGetPrisonerTransaction(
          bookingId = BOOKING_ID,
          transactionId = NOMIS_TRANSACTION_ID,
          response = transactionWithMultipleTypes,
        )
      }

      private fun stubMultiEntryAdvances(missingMappingForDeductionId: Long? = null) {
        multiEntryAdvanceMappings.forEach { (deductionId, nomisAdvanceId, dpsId) ->
          advancesNomisApiMockServer.stubGetAdvanceByDeductionId(
            deductionId = deductionId,
            prisonerAdvance = advance.copy(id = nomisAdvanceId),
          )
          if (deductionId == missingMappingForDeductionId) {
            advancesMappingApiMockServer.stubGetAdvanceByNomisIdOrNull(
              nomisAdvanceId = nomisAdvanceId,
              mapping = null,
            )
          } else {
            advancesMappingApiMockServer.stubGetAdvanceByNomisIdOrNull(
              nomisAdvanceId = nomisAdvanceId,
              dpsId = dpsId.toString(),
            )
          }
          financeApi.stubRepayAdvance(advanceUuid = dpsId)
        }
      }

      private fun sendMultiEntryRepaymentEvent(auditModuleName: String = "OTIDTACC") {
        sendRepaymentEvent(
          entrySequence = multiEntryRepaymentTransaction.transactionEntrySequence,
          auditModuleName = auditModuleName,
        )
      }

      private fun waitForMultiEntryRepayments() {
        waitForAnyProcessingToComplete("transactions-synchronisation-created-success")
        waitForAnyProcessingToComplete("finance-advances-synchronisation-updated-success", times = 3)
      }

      private fun verifyMultiEntryRepayment(index: Int, expectedCount: Int = 1) {
        val (_, _, dpsId) = multiEntryAdvanceMappings[index]
        financeApi.verify(
          expectedCount,
          postRequestedFor(urlPathEqualTo("/sync/advances/$dpsId/repay"))
            .withRequestBodyJsonPath("entrySequence", index + 3)
            .withRequestBodyJsonPath("amount", listOf("15.59", "1.5", "3.12")[index])
            .withRequestBodyJsonPath("isReversal", false),
        )
      }

      @Nested
      @DisplayName("When the repayment originates in DPS")
      inner class DpsCreated {
        @BeforeEach
        fun setUp() {
          stubMultiEntryTransaction()
          sendMultiEntryRepaymentEvent(auditModuleName = "DPS_SYNCHRONISATION")
          waitForAnyProcessingToComplete("transactions-synchronisation-created-skipped")
        }

        @Test
        fun `will skip advance lookups and all repayments`() {
          financeNomisApiMockServer.verify(0, getRequestedFor(urlPathEqualTo("/transactions/$NOMIS_TRANSACTION_ID")))
          financeApi.verify(0, postRequestedFor(urlPathMatching("/sync/advances/.*/repay")))
          multiEntryAdvanceMappings.forEach { (deductionId) ->
            advancesNomisApiMockServer.verify(
              0,
              getRequestedFor(urlPathEqualTo("/finance/advances/deduction-id/$deductionId")),
            )
          }
        }
      }

      @Nested
      @DisplayName("When transaction mapping already exists")
      inner class TransactionAlreadyMapped {
        @BeforeEach
        fun setUp() {
          stubMultiEntryTransaction()
          stubMultiEntryAdvances()
          financeMappingApiMockServer.stubGetByNomisId(NOMIS_TRANSACTION_ID)
          financeApi.stubPostPrisonerTransaction(receipt.copy(action = SyncTransactionReceipt.Action.PROCESSED))
          sendMultiEntryRepaymentEvent()
          waitForAnyProcessingToComplete("transactions-synchronisation-created-success-additional")
          waitForAnyProcessingToComplete("finance-advances-synchronisation-updated-success", times = 3)
        }

        @Test
        fun `will repay all deduction entries without creating another transaction mapping`() {
          financeMappingApiMockServer.verify(0, postRequestedFor(urlPathEqualTo("/mapping/transactions")))
          (0..2).forEach { verifyMultiEntryRepayment(it) }
        }
      }

      @Nested
      @DisplayName("When a deduction advance mapping is missing")
      inner class AdvanceMappingMissing {
        private val missingDeductionId = 3497592L
        private val missingNomisAdvanceId = 7001L

        @BeforeEach
        fun setUp() {
          stubMultiEntryTransaction()
          stubMultiEntryAdvances(missingMappingForDeductionId = missingDeductionId)
          sendMultiEntryRepaymentEvent()
        }

        @Test
        fun `will retry the event after earlier repayments and fail at the unmapped deduction`() {
          await untilCallTo {
            awsSqsFinanceOffenderEventsDlqClient.countAllMessagesOnQueue(financeQueueOffenderEventsDlqUrl).get()
          } matches { it == 1 }

          verifyMultiEntryRepayment(index = 0, expectedCount = 2)
          verifyMultiEntryRepayment(index = 1, expectedCount = 0)
          verifyMultiEntryRepayment(index = 2, expectedCount = 0)
          advancesMappingApiMockServer.verify(
            exactly(2),
            getRequestedFor(urlPathEqualTo("/mapping/advances/nomis-id/$missingNomisAdvanceId")),
          )
          verify(telemetryClient, atLeastOnce()).trackEvent(
            eq("finance-advances-synchronisation-updated-error"),
            check {
              assertThat(it["offenderDeductionId"]).isEqualTo(missingDeductionId.toString())
            },
            isNull(),
          )
        }
      }

      @Nested
      @DisplayName("When transaction mapping creation detects a duplicate")
      inner class DuplicateTransactionMapping {
        private val duplicateMapping = TransactionMappingDto(
          nomisBookingId = BOOKING_ID,
          dpsTransactionId = DPS_TRANSACTION_ID,
          nomisTransactionId = NOMIS_TRANSACTION_ID,
          offenderNo = OFFENDER_ID_DISPLAY,
          mappingType = TransactionMappingDto.MappingType.NOMIS_CREATED,
        )
        private val existingMapping = duplicateMapping.copy(dpsTransactionId = UUID.randomUUID().toString())

        @BeforeEach
        fun setUp() {
          stubMultiEntryTransaction()
          stubMultiEntryAdvances()
          financeMappingApiMockServer.stubPostMapping(
            error = DuplicateErrorResponse(
              moreInfo = DuplicateErrorContent(
                duplicate = duplicateMapping,
                existing = existingMapping,
              ),
            ),
          )
          sendMultiEntryRepaymentEvent()
          waitForAnyProcessingToComplete("transaction-from-nomis-synch-duplicate")
          waitForAnyProcessingToComplete("finance-advances-synchronisation-updated-success", times = 3)
        }

        @Test
        fun `will repay all deduction entries despite duplicate transaction mapping`() {
          financeMappingApiMockServer.verify(1, postRequestedFor(urlPathEqualTo("/mapping/transactions")))
          (0..2).forEach { verifyMultiEntryRepayment(it) }
        }
      }

      @Nested
      @DisplayName("When transaction mapping creation fails")
      inner class TransactionMappingFailure {
        @Nested
        @DisplayName("Fails once")
        inner class FailsOnce {
          @BeforeEach
          fun setUp() {
            stubMultiEntryTransaction()
            stubMultiEntryAdvances()
            financeMappingApiMockServer.stubPostMappingFailureFollowedBySuccess()
            sendMultiEntryRepaymentEvent()
            waitForAnyProcessingToComplete("transactions-mapping-created-synchronisation-success")
            waitForAnyProcessingToComplete("finance-advances-synchronisation-updated-success", times = 3)
          }

          @Test
          fun `will repay all entries after retrying transaction mapping creation`() {
            financeMappingApiMockServer.verify(exactly(2), postRequestedFor(urlPathEqualTo("/mapping/transactions")))
            (0..2).forEach { verifyMultiEntryRepayment(it) }
          }
        }

        @Nested
        @DisplayName("Fails constantly")
        inner class FailsConstantly {
          @BeforeEach
          fun setUp() {
            stubMultiEntryTransaction()
            stubMultiEntryAdvances()
            financeMappingApiMockServer.stubPostMapping(status = HttpStatus.INTERNAL_SERVER_ERROR)
            sendMultiEntryRepaymentEvent()
            waitForAnyProcessingToComplete("transactions-synchronisation-created-success")
            waitForAnyProcessingToComplete("finance-advances-synchronisation-updated-success", times = 3)
            await untilCallTo {
              awsSqsFinanceOffenderEventsDlqClient.countAllMessagesOnQueue(financeQueueOffenderEventsDlqUrl).get()
            } matches { it == 1 }
          }

          @Test
          fun `will repay all entries even when transaction mapping retries fail`() {
            financeMappingApiMockServer.verify(exactly(3), postRequestedFor(urlPathEqualTo("/mapping/transactions")))
            (0..2).forEach { verifyMultiEntryRepayment(it) }
          }
        }
      }

      @Nested
      @DisplayName("When a later DPS repayment fails")
      inner class PartialRepaymentFailure {
        private val failedRepaymentIndex = 1
        private val failedRepaymentDpsId = multiEntryAdvanceMappings[failedRepaymentIndex].third

        @BeforeEach
        fun setUp() {
          stubMultiEntryTransaction()
          stubMultiEntryAdvances()
          financeApi.stubFor(
            post("/sync/advances/$failedRepaymentDpsId/repay").willReturn(serverError()),
          )
          sendMultiEntryRepaymentEvent()
          await untilCallTo {
            awsSqsFinanceOffenderEventsDlqClient.countAllMessagesOnQueue(financeQueueOffenderEventsDlqUrl).get()
          } matches { it == 1 }
        }

        @Test
        fun `will replay earlier successful repayments on retry and stop at the failing entry`() {
          verifyMultiEntryRepayment(index = 0, expectedCount = 2)
          verifyMultiEntryRepayment(index = failedRepaymentIndex, expectedCount = 2)
          verifyMultiEntryRepayment(index = 2, expectedCount = 0)
          verify(telemetryClient, atLeastOnce()).trackEvent(
            eq("finance-advances-synchronisation-updated-success"),
            check {
              assertThat(it["nomisTransactionEntrySequence"]).isEqualTo("3")
            },
            isNull(),
          )
          verify(telemetryClient, atLeastOnce()).trackEvent(
            eq("finance-advances-synchronisation-updated-error"),
            check {
              assertThat(it["nomisTransactionEntrySequence"]).isEqualTo("4")
              assertThat(it["offenderDeductionId"]).isEqualTo("3497592")
            },
            isNull(),
          )
        }
      }

      @Nested
      @DisplayName("Happy path for multiple advance repayments")
      inner class HappyPath {
        @BeforeEach
        fun setUp() {
          stubMultiEntryTransaction()
          stubMultiEntryAdvances()
          sendMultiEntryRepaymentEvent()
          waitForMultiEntryRepayments()
        }

        @Test
        fun `will repay all deduction entries in the transaction`() {
          multiEntryAdvanceMappings.forEachIndexed { index, (deductionId, nomisAdvanceId, _) ->
            advancesNomisApiMockServer.verify(
              1,
              getRequestedFor(urlPathEqualTo("/finance/advances/deduction-id/$deductionId")),
            )
            advancesMappingApiMockServer.verify(
              1,
              getRequestedFor(urlPathEqualTo("/mapping/advances/nomis-id/$nomisAdvanceId")),
            )
            verifyMultiEntryRepayment(index)
          }
        }
      }
    }

    @Nested
    @DisplayName("When the transaction mapping already exists")
    inner class TransactionAlreadyMapped {
      @BeforeEach
      fun setUp() {
        financeMappingApiMockServer.stubGetByNomisId(NOMIS_TRANSACTION_ID)
        financeApi.stubPostPrisonerTransaction(receipt.copy(action = SyncTransactionReceipt.Action.PROCESSED))
        sendRepaymentEvent()
        waitForAnyProcessingToComplete("transactions-synchronisation-created-success-additional", "finance-advances-synchronisation-updated-success")
      }

      @Test
      fun `will repay the advance without creating another mapping`() {
        verifyRepayment()
        financeMappingApiMockServer.verify(0, postRequestedFor(urlPathEqualTo("/mapping/transactions")))
      }
    }

    @Nested
    @DisplayName("When transaction mapping creation detects a duplicate")
    inner class DuplicateTransactionMapping {
      val duplicateMapping = TransactionMappingDto(
        nomisBookingId = BOOKING_ID,
        dpsTransactionId = DPS_TRANSACTION_ID,
        nomisTransactionId = NOMIS_TRANSACTION_ID,
        offenderNo = OFFENDER_ID_DISPLAY,
        mappingType = TransactionMappingDto.MappingType.NOMIS_CREATED,
      )
      val existingMapping = duplicateMapping.copy(dpsTransactionId = UUID.randomUUID().toString())

      @BeforeEach
      fun setUp() {
        financeMappingApiMockServer.stubPostMapping(
          error = DuplicateErrorResponse(
            moreInfo = DuplicateErrorContent(
              duplicate = duplicateMapping,
              existing = existingMapping,
            ),
          ),
        )
        sendRepaymentEvent()
        waitForAnyProcessingToComplete("transaction-from-nomis-synch-duplicate", "finance-advances-synchronisation-updated-success")
      }

      @Test
      fun `will report the duplicate mapping and still repay the advance once`() {
        verify(telemetryClient).trackEvent(
          eq("transaction-from-nomis-synch-duplicate"),
          check {
            assertThat(it["duplicateDpsTransactionId"]).isEqualTo(DPS_TRANSACTION_ID)
            assertThat(it["existingDpsTransactionId"]).isEqualTo(existingMapping.dpsTransactionId)
            assertThat(it["duplicateNomisTransactionId"]).isEqualTo(NOMIS_TRANSACTION_ID.toString())
            assertThat(it["existingNomisTransactionId"]).isEqualTo(NOMIS_TRANSACTION_ID.toString())
          },
          isNull(),
        )
        financeMappingApiMockServer.verify(1, postRequestedFor(urlPathEqualTo("/mapping/transactions")))
        verifyRepayment()
      }
    }

    @Nested
    @DisplayName("When transaction mapping creation fails")
    inner class TransactionMappingFailure {
      @Nested
      @DisplayName("Fails once")
      inner class FailsOnce {
        @BeforeEach
        fun setUp() {
          financeMappingApiMockServer.stubPostMappingFailureFollowedBySuccess()
          sendRepaymentEvent()
          waitForAnyProcessingToComplete("finance-advances-synchronisation-updated-success", "transactions-mapping-created-synchronisation-success")
        }

        @Test
        fun `will retry the mapping without repaying the advance twice`() {
          financeMappingApiMockServer.verify(exactly(2), postRequestedFor(urlPathEqualTo("/mapping/transactions")))
          verifyRepayment()
        }
      }

      @Nested
      @DisplayName("Fails constantly")
      inner class FailsConstantly {
        @BeforeEach
        fun setUp() {
          financeMappingApiMockServer.stubPostMapping(status = HttpStatus.INTERNAL_SERVER_ERROR)
          sendRepaymentEvent()
          await untilCallTo {
            awsSqsFinanceOffenderEventsDlqClient.countAllMessagesOnQueue(financeQueueOffenderEventsDlqUrl).get()
          } matches { it == 1 }
        }

        @Test
        fun `will still repay the advance when mapping retries fail`() {
          financeMappingApiMockServer.verify(exactly(3), postRequestedFor(urlPathEqualTo("/mapping/transactions")))
          verifyRepayment()
        }
      }
    }

    @Nested
    @DisplayName("When the advance mapping is missing")
    inner class AdvanceMappingMissing {
      @BeforeEach
      fun setUp() {
        advancesMappingApiMockServer.stubGetByNomisId(advance.id, mapping = null)
        sendRepaymentEvent()
      }

      @Test
      fun `will fail synchronisation without repaying or creating an advance mapping`() {
        verifyRepaymentFailure("/mapping/advances/nomis-id/${advance.id}")
        financeApi.verify(0, postRequestedFor(urlPathMatching("/sync/advances/.*/repay")))
        advancesMappingApiMockServer.verify(0, postRequestedFor(urlPathEqualTo("/mapping/advances")))
      }
    }

    @Nested
    @DisplayName("When the advance mapping lookup fails")
    inner class AdvanceMappingFailure {
      @BeforeEach
      fun setUp() {
        advancesMappingApiMockServer.stubGetByNomisIdFailure(advance.id)
        sendRepaymentEvent()
      }

      @Test
      fun `will retry and fail synchronisation without repaying the advance`() {
        verifyRepaymentFailure("/mapping/advances/nomis-id/${advance.id}")
        advancesMappingApiMockServer.verify(
          exactly(2),
          getRequestedFor(urlPathEqualTo("/mapping/advances/nomis-id/${advance.id}")),
        )
        financeApi.verify(0, postRequestedFor(urlPathMatching("/sync/advances/.*/repay")))
      }
    }

    @Nested
    @DisplayName("When the advance is missing in NOMIS")
    inner class AdvanceMissing {
      @BeforeEach
      fun setUp() {
        advancesNomisApiMockServer.stubGetAdvanceByDeductionId(deductionId, status = HttpStatus.NOT_FOUND)
        sendRepaymentEvent()
      }

      @Test
      fun `will fail synchronisation without looking up the mapping or repaying the advance`() {
        verifyRepaymentFailure("/finance/advances/deduction-id/$deductionId")
        advancesMappingApiMockServer.verify(0, getRequestedFor(urlPathEqualTo("/mapping/advances/nomis-id/${advance.id}")))
        financeApi.verify(0, postRequestedFor(urlPathMatching("/sync/advances/.*/repay")))
      }
    }

    @Nested
    @DisplayName("When the DPS repayment fails")
    inner class RepaymentFailure {
      @BeforeEach
      fun setUp() {
        financeApi.stubFor(post("/sync/advances/$dpsAdvanceId/repay").willReturn(serverError()))
        sendRepaymentEvent()
      }

      @Test
      fun `will retry repayment and track failure`() {
        verifyRepaymentFailure("/sync/advances/$dpsAdvanceId/repay")
        financeApi.verify(2, postRequestedFor(urlPathEqualTo("/sync/advances/$dpsAdvanceId/repay")))
      }
    }

    @Nested
    @DisplayName("When advance processing is disabled")
    @TestPropertySource(properties = ["offender_transactions.process.advances=false"])
    inner class AdvanceProcessingDisabled {
      @BeforeEach
      fun setUp() {
        sendRepaymentEvent()
        waitForAnyProcessingToComplete("transactions-synchronisation-created-success")
      }

      @Test
      fun `will synchronise the transaction without looking up or repaying the advance`() {
        financeApi.verify(1, postRequestedFor(urlPathEqualTo("/sync/offender-transactions")))
        financeMappingApiMockServer.verify(1, postRequestedFor(urlPathEqualTo("/mapping/transactions")))
        advancesNomisApiMockServer.verify(0, getRequestedFor(urlPathEqualTo("/finance/advances/deduction-id/$deductionId")))
        advancesMappingApiMockServer.verify(0, getRequestedFor(urlPathEqualTo("/mapping/advances/nomis-id/${advance.id}")))
        financeApi.verify(0, postRequestedFor(urlPathMatching("/sync/advances/.*/repay")))
      }
    }

    @Nested
    @DisplayName("When the transaction is not a deduction")
    inner class NotADeduction {
      @BeforeEach
      fun setUp() {
        financeNomisApiMockServer.stubGetPrisonerTransaction(
          bookingId = BOOKING_ID,
          transactionId = NOMIS_TRANSACTION_ID,
          response = listOf(repaymentTransaction.copy(type = "type")),
        )
        sendRepaymentEvent()
        waitForAnyProcessingToComplete("transactions-synchronisation-created-success")
      }

      @Test
      fun `will synchronise the transaction without repaying the advance`() {
        financeApi.verify(1, postRequestedFor(urlPathEqualTo("/sync/offender-transactions")))
        advancesNomisApiMockServer.verify(0, getRequestedFor(urlPathEqualTo("/finance/advances/deduction-id/$deductionId")))
        financeApi.verify(0, postRequestedFor(urlPathMatching("/sync/advances/.*/repay")))
      }
    }

    @Nested
    @DisplayName("When the deduction amount is zero")
    inner class ZeroAmount {
      @BeforeEach
      fun setUp() {
        financeNomisApiMockServer.stubGetPrisonerTransaction(
          bookingId = BOOKING_ID,
          transactionId = NOMIS_TRANSACTION_ID,
          response = listOf(repaymentTransaction.copy(amount = BigDecimal.ZERO)),
        )
        sendRepaymentEvent()
        waitForAnyProcessingToComplete("transactions-synchronisation-created-success")
      }

      @Test
      fun `will synchronise the transaction without repaying the advance`() {
        financeApi.verify(1, postRequestedFor(urlPathEqualTo("/sync/offender-transactions")))
        advancesNomisApiMockServer.verify(0, getRequestedFor(urlPathEqualTo("/finance/advances/deduction-id/$deductionId")))
        financeApi.verify(0, postRequestedFor(urlPathMatching("/sync/advances/.*/repay")))
      }
    }

    @Nested
    @DisplayName("When a DED TxnType is a credit reversal")
    inner class CreditReversal {
      private val creditEntry = repaymentTransaction.generalLedgerTransactions.first().copy(
        transactionId = NOMIS_TRANSACTION_ID,
        generalLedgerEntrySequence = 1,
        amount = BigDecimal("7.34"),
        type = "DED",
        postingType = GeneralLedgerTransactionDto.PostingType.CR,
        accountCode = 2102,
      )
      private val reversal = repaymentTransaction.copy(
        amount = BigDecimal("7.34"),
        postingType = OffenderTransactionDto.PostingType.CR,
        description = "REVERSE test",
        subAccountType = OffenderTransactionDto.SubAccountType.SPND,
        generalLedgerTransactions = listOf(
          creditEntry,
          creditEntry.copy(
            generalLedgerEntrySequence = 2,
            postingType = GeneralLedgerTransactionDto.PostingType.DR,
            accountCode = 2504,
          ),
        ),
      )

      @BeforeEach
      fun setUp() {
        financeNomisApiMockServer.stubGetPrisonerTransaction(
          bookingId = BOOKING_ID,
          transactionId = NOMIS_TRANSACTION_ID,
          response = listOf(reversal),
        )
      }

      @Nested
      inner class HappyPath {
        @Test
        fun `will synchronise the credit reversal and send a credit repayment`() {
          sendRepaymentEvent()
          waitForAnyProcessingToComplete("transactions-synchronisation-created-success", "finance-advances-synchronisation-updated-success")
          financeApi.verify(
            1,
            postRequestedFor(urlPathEqualTo("/sync/offender-transactions"))
              .withRequestBodyJsonPath("transactionId", NOMIS_TRANSACTION_ID)
              .withRequestBodyJsonPath("offenderTransactions[0].offenderDisplayId", OFFENDER_ID_DISPLAY)
              .withRequestBodyJsonPath("offenderTransactions[0].postingType", "CR")
              .withRequestBodyJsonPath("offenderTransactions[0].generalLedgerEntries[0].code", 2102)
              .withRequestBodyJsonPath("offenderTransactions[0].generalLedgerEntries[1].code", 2504),
          )
          advancesNomisApiMockServer.verify(1, getRequestedFor(urlPathEqualTo("/finance/advances/deduction-id/$deductionId")))
          advancesMappingApiMockServer.verify(1, getRequestedFor(urlPathEqualTo("/mapping/advances/nomis-id/${advance.id}")))
          financeApi.verify(
            postRequestedFor(urlPathEqualTo("/sync/advances/$dpsAdvanceId/repay"))
              .withRequestBodyJsonPath("transactionId", NOMIS_TRANSACTION_ID)
              .withRequestBodyJsonPath("entrySequence", 1)
              .withRequestBodyJsonPath("amount", "7.34")
              .withRequestBodyJsonPath("isReversal", true)
              .withRequestBodyJsonPath("caseloadId", reversal.caseloadId)
              .withRequestBodyJsonPath("description", reversal.description)
              .withRequestBodyJsonPath("createdBy", reversal.createdBy)
              .withRequestBodyJsonPath("createdAt", creditEntry.transactionTimestamp),
          )
        }
      }
    }

    fun sendRepaymentEvent(entrySequence: Int = 1, auditModuleName: String = "OTIDTACC") {
      financeOffenderEventsQueue.sendMessage(
        offenderTransactionEvent(entrySequence = entrySequence, auditModuleName = auditModuleName),
      )
    }

    fun verifyRepayment() {
      financeApi.verify(
        1,
        postRequestedFor(urlPathEqualTo("/sync/advances/$dpsAdvanceId/repay"))
          .withRequestBodyJsonPath("transactionId", NOMIS_TRANSACTION_ID)
          .withRequestBodyJsonPath("entrySequence", repaymentTransaction.transactionEntrySequence)
          .withRequestBodyJsonPath("amount", repaymentTransaction.amount)
          .withRequestBodyJsonPath("isReversal", false)
          .withRequestBodyJsonPath("caseloadId", repaymentTransaction.caseloadId)
          .withRequestBodyJsonPath("description", repaymentTransaction.description)
          .withRequestBodyJsonPath("createdBy", repaymentTransaction.createdBy)
          .withRequestBodyJsonPath("createdAt", repaymentTransaction.generalLedgerTransactions.first().transactionTimestamp),
      )
    }

    fun verifyRepaymentFailure(errorPath: String) {
      await untilCallTo {
        awsSqsFinanceOffenderEventsDlqClient.countAllMessagesOnQueue(financeQueueOffenderEventsDlqUrl).get()
      } matches { it == 1 }
      verify(telemetryClient, atLeastOnce()).trackEvent(
        eq("finance-advances-synchronisation-updated-error"),
        check {
          assertThat(it["prisonNumber"]).isEqualTo(OFFENDER_ID_DISPLAY)
          assertThat(it["nomisTransactionId"]).isEqualTo(NOMIS_TRANSACTION_ID.toString())
          assertThat(it["offenderDeductionId"]).isEqualTo(deductionId.toString())
          assertThat(it["error"]).endsWith(errorPath)
        },
        isNull(),
      )
      verify(telemetryClient, atLeastOnce()).trackEvent(
        eq("transactions-synchronisation-created-failed"),
        check {
          assertThat(it["nomisTransactionId"]).isEqualTo(NOMIS_TRANSACTION_ID.toString())
          assertThat(it["error"]).endsWith(errorPath)
        },
        isNull(),
      )
    }
  }

  @Nested
  @DisplayName("Write off advance transaction")
  inner class WriteOffAdvance {
    val dpsAdvanceId: UUID = UUID.randomUUID()
    val deductionId = 65432L
    val advance = prisonerAdvance(prisonNumber = OFFENDER_ID_DISPLAY)
    val writeOffTransaction = nomisGLTransactions(transactionId = NOMIS_TRANSACTION_ID).first().copy(
      type = "WRT",
      offenderDeductionId = deductionId,
      postingType = GeneralLedgerTransactionDto.PostingType.DR,
      accountCode = 4104,
    )

    @BeforeEach
    fun setUp() {
      financeNomisApiMockServer.stubGetPrisonerTransaction(
        bookingId = BOOKING_ID,
        transactionId = NOMIS_TRANSACTION_ID,
        response = emptyList(),
      )
      financeNomisApiMockServer.stubGetPrisonTransaction(
        transactionId = NOMIS_TRANSACTION_ID,
        response = listOf(
          writeOffTransaction.copy(
            generalLedgerEntrySequence = 2,
            postingType = GeneralLedgerTransactionDto.PostingType.CR,
            accountCode = 1502,
          ),
          writeOffTransaction,
        ),
      )
      financeMappingApiMockServer.stubGetByNomisId(NOMIS_TRANSACTION_ID, mapping = null)
      advancesNomisApiMockServer.stubGetAdvanceByDeductionId(deductionId, advance)
      advancesMappingApiMockServer.stubGetAdvanceByNomisIdOrNull(
        nomisAdvanceId = advance.id,
        dpsId = dpsAdvanceId.toString(),
      )
      financeApi.stubWriteOffAdvance(advanceUuid = dpsAdvanceId)
    }

    @Nested
    @DisplayName("When the write-off originates in DPS")
    inner class DpsCreated {
      @BeforeEach
      fun setUp() {
        sendWriteOffEvent(auditModuleName = "DPS_SYNCHRONISATION")
        waitForAnyProcessingToComplete("transactions-synchronisation-updated-skipped")
      }

      @Test
      fun `will not look up or write off the advance`() {
        financeNomisApiMockServer.verify(0, getRequestedFor(urlPathEqualTo("/transactions/$NOMIS_TRANSACTION_ID/general-ledger")))
        advancesNomisApiMockServer.verify(0, getRequestedFor(urlPathEqualTo("/finance/advances/deduction-id/$deductionId")))
        financeApi.verify(0, postRequestedFor(urlPathMatching("/sync/advances/.*/write-off")))
      }
    }

    @Nested
    @DisplayName("Happy path for advance write-off")
    inner class HappyPathWriteOffAdvance {
      @BeforeEach
      fun setUp() {
        sendWriteOffEvent()
        waitForAnyProcessingToComplete("finance-advances-synchronisation-updated-success")
      }

      @Test
      fun `will look up the advance by deduction id and write it off in DPS`() {
        advancesNomisApiMockServer.verify(
          1,
          getRequestedFor(urlPathEqualTo("/finance/advances/deduction-id/$deductionId")),
        )
        advancesMappingApiMockServer.verify(
          1,
          getRequestedFor(urlPathEqualTo("/mapping/advances/nomis-id/${advance.id}")),
        )
        financeApi.verify(
          1,
          postRequestedFor(urlPathEqualTo("/sync/advances/$dpsAdvanceId/write-off"))
            .withHeader("Idempotency-Key", equalTo(writeOffIdempotencyKey(writeOffTransaction)))
            .withRequestBodyJsonPath("writeOffDateTime", writeOffTransaction.transactionTimestamp)
            .withRequestBodyJsonPath("writtenOffBy", writeOffTransaction.lastModifiedBy ?: writeOffTransaction.createdBy)
            .withRequestBodyJsonPath("writtenOffAmount", writeOffTransaction.amount)
            .withRequestBodyJsonPath("isReversal", false),
        )
      }

      @Test
      fun `will track a write-off telemetry event for success`() {
        verify(telemetryClient).trackEvent(
          eq("finance-advances-synchronisation-updated-success"),
          check {
            assertThat(it["nomisTransactionId"]).isEqualTo(NOMIS_TRANSACTION_ID.toString())
            assertThat(it["nomisTransactionEntrySequence"]).isEqualTo(writeOffTransaction.transactionEntrySequence.toString())
            assertThat(it["nomisGLEntrySequence"]).isEqualTo(writeOffTransaction.generalLedgerEntrySequence.toString())
            assertThat(it["amount"]).isEqualTo(writeOffTransaction.amount.toString())
            assertThat(it["transactionType"]).isEqualTo("WRT")
            assertThat(it["offenderDeductionId"]).isEqualTo(deductionId.toString())
            assertThat(it["dpsAdvanceId"]).isEqualTo(dpsAdvanceId.toString())
          },
          isNull(),
        )
      }

      @Test
      fun `will not create an offender transaction or transaction mapping`() {
        financeApi.verify(0, postRequestedFor(urlPathEqualTo("/sync/offender-transactions")))
        financeMappingApiMockServer.verify(0, postRequestedFor(urlPathEqualTo("/mapping/transactions")))
      }
    }

    @Nested
    @DisplayName("When the advance mapping is missing")
    inner class AdvanceMappingMissing {
      @BeforeEach
      fun setUp() {
        advancesMappingApiMockServer.stubGetAdvanceByNomisIdOrNull(
          nomisAdvanceId = advance.id,
          mapping = null,
        )
        sendWriteOffEvent()
      }

      @Test
      fun `will fail synchronisation without writing off the advance`() {
        verifyWriteOffFailure("/mapping/advances/nomis-id/${advance.id}")
        financeApi.verify(0, postRequestedFor(urlPathMatching("/sync/advances/.*/write-off")))
      }
    }

    @Nested
    @DisplayName("When the advance mapping lookup fails")
    inner class AdvanceMappingFailure {
      @BeforeEach
      fun setUp() {
        advancesMappingApiMockServer.stubGetByNomisIdFailure(advance.id)
        sendWriteOffEvent()
      }

      @Test
      fun `will retry and fail synchronisation without writing off the advance`() {
        verifyWriteOffFailure("/mapping/advances/nomis-id/${advance.id}")
        advancesMappingApiMockServer.verify(
          exactly(2),
          getRequestedFor(urlPathEqualTo("/mapping/advances/nomis-id/${advance.id}")),
        )
        financeApi.verify(0, postRequestedFor(urlPathMatching("/sync/advances/.*/write-off")))
      }
    }

    @Nested
    @DisplayName("When the advance is missing in NOMIS")
    inner class AdvanceMissing {
      @BeforeEach
      fun setUp() {
        advancesNomisApiMockServer.stubGetAdvanceByDeductionId(
          deductionId,
          prisonerAdvance = advance,
          status = HttpStatus.NOT_FOUND,
        )
        sendWriteOffEvent()
      }

      @Test
      fun `will fail synchronisation without looking up the mapping or writing off the advance`() {
        verifyWriteOffFailure("/finance/advances/deduction-id/$deductionId")
        advancesMappingApiMockServer.verify(0, getRequestedFor(urlPathEqualTo("/mapping/advances/nomis-id/${advance.id}")))
        financeApi.verify(0, postRequestedFor(urlPathMatching("/sync/advances/.*/write-off")))
      }
    }

    @Nested
    @DisplayName("When the DPS write-off fails")
    inner class WriteOffFailure {
      @BeforeEach
      fun setUp() {
        financeApi.stubFor(post("/sync/advances/$dpsAdvanceId/write-off").willReturn(serverError()))
        sendWriteOffEvent()
      }

      @Test
      fun `will retry the write-off with the same idempotency key and track failure`() {
        verifyWriteOffFailure("/sync/advances/$dpsAdvanceId/write-off")
        financeApi.verify(
          2,
          postRequestedFor(urlPathEqualTo("/sync/advances/$dpsAdvanceId/write-off"))
            .withHeader("Idempotency-Key", equalTo(writeOffIdempotencyKey(writeOffTransaction))),
        )
      }
    }

    @Nested
    @DisplayName("When advance processing is disabled")
    @TestPropertySource(properties = ["offender_transactions.process.advances=false"])
    inner class AdvanceProcessingDisabled {
      @BeforeEach
      fun setUp() {
        sendWriteOffEvent()
        waitForAnyProcessingToComplete("transactions-synchronisation-gl-updated-ignored")
      }

      @Test
      fun `will not look up or write off the advance`() {
        advancesNomisApiMockServer.verify(0, getRequestedFor(urlPathEqualTo("/finance/advances/deduction-id/$deductionId")))
        financeApi.verify(0, postRequestedFor(urlPathMatching("/sync/advances/.*/write-off")))
      }
    }

    @Nested
    @DisplayName("When the transaction is not a write-off")
    inner class NotAWriteOff {
      @BeforeEach
      fun setUp() {
        financeNomisApiMockServer.stubGetPrisonTransaction(
          transactionId = NOMIS_TRANSACTION_ID,
          response = listOf(writeOffTransaction.copy(type = "DED")),
        )
        sendWriteOffEvent(transactionType = "DED")
        waitForAnyProcessingToComplete("transactions-synchronisation-gl-updated-ignored")
      }

      @Test
      fun `will not look up or write off the advance`() {
        advancesNomisApiMockServer.verify(0, getRequestedFor(urlPathEqualTo("/finance/advances/deduction-id/$deductionId")))
        financeApi.verify(0, postRequestedFor(urlPathMatching("/sync/advances/.*/write-off")))
      }
    }

    @Nested
    @DisplayName("When a WRT TxnType is a credit reversal")
    inner class CreditReversal {
      private val reversal = writeOffTransaction.copy(
        amount = BigDecimal("5.1"),
        postingType = GeneralLedgerTransactionDto.PostingType.CR,
        accountCode = 4104,
        description = "REV TEST - ADJUST",
        createdBy = "TEST_USER",
        lastModifiedBy = null,
      )

      @BeforeEach
      fun setUp() {
        financeNomisApiMockServer.stubGetPrisonTransaction(
          transactionId = NOMIS_TRANSACTION_ID,
          response = listOf(
            reversal.copy(
              generalLedgerEntrySequence = 2,
              postingType = GeneralLedgerTransactionDto.PostingType.DR,
              accountCode = 1502,
            ),
            reversal,
          ),
        )
      }

      @Nested
      inner class HappyPath {
        @Test
        fun `will synchronise the credit reversal and send a write-off reversal`() {
          sendWriteOffEvent()
          waitForAnyProcessingToComplete("finance-advances-synchronisation-updated-success")

          advancesNomisApiMockServer.verify(1, getRequestedFor(urlPathEqualTo("/finance/advances/deduction-id/$deductionId")))
          advancesMappingApiMockServer.verify(1, getRequestedFor(urlPathEqualTo("/mapping/advances/nomis-id/${advance.id}")))
          financeApi.verify(
            1,
            postRequestedFor(urlPathEqualTo("/sync/advances/$dpsAdvanceId/write-off"))
              .withHeader("Idempotency-Key", equalTo(writeOffIdempotencyKey(reversal)))
              .withRequestBodyJsonPath("writeOffDateTime", reversal.transactionTimestamp)
              .withRequestBodyJsonPath("writtenOffBy", reversal.lastModifiedBy ?: reversal.createdBy)
              .withRequestBodyJsonPath("writtenOffAmount", reversal.amount)
              .withRequestBodyJsonPath("isReversal", true),
          )
          financeApi.verify(0, postRequestedFor(urlPathEqualTo("/sync/offender-transactions")))
          financeMappingApiMockServer.verify(0, postRequestedFor(urlPathEqualTo("/mapping/transactions")))
        }
      }
    }

    private fun sendWriteOffEvent(
      auditModuleName: String = "OTDSUBAT",
      transactionType: String = "WRT",
    ) {
      financeOffenderEventsQueue.sendMessage(glTransactionEvent(transactionType = transactionType, auditModuleName = auditModuleName))
    }

    private fun writeOffIdempotencyKey(transaction: GeneralLedgerTransactionDto) = IdempotencyKeySupport.genGLTransactionIdempotencyKey(
      transactionId = transaction.transactionId,
      entrySequence = transaction.transactionEntrySequence,
    ).toString()

    private fun verifyWriteOffFailure(errorPath: String) {
      await untilCallTo {
        awsSqsFinanceOffenderEventsDlqClient.countAllMessagesOnQueue(financeQueueOffenderEventsDlqUrl).get()
      } matches { it == 1 }
      verify(telemetryClient, atLeastOnce()).trackEvent(
        eq("finance-advances-synchronisation-updated-error"),
        check {
          assertThat(it["nomisTransactionId"]).isEqualTo(NOMIS_TRANSACTION_ID.toString())
          assertThat(it["offenderDeductionId"]).isEqualTo(deductionId.toString())
          assertThat(it["error"]).endsWith(errorPath)
        },
        isNull(),
      )
      verify(telemetryClient, atLeastOnce()).trackEvent(
        eq("transactions-synchronisation-updated-failed"),
        check {
          assertThat(it["nomisTransactionId"]).isEqualTo(NOMIS_TRANSACTION_ID.toString())
          assertThat(it["error"]).endsWith(errorPath)
        },
        isNull(),
      )
    }
  }

  private fun Any.toJson(): String = jsonMapper.writeValueAsString(this)

  private fun offenderTransactionEvent(
    auditModuleName: String = "OTIDTACC",
    entrySequence: Int = 1,
  ) = SQSMessage(
    MessageId = "abcdef01-1111-2222-3333-111122223333",
    Type = "Notification",
    Message = TransactionEvent(
      transactionId = NOMIS_TRANSACTION_ID,
      entrySequence = entrySequence,
      caseload = "SWI",
      offenderIdDisplay = OFFENDER_ID_DISPLAY,
      bookingId = BOOKING_ID,
      transactionType = "DED",
      auditModuleName = auditModuleName,
    ).toJson(),
    MessageAttributes = MessageAttributes(EventType("OFFENDER_TRANSACTIONS-INSERTED", "String")),
  ).toJson()

  private fun glTransactionEvent(
    transactionType: String,
    auditModuleName: String,
  ) = SQSMessage(
    MessageId = "abcdef01-1111-2222-3333-111122223333",
    Type = "Notification",
    Message = GLTransactionEvent(
      transactionId = NOMIS_TRANSACTION_ID,
      entrySequence = 1,
      gLEntrySequence = 1,
      caseload = "SWI",
      offenderIdDisplay = OFFENDER_ID_DISPLAY,
      bookingId = BOOKING_ID,
      transactionType = transactionType,
      auditModuleName = auditModuleName,
    ).toJson(),
    MessageAttributes = MessageAttributes(EventType("GL_TRANSACTIONS-UPDATED", "String")),
  ).toJson()
}
