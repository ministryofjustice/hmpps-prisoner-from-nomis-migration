package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.calculatereleasedates

import com.github.tomakehurst.wiremock.client.WireMock.anyUrl
import com.github.tomakehurst.wiremock.client.WireMock.deleteRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.putRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.mockito.kotlin.check
import org.mockito.kotlin.eq
import org.mockito.kotlin.isNull
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.springframework.beans.factory.annotation.Autowired
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.calculatereleasedates.CalculateReleaseDatesDpsApiExtension.Companion.calculateReleaseDatesApi
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.calculatereleasedates.CalculateReleaseDatesDpsApiMockServer.Companion.mappingResult
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.calculatereleasedates.model.LegacySentenceCalculationDto
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.integration.sendMessage
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.wiremock.NomisApiExtension.Companion.nomisApi
import uk.gov.justice.hmpps.sqs.HmppsQueue
import java.time.LocalDate

class CalculateReleaseDatesSynchronisationIntTest : CalculateReleaseDatesIntegrationTestBase() {
  override fun getQueues(): List<HmppsQueue> = listOf(calculateReleaseDatesEventQueue)

  @Autowired
  private lateinit var nomisApiMock: CalculateReleaseDatesNomisApiMockServer

  private val dpsApiMock = calculateReleaseDatesApi

  private val nomisCalculationId = 98765L
  private val bookingId = 123456L
  private val offenderNo = "A1234KT"

  @Nested
  @DisplayName("OFFENDER_SENT_CALCULATIONS-INSERTED")
  inner class SentenceCalculationInserted {
    private val eventType = "OFFENDER_SENT_CALCULATIONS-INSERTED"

    @Nested
    inner class WhenCreatedInDps {
      @BeforeEach
      fun setUp() {
        calculateReleaseDatesEventQueue.sendMessage(
          calculateReleaseDatesEventMessage(
            eventType = eventType,
            sentenceCalculationId = nomisCalculationId,
            auditModuleName = "DPS_SYNCHRONISATION",
          ),
        ).also { waitForAnyProcessingToComplete() }
      }

      @Test
      fun `will track skipped telemetry`() {
        verify(telemetryClient).trackEvent(
          eq("calculatereleasedates-synchronisation-sentence-calculation-created-skipped"),
          check {
            assertThat(it["offenderNo"]).isEqualTo(offenderNo)
            assertThat(it["bookingId"]).isEqualTo("$bookingId")
            assertThat(it["nomisCalculationId"]).isEqualTo("$nomisCalculationId")
          },
          isNull(),
        )
      }

      @Test
      fun `will not call nomis or dps apis`() {
        nomisApi.verify(0, getRequestedFor(anyUrl()))
        dpsApiMock.verify(0, postRequestedFor(anyUrl()))
      }
    }

    @Nested
    inner class WhenCreatedInNomis {
      @BeforeEach
      fun setUp() {
        nomisApiMock.stubGetSentenceCalculation(
          offenderSentenceCalculationId = nomisCalculationId,
          response = CalculateReleaseDatesNomisApiMockServer.sentenceCalculationResponse(
            id = nomisCalculationId,
            bookingId = bookingId,
            offenderNo = offenderNo,
          ),
        )
        dpsApiMock.stubSyncNew(mappingResult(nomisCalculationId = nomisCalculationId, crdsCalculationId = 6789))

        calculateReleaseDatesEventQueue.sendMessage(
          calculateReleaseDatesEventMessage(eventType = eventType, sentenceCalculationId = nomisCalculationId),
        ).also { waitForAnyProcessingToComplete() }
      }

      @Test
      fun `will track success telemetry`() {
        verify(telemetryClient).trackEvent(
          eq("calculatereleasedates-synchronisation-sentence-calculation-created-success"),
          check {
            assertThat(it["offenderNo"]).isEqualTo(offenderNo)
            assertThat(it["bookingId"]).isEqualTo("$bookingId")
            assertThat(it["nomisCalculationId"]).isEqualTo("$nomisCalculationId")
            assertThat(it["crdsCalculationId"]).isEqualTo("6789")
          },
          isNull(),
        )
      }

      @Test
      fun `will retrieve the sentence calculation from nomis`() {
        nomisApiMock.verify(getRequestedFor(urlPathEqualTo("/sentence-calculations/$nomisCalculationId")))
      }

      @Test
      fun `will sync the sentence calculation into DPS`() {
        val request: LegacySentenceCalculationDto = CalculateReleaseDatesDpsApiExtension.getRequestBody(
          postRequestedFor(urlPathEqualTo("/legacy-sentence-calculation/sync")),
        )
        assertThat(request.nomisCalculationId).isEqualTo(nomisCalculationId)
        assertThat(request.prisonerId).isEqualTo(offenderNo)
        assertThat(request.bookingId).isEqualTo(bookingId)
        assertThat(request.calculationReasonCode).isEqualTo("NEW")
        assertThat(request.crdCalculatedDate).isEqualTo(LocalDate.parse("2030-01-02"))
      }
    }

    @Nested
    inner class WhenNoMatchingCrdsCalculation {
      @BeforeEach
      fun setUp() {
        nomisApiMock.stubGetSentenceCalculation(offenderSentenceCalculationId = nomisCalculationId)
        dpsApiMock.stubSyncNew(mappingResult(nomisCalculationId = nomisCalculationId, crdsCalculationId = null))

        calculateReleaseDatesEventQueue.sendMessage(
          calculateReleaseDatesEventMessage(eventType = eventType, sentenceCalculationId = nomisCalculationId),
        ).also { waitForAnyProcessingToComplete() }
      }

      @Test
      fun `will track success telemetry without a CRDS calculation id`() {
        verify(telemetryClient).trackEvent(
          eq("calculatereleasedates-synchronisation-sentence-calculation-created-success"),
          check {
            assertThat(it["nomisCalculationId"]).isEqualTo("$nomisCalculationId")
            assertThat(it).doesNotContainKey("crdsCalculationId")
          },
          isNull(),
        )
      }
    }

    @Nested
    inner class WhenDpsFails {
      @BeforeEach
      fun setUp() {
        nomisApiMock.stubGetSentenceCalculation(offenderSentenceCalculationId = nomisCalculationId)
        dpsApiMock.stubSyncNewError()

        calculateReleaseDatesEventQueue.sendMessage(
          calculateReleaseDatesEventMessage(eventType = eventType, sentenceCalculationId = nomisCalculationId),
        ).also { waitForAnyProcessingToComplete("calculatereleasedates-synchronisation-sentence-calculation-created-error", times = 2) }
      }

      @Test
      fun `will track error telemetry for each attempt`() {
        verify(telemetryClient, times(2)).trackEvent(
          eq("calculatereleasedates-synchronisation-sentence-calculation-created-error"),
          check {
            assertThat(it["nomisCalculationId"]).isEqualTo("$nomisCalculationId")
            assertThat(it["error"]).contains("500")
          },
          isNull(),
        )
      }
    }
  }

  @Nested
  @DisplayName("OFFENDER_SENT_CALCULATIONS-UPDATED")
  inner class SentenceCalculationUpdated {
    private val eventType = "OFFENDER_SENT_CALCULATIONS-UPDATED"

    @Nested
    inner class WhenUpdatedInDps {
      @BeforeEach
      fun setUp() {
        calculateReleaseDatesEventQueue.sendMessage(
          calculateReleaseDatesEventMessage(
            eventType = eventType,
            sentenceCalculationId = nomisCalculationId,
            auditModuleName = "DPS_SYNCHRONISATION",
          ),
        ).also { waitForAnyProcessingToComplete() }
      }

      @Test
      fun `will track skipped telemetry`() {
        verify(telemetryClient).trackEvent(
          eq("calculatereleasedates-synchronisation-sentence-calculation-updated-skipped"),
          check {
            assertThat(it["offenderNo"]).isEqualTo(offenderNo)
            assertThat(it["bookingId"]).isEqualTo("$bookingId")
            assertThat(it["nomisCalculationId"]).isEqualTo("$nomisCalculationId")
          },
          isNull(),
        )
      }

      @Test
      fun `will not call nomis or dps apis`() {
        nomisApi.verify(0, getRequestedFor(anyUrl()))
        dpsApiMock.verify(0, putRequestedFor(anyUrl()))
      }
    }

    @Nested
    inner class WhenUpdatedInNomis {
      @BeforeEach
      fun setUp() {
        nomisApiMock.stubGetSentenceCalculation(
          offenderSentenceCalculationId = nomisCalculationId,
          response = CalculateReleaseDatesNomisApiMockServer.sentenceCalculationResponse(
            id = nomisCalculationId,
            bookingId = bookingId,
            offenderNo = offenderNo,
          ),
        )
        dpsApiMock.stubSyncUpdated(mappingResult(nomisCalculationId = nomisCalculationId, crdsCalculationId = 6789))

        calculateReleaseDatesEventQueue.sendMessage(
          calculateReleaseDatesEventMessage(eventType = eventType, sentenceCalculationId = nomisCalculationId),
        ).also { waitForAnyProcessingToComplete() }
      }

      @Test
      fun `will track success telemetry`() {
        verify(telemetryClient).trackEvent(
          eq("calculatereleasedates-synchronisation-sentence-calculation-updated-success"),
          check {
            assertThat(it["offenderNo"]).isEqualTo(offenderNo)
            assertThat(it["bookingId"]).isEqualTo("$bookingId")
            assertThat(it["nomisCalculationId"]).isEqualTo("$nomisCalculationId")
            assertThat(it["crdsCalculationId"]).isEqualTo("6789")
          },
          isNull(),
        )
      }

      @Test
      fun `will retrieve the sentence calculation from nomis`() {
        nomisApiMock.verify(getRequestedFor(urlPathEqualTo("/sentence-calculations/$nomisCalculationId")))
      }

      @Test
      fun `will sync the sentence calculation into DPS`() {
        val request: LegacySentenceCalculationDto = CalculateReleaseDatesDpsApiExtension.getRequestBody(
          putRequestedFor(urlPathEqualTo("/legacy-sentence-calculation/sync")),
        )
        assertThat(request.nomisCalculationId).isEqualTo(nomisCalculationId)
        assertThat(request.prisonerId).isEqualTo(offenderNo)
        assertThat(request.bookingId).isEqualTo(bookingId)
        assertThat(request.calculationReasonCode).isEqualTo("NEW")
        assertThat(request.crdCalculatedDate).isEqualTo(LocalDate.parse("2030-01-02"))
      }
    }

    @Nested
    inner class WhenNoMatchingCrdsCalculation {
      @BeforeEach
      fun setUp() {
        nomisApiMock.stubGetSentenceCalculation(offenderSentenceCalculationId = nomisCalculationId)
        dpsApiMock.stubSyncUpdated(mappingResult(nomisCalculationId = nomisCalculationId, crdsCalculationId = null))

        calculateReleaseDatesEventQueue.sendMessage(
          calculateReleaseDatesEventMessage(eventType = eventType, sentenceCalculationId = nomisCalculationId),
        ).also { waitForAnyProcessingToComplete() }
      }

      @Test
      fun `will track success telemetry without a CRDS calculation id`() {
        verify(telemetryClient).trackEvent(
          eq("calculatereleasedates-synchronisation-sentence-calculation-updated-success"),
          check {
            assertThat(it["nomisCalculationId"]).isEqualTo("$nomisCalculationId")
            assertThat(it).doesNotContainKey("crdsCalculationId")
          },
          isNull(),
        )
      }
    }

    @Nested
    inner class WhenDpsFails {
      @BeforeEach
      fun setUp() {
        nomisApiMock.stubGetSentenceCalculation(offenderSentenceCalculationId = nomisCalculationId)
        dpsApiMock.stubSyncUpdatedError()

        calculateReleaseDatesEventQueue.sendMessage(
          calculateReleaseDatesEventMessage(eventType = eventType, sentenceCalculationId = nomisCalculationId),
        ).also { waitForAnyProcessingToComplete("calculatereleasedates-synchronisation-sentence-calculation-updated-error", times = 2) }
      }

      @Test
      fun `will track error telemetry for each attempt`() {
        verify(telemetryClient, times(2)).trackEvent(
          eq("calculatereleasedates-synchronisation-sentence-calculation-updated-error"),
          check {
            assertThat(it["nomisCalculationId"]).isEqualTo("$nomisCalculationId")
            assertThat(it["error"]).contains("500")
          },
          isNull(),
        )
      }
    }
  }

  @Nested
  @DisplayName("OFFENDER_SENT_CALCULATIONS-DELETED")
  inner class SentenceCalculationDeleted {
    private val eventType = "OFFENDER_SENT_CALCULATIONS-DELETED"

    @Nested
    inner class WhenDeletedInDps {
      @BeforeEach
      fun setUp() {
        calculateReleaseDatesEventQueue.sendMessage(
          calculateReleaseDatesEventMessage(
            eventType = eventType,
            sentenceCalculationId = nomisCalculationId,
            auditModuleName = "DPS_SYNCHRONISATION",
          ),
        ).also { waitForAnyProcessingToComplete() }
      }

      @Test
      fun `will track skipped telemetry`() {
        verify(telemetryClient).trackEvent(
          eq("calculatereleasedates-synchronisation-sentence-calculation-deleted-skipped"),
          check {
            assertThat(it["offenderNo"]).isEqualTo(offenderNo)
            assertThat(it["bookingId"]).isEqualTo("$bookingId")
            assertThat(it["nomisCalculationId"]).isEqualTo("$nomisCalculationId")
          },
          isNull(),
        )
      }

      @Test
      fun `will not call dps api`() {
        dpsApiMock.verify(0, deleteRequestedFor(anyUrl()))
      }
    }

    @Nested
    inner class WhenDeletedInNomis {
      @BeforeEach
      fun setUp() {
        dpsApiMock.stubSyncDeleted(nomisCalculationId = nomisCalculationId)

        calculateReleaseDatesEventQueue.sendMessage(
          calculateReleaseDatesEventMessage(eventType = eventType, sentenceCalculationId = nomisCalculationId),
        ).also { waitForAnyProcessingToComplete() }
      }

      @Test
      fun `will track success telemetry`() {
        verify(telemetryClient).trackEvent(
          eq("calculatereleasedates-synchronisation-sentence-calculation-deleted-success"),
          check {
            assertThat(it["offenderNo"]).isEqualTo(offenderNo)
            assertThat(it["bookingId"]).isEqualTo("$bookingId")
            assertThat(it["nomisCalculationId"]).isEqualTo("$nomisCalculationId")
          },
          isNull(),
        )
      }

      @Test
      fun `will not call nomis api`() {
        nomisApi.verify(0, getRequestedFor(anyUrl()))
      }

      @Test
      fun `will delete the sentence calculation in DPS`() {
        dpsApiMock.verify(deleteRequestedFor(urlPathEqualTo("/legacy-sentence-calculation/sync/$nomisCalculationId")))
      }
    }

    @Nested
    inner class WhenDpsFails {
      @BeforeEach
      fun setUp() {
        dpsApiMock.stubSyncDeletedError(nomisCalculationId = nomisCalculationId)

        calculateReleaseDatesEventQueue.sendMessage(
          calculateReleaseDatesEventMessage(eventType = eventType, sentenceCalculationId = nomisCalculationId),
        ).also { waitForAnyProcessingToComplete("calculatereleasedates-synchronisation-sentence-calculation-deleted-error", times = 2) }
      }

      @Test
      fun `will track error telemetry for each attempt`() {
        verify(telemetryClient, times(2)).trackEvent(
          eq("calculatereleasedates-synchronisation-sentence-calculation-deleted-error"),
          check {
            assertThat(it["nomisCalculationId"]).isEqualTo("$nomisCalculationId")
            assertThat(it["error"]).contains("500")
          },
          isNull(),
        )
      }
    }
  }
}
