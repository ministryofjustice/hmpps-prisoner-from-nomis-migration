package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.courtsentencing

import com.github.tomakehurst.wiremock.client.WireMock.anyUrl
import com.github.tomakehurst.wiremock.client.WireMock.deleteRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.equalTo
import com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath
import com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.putRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo
import org.assertj.core.api.Assertions.assertThat
import org.awaitility.kotlin.await
import org.awaitility.kotlin.untilAsserted
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.eq
import org.mockito.kotlin.check
import org.mockito.kotlin.isNotNull
import org.mockito.kotlin.isNull
import org.mockito.kotlin.verify
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpStatus.NOT_FOUND
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.courtsentencing.CourtSentencingDpsApiExtension.Companion.dpsCourtSentencingServer
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.courtsentencing.CourtSentencingDpsApiExtension.Companion.reconciliationCourtAppearance
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.courtsentencing.CourtSentencingDpsApiExtension.Companion.reconciliationCourtCase
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.courtsentencing.model.LegacyCharge
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.courtsentencing.model.LegacyCourtAppearance
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.courtsentencing.model.MigrationCreateChargeResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.courtsentencing.model.MigrationCreateCourtAppearanceResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.courtsentencing.model.MigrationCreateCourtCaseResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.courtsentencing.model.MigrationCreateCourtCasesResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.courtsentencing.model.MigrationCreatePeriodLengthResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.courtsentencing.model.MigrationCreateSentenceResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.courtsentencing.model.MigrationSentenceId
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.courtsentencing.model.NomisPeriodLengthId
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.CaseIdentifierResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.CourtOrderResponse
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.UUID

private const val DPS_SENTENCE_ID = "c1c1e2e2-2e3e-3e3e-3e3e-3e3e3e3e3e3e"
private const val DPS_TERM_ID = "d5c1e2e2-2e3e-3e3e-3e3e-3e3e3e3e3e3d"
private const val DPS_CASE_ID = "c7c1e2e2-2e3e-3e3e-3e3e-3e3e3e3e3e3d"
private const val DPS_APPEARANCE_ID = "d8c1e3e3-3e3e-3e3e-3e3e-3e3e3e3d7d7d"
private const val NOMIS_COURT_CASE_ID = 1234L
private const val NOMIS_COURT_APPEARANCE_ID = 5555L
private const val NOMIS_COURT_CHARGE_ID = 8888L
private const val NOMIS_COURT_CHARGE_2_ID = 9999L
private const val NOMIS_BOOKING_ID = 12344321L
private const val DPS_CHARGE_ID = "f1c1e3e3-3e3e-3e3e-3e3e-3e3e3e3e3e3e"
private const val DPS_CHARGE_2_ID = "d1c1e2e2-2e3e-3e3e-3e3e-3e3e3e3e3e3e"

class CourtSentencingRepairResourceIntTest(
  @Autowired private val courtSentencingMappingApiMockServer: CourtSentencingMappingApiMockServer,
  @Autowired private val courtSentencingNomisApiMockServer: CourtSentencingNomisApiMockServer,
) : CourtSentencingIntegrationTestBase() {

  @Nested
  @DisplayName("PUT /prisoners/{offenderNo}/booking-id/{bookingId}/court-sentencing/court-cases/{caseId}/status/repair")
  inner class RepairCourtCase {
    val offenderNo = "A1234KT"
    val bookingId = 12344321L
    val caseId = 1234L
    val dpsCaseId = UUID.randomUUID().toString()

    @Nested
    inner class Security {

      @Test
      internal fun `must have valid token`() {
        webTestClient.put().uri(
          "/prisoners/{offenderNo}/booking-id/{bookingId}/court-sentencing/court-cases/{caseId}/status/repair",
          offenderNo,
          bookingId,
          caseId,
        )
          .header("Content-Type", "application/json")
          .exchange()
          .expectStatus().isUnauthorized
      }

      @Test
      internal fun `must have correct role`() {
        webTestClient.put().uri(
          "/prisoners/{offenderNo}/booking-id/{bookingId}/court-sentencing/court-cases/{caseId}/status/repair",
          offenderNo,
          bookingId,
          caseId,
        )
          .headers(setAuthorisation(roles = listOf("ROLE_MIGRATE_BANANAS")))
          .header("Content-Type", "application/json")
          .exchange()
          .expectStatus().isForbidden
      }
    }

    @Nested
    inner class HappyPath {

      @BeforeEach
      internal fun setup() {
        courtSentencingNomisApiMockServer.stubGetCourtCase(
          courtCaseId = caseId,
          bookingId = bookingId,
          offenderNo = offenderNo,
        )

        courtSentencingMappingApiMockServer.stubGetByNomisId(
          nomisCourtCaseId = caseId,
          dpsCourtCaseId = dpsCaseId,
        )

        dpsCourtSentencingServer.stubPutCourtCaseForUpdate(courtCaseId = dpsCaseId)

        webTestClient.put().uri(
          "/prisoners/{offenderNo}/booking-id/{bookingId}/court-sentencing/court-cases/{caseId}/status/repair",
          offenderNo,
          bookingId,
          caseId,
        )
          .headers(setAuthorisation(roles = listOf("PRISONER_FROM_NOMIS__UPDATE__RW")))
          .header("Content-Type", "application/json")
          .exchange()
          .expectStatus().isOk
      }

      @Test
      fun `will update DPS with the changes`() {
        dpsCourtSentencingServer.verify(
          1,
          putRequestedFor(urlPathEqualTo("/legacy/court-case/$dpsCaseId"))
            .withRequestBody(matchingJsonPath("bookingId", equalTo(bookingId.toString()))),
        )
      }

      @Test
      fun `will track a telemetry event for success`() {
        verify(telemetryClient).trackEvent(
          eq("court-case-synchronisation-updated-success"),
          check {
            assertThat(it["offenderNo"]).isEqualTo(offenderNo)
            assertThat(it["nomisBookingId"]).isEqualTo(bookingId.toString())
            assertThat(it["nomisCourtCaseId"]).isEqualTo(caseId.toString())
            assertThat(it["dpsCourtCaseId"]).isEqualTo(dpsCaseId)
          },
          isNull(),
        )
        verify(telemetryClient).trackEvent(
          eq("court-sentencing-prisoner-case-status-repaired"),
          check {
            assertThat(it["offenderNo"]).isEqualTo(offenderNo)
            assertThat(it["nomisBookingId"]).isEqualTo(bookingId.toString())
            assertThat(it["nomisCourtCaseId"]).isEqualTo(caseId.toString())
          },
          isNull(),
        )
      }
    }
  }

  @Nested
  @DisplayName("POST /prisoners/{offenderNo}/booking-id/{bookingId}/court-sentencing/sentences/{sentenceSeq}/terms/{termSeq}/repair")
  inner class RepairSentenceTermInsert {
    val offenderNo = "A1234KT"
    val bookingId = 12344321L
    val sentenceSeq = 3
    val termSeq = 2

    @Nested
    inner class Security {

      @Test
      internal fun `must have valid token`() {
        webTestClient.post().uri(
          "/prisoners/{offenderNo}/booking-id/{bookingId}/court-sentencing/sentences/{sentenceSeq}/terms/{termSeq}/repair",
          offenderNo,
          bookingId,
          sentenceSeq,
          termSeq,
        )
          .header("Content-Type", "application/json")
          .exchange()
          .expectStatus().isUnauthorized
      }

      @Test
      internal fun `must have correct role`() {
        webTestClient.post().uri(
          "/prisoners/{offenderNo}/booking-id/{bookingId}/court-sentencing/sentences/{sentenceSeq}/terms/{termSeq}/repair",
          offenderNo,
          bookingId,
          sentenceSeq,
          termSeq,
        )
          .headers(setAuthorisation(roles = listOf("ROLE_MIGRATE_BANANAS")))
          .header("Content-Type", "application/json")
          .exchange()
          .expectStatus().isForbidden
      }
    }

    @Nested
    inner class HappyPath {

      @BeforeEach
      internal fun setup() {
        courtSentencingNomisApiMockServer.stubGetSentenceTerm(
          sentenceSequence = sentenceSeq,
          termSequence = termSeq,
          bookingId = bookingId,
          offenderNo = offenderNo,
        )

        courtSentencingMappingApiMockServer.stubGetSentenceByNomisId(
          nomisSentenceSequence = sentenceSeq,
          nomisBookingId = bookingId,
          dpsSentenceId = DPS_SENTENCE_ID,
        )
        courtSentencingMappingApiMockServer.stubGetSentenceTermByNomisId(status = NOT_FOUND)

        dpsCourtSentencingServer.stubPostPeriodLengthForCreate(
          periodLengthId = DPS_TERM_ID,
          sentenceId = DPS_SENTENCE_ID,
          appearanceId = DPS_APPEARANCE_ID,
          caseId = DPS_CASE_ID,
          prisonerId = offenderNo,
        )

        courtSentencingMappingApiMockServer.stubPostSentenceTermMapping()

        webTestClient.post().uri(
          "/prisoners/{offenderNo}/booking-id/{bookingId}/court-sentencing/sentences/{sentenceSeq}/terms/{termSeq}/repair",
          offenderNo,
          bookingId,
          sentenceSeq,
          termSeq,
        )
          .headers(setAuthorisation(roles = listOf("PRISONER_FROM_NOMIS__UPDATE__RW")))
          .header("Content-Type", "application/json")
          .exchange()
          .expectStatus().isOk
      }

      @Test
      fun `will update DPS with the changes`() {
        dpsCourtSentencingServer.verify(
          1,
          postRequestedFor(urlPathEqualTo("/legacy/period-length"))
            .withRequestBody(matchingJsonPath("sentenceUuid", equalTo(DPS_SENTENCE_ID))),
        )
      }

      @Test
      fun `will track a telemetry event for success`() {
        verify(telemetryClient).trackEvent(
          eq("court-sentencing-prisoner-sentence-term-repaired"),
          check {
            assertThat(it["offenderNo"]).isEqualTo(offenderNo)
            assertThat(it["nomisBookingId"]).isEqualTo(bookingId.toString())
            assertThat(it["nomisSentenceSequence"]).isEqualTo(sentenceSeq.toString())
            assertThat(it["nomisTermSequence"]).isEqualTo(termSeq.toString())
          },
          isNull(),
        )
        verify(telemetryClient).trackEvent(
          eq("sentence-term-synchronisation-created-success"),
          check {
            assertThat(it["offenderNo"]).isEqualTo(offenderNo)
            assertThat(it["nomisBookingId"]).isEqualTo(bookingId.toString())
            assertThat(it["nomisSentenceSequence"]).isEqualTo(sentenceSeq.toString())
            assertThat(it["nomisTermSequence"]).isEqualTo(termSeq.toString())
            assertThat(it["dpsTermId"]).isEqualTo(DPS_TERM_ID)
          },
          isNull(),
        )
      }
    }
  }

  @Nested
  @DisplayName("POST /prisoners/{offenderNo}/booking-id/{bookingId}/court-sentencing/case/{caseId}/sentences/{sentenceSeq}/sentence-level/{sentenceLevel}/sentence-category/{sentenceCategory}/repair")
  inner class RepairSentenceInsert {
    val offenderNo = "A1234KT"
    val bookingId = 12344321L
    val sentenceSeq = 3
    val sentenceCategory = "2003"
    val sentenceLevel = "IND"
    val caseId = 8L

    @Nested
    inner class Security {

      @Test
      internal fun `must have valid token`() {
        webTestClient.post().uri(
          "/prisoners/{offenderNo}/booking-id/{bookingId}/court-sentencing/case/{caseId}/sentences/{sentenceSeq}/sentence-level/{sentenceLevel}/sentence-category/{sentenceCategory/repair",
          offenderNo,
          bookingId,
          caseId,
          sentenceSeq,
          sentenceLevel,
          sentenceCategory,
        )
          .header("Content-Type", "application/json")
          .exchange()
          .expectStatus().isUnauthorized
      }

      @Test
      internal fun `must have correct role`() {
        webTestClient.post().uri(
          "/prisoners/{offenderNo}/booking-id/{bookingId}/court-sentencing/case/{caseId}/sentences/{sentenceSeq}/sentence-level/{sentenceLevel}/sentence-category/{sentenceCategory/repair",
          offenderNo,
          bookingId,
          caseId,
          sentenceSeq,
          sentenceLevel,
          sentenceCategory,
        )
          .headers(setAuthorisation(roles = listOf("ROLE_MIGRATE_BANANAS")))
          .header("Content-Type", "application/json")
          .exchange()
          .expectStatus().isForbidden
      }
    }

    @Nested
    inner class HappyPath {

      @BeforeEach
      internal fun setup() {
        courtSentencingMappingApiMockServer.stubGetByNomisId(caseId, DPS_CASE_ID)
        courtSentencingMappingApiMockServer.stubGetCourtAppearanceByNomisId(
          nomisCourtAppearanceId = NOMIS_COURT_APPEARANCE_ID,
          dpsCourtAppearanceId = DPS_APPEARANCE_ID,
        )
        courtSentencingMappingApiMockServer.stubGetCourtChargeByNomisId(
          nomisCourtChargeId = 101,
          dpsCourtChargeId = DPS_CHARGE_ID,
        )

        courtSentencingMappingApiMockServer.stubGetCourtChargeByNomisId(
          nomisCourtChargeId = 102,
          dpsCourtChargeId = DPS_CHARGE_2_ID,
        )

        courtSentencingMappingApiMockServer.stubGetSentenceByNomisId(status = NOT_FOUND)

        courtSentencingNomisApiMockServer.stubGetSentence(
          sentenceSequence = sentenceSeq,
          caseId = caseId,
          bookingId = bookingId,
          offenderNo = offenderNo,
          courtOrder = CourtOrderResponse(
            eventId = NOMIS_COURT_APPEARANCE_ID,
            id = 2,
            courtDate = LocalDate.of(2020, 4, 4),
            issuingCourt = "MDI",
            orderType = "IMP",
            orderStatus = "Active",
            sentencePurposes = emptyList(),
          ),
        )

        dpsCourtSentencingServer.stubPostSentenceForCreate(
          sentenceId = DPS_SENTENCE_ID,
        )

        courtSentencingMappingApiMockServer.stubPostSentenceMapping()

        webTestClient.post().uri(
          "/prisoners/{offenderNo}/booking-id/{bookingId}/court-sentencing/case/{caseId}/sentences/{sentenceSeq}/sentence-level/{sentenceLevel}/sentence-category/{sentenceCategory}/repair",
          offenderNo,
          bookingId,
          caseId,
          sentenceSeq,
          sentenceLevel,
          sentenceCategory,
        )
          .headers(setAuthorisation(roles = listOf("PRISONER_FROM_NOMIS__UPDATE__RW")))
          .header("Content-Type", "application/json")
          .exchange()
          .expectStatus().isOk
      }

      @Test
      fun `will update DPS with the changes`() {
        dpsCourtSentencingServer.verify(
          1,
          postRequestedFor(urlPathEqualTo("/legacy/sentence"))
            .withRequestBody(matchingJsonPath("appearanceUuid", equalTo(DPS_APPEARANCE_ID))),
        )
      }

      @Test
      fun `will track a telemetry event for success`() {
        verify(telemetryClient).trackEvent(
          eq("court-sentencing-prisoner-sentence-repaired"),
          check {
            assertThat(it["offenderNo"]).isEqualTo(offenderNo)
            assertThat(it["nomisBookingId"]).isEqualTo(bookingId.toString())
            assertThat(it["nomisSentenceSequence"]).isEqualTo(sentenceSeq.toString())
            assertThat(it["nomisSentenceLevel"]).isEqualTo(sentenceLevel)
            assertThat(it["nomisSentenceCategory"]).isEqualTo(sentenceCategory)
          },
          isNull(),
        )
        verify(telemetryClient).trackEvent(
          eq("sentence-synchronisation-created-success"),
          check {
            assertThat(it["offenderNo"]).isEqualTo(offenderNo)
            assertThat(it["nomisBookingId"]).isEqualTo(bookingId.toString())
            assertThat(it["nomisSentenceSequence"]).isEqualTo(sentenceSeq.toString())
            assertThat(it["dpsSentenceId"]).isEqualTo(DPS_SENTENCE_ID)
          },
          isNull(),
        )
      }
    }
  }

  @Nested
  @DisplayName("PUT /prisoners/{offenderNo}/booking-id/{bookingId}/court-sentencing/court-cases/{caseId}/sentences/{sentenceSeq}/repair")
  inner class RepairSentenceUpdate {
    val offenderNo = "A1234KT"
    val bookingId = NOMIS_BOOKING_ID
    val caseId = NOMIS_COURT_CASE_ID
    val sentenceSeq = 3

    @Nested
    inner class Security {

      @Test
      internal fun `must have valid token`() {
        webTestClient.put().uri(
          "/prisoners/{offenderNo}/booking-id/{bookingId}/court-sentencing/court-cases/{caseId}/sentences/{sentenceSeq}/repair",
          offenderNo,
          bookingId,
          caseId,
          sentenceSeq,
        )
          .header("Content-Type", "application/json")
          .exchange()
          .expectStatus().isUnauthorized
      }

      @Test
      internal fun `must have correct role`() {
        webTestClient.put().uri(
          "/prisoners/{offenderNo}/booking-id/{bookingId}/court-sentencing/court-cases/{caseId}/sentences/{sentenceSeq}/repair",
          offenderNo,
          bookingId,
          caseId,
          sentenceSeq,
        )
          .headers(setAuthorisation(roles = listOf("ROLE_MIGRATE_BANANAS")))
          .header("Content-Type", "application/json")
          .exchange()
          .expectStatus().isForbidden
      }
    }

    @Nested
    inner class HappyPath {

      @BeforeEach
      internal fun setup() {
        courtSentencingMappingApiMockServer.stubGetCourtAppearanceByNomisId(
          nomisCourtAppearanceId = NOMIS_COURT_APPEARANCE_ID,
          dpsCourtAppearanceId = DPS_APPEARANCE_ID,
        )

        courtSentencingNomisApiMockServer.stubGetSentence(
          sentenceSequence = sentenceSeq,
          caseId = caseId,
          bookingId = bookingId,
          offenderNo = offenderNo,
          courtOrder = CourtOrderResponse(
            eventId = NOMIS_COURT_APPEARANCE_ID,
            id = 2,
            courtDate = LocalDate.of(2020, 4, 4),
            issuingCourt = "MDI",
            orderType = "IMP",
            orderStatus = "Active",
            sentencePurposes = emptyList(),
          ),
        )

        courtSentencingMappingApiMockServer.stubGetSentenceByNomisId(
          nomisSentenceSequence = sentenceSeq,
          nomisBookingId = bookingId,
          dpsSentenceId = DPS_SENTENCE_ID,
        )

        courtSentencingMappingApiMockServer.stubGetCourtChargeByNomisId(
          nomisCourtChargeId = 101,
          dpsCourtChargeId = DPS_CHARGE_ID,
        )
        courtSentencingMappingApiMockServer.stubGetCourtChargeByNomisId(
          nomisCourtChargeId = 102,
          dpsCourtChargeId = DPS_CHARGE_2_ID,
        )

        dpsCourtSentencingServer.stubPutSentenceForUpdate(
          sentenceId = DPS_SENTENCE_ID,
        )

        webTestClient.put().uri(
          "/prisoners/{offenderNo}/booking-id/{bookingId}/court-sentencing/court-cases/{caseId}/sentences/{sentenceSeq}/repair",
          offenderNo,
          bookingId,
          caseId,
          sentenceSeq,
        )
          .headers(setAuthorisation(roles = listOf("PRISONER_FROM_NOMIS__UPDATE__RW")))
          .header("Content-Type", "application/json")
          .exchange()
          .expectStatus().isOk
      }

      @Test
      fun `will update DPS with the changes`() {
        await untilAsserted {
          dpsCourtSentencingServer.verify(
            1,
            putRequestedFor(urlPathEqualTo("/legacy/sentence/$DPS_SENTENCE_ID"))
              .withRequestBody(matchingJsonPath("chargeUuids[0]", equalTo(DPS_CHARGE_ID)))
              .withRequestBody(matchingJsonPath("chargeUuids[1]", equalTo(DPS_CHARGE_2_ID)))
              .withRequestBody(matchingJsonPath("legacyData.postedDate", isNotNull()))
              .withRequestBody(matchingJsonPath("legacyData.sentenceCalcType", equalTo("ADIMP_ORA")))
              .withRequestBody(matchingJsonPath("legacyData.sentenceTypeDesc", equalTo("ADIMP_ORA description")))
              .withRequestBody(matchingJsonPath("legacyData.sentenceCategory", equalTo("2003")))
              .withRequestBody(matchingJsonPath("legacyData.bookingId", equalTo(NOMIS_BOOKING_ID.toString()))),
          )
        }
      }

      @Test
      fun `will track a telemetry event for success`() {
        verify(telemetryClient).trackEvent(
          eq("court-sentencing-prisoner-sentence-update-repaired"),
          check {
            assertThat(it["offenderNo"]).isEqualTo(offenderNo)
            assertThat(it["nomisBookingId"]).isEqualTo(bookingId.toString())
            assertThat(it["nomisSentenceSequence"]).isEqualTo(sentenceSeq.toString())
            assertThat(it["nomisCaseId"]).isEqualTo(caseId.toString())
          },
          isNull(),
        )
        verify(telemetryClient).trackEvent(
          eq("sentence-synchronisation-updated-success"),
          check {
            assertThat(it["offenderNo"]).isEqualTo(offenderNo)
            assertThat(it["nomisBookingId"]).isEqualTo(bookingId.toString())
            assertThat(it["nomisSentenceSequence"]).isEqualTo(sentenceSeq.toString())
            assertThat(it["nomisCaseId"]).isEqualTo(caseId.toString())
          },
          isNull(),
        )
      }
    }
  }

  @Nested
  @DisplayName("PUT /prisoners/{offenderNo}/booking-id/{bookingId}/court-sentencing/court-cases/{caseId}/appearances/{eventId}/repair")
  inner class RepairAppearanceUpdate {
    val offenderNo = "A1234KT"
    val bookingId = NOMIS_BOOKING_ID
    val caseId = NOMIS_COURT_CASE_ID
    val eventId = NOMIS_COURT_APPEARANCE_ID

    @Nested
    inner class Security {

      @Test
      internal fun `must have valid token`() {
        webTestClient.put().uri(
          "/prisoners/{offenderNo}/booking-id/{bookingId}/court-sentencing/court-cases/{caseId}/appearances/{eventId}/repair",
          offenderNo,
          bookingId,
          caseId,
          eventId,
        )
          .header("Content-Type", "application/json")
          .exchange()
          .expectStatus().isUnauthorized
      }

      @Test
      internal fun `must have correct role`() {
        webTestClient.put().uri(
          "/prisoners/{offenderNo}/booking-id/{bookingId}/court-sentencing/court-cases/{caseId}/appearances/{eventId}/repair",
          offenderNo,
          bookingId,
          caseId,
          eventId,
        )
          .headers(setAuthorisation(roles = listOf("ROLE_MIGRATE_BANANAS")))
          .header("Content-Type", "application/json")
          .exchange()
          .expectStatus().isForbidden
      }
    }

    @Nested
    inner class HappyPath {

      @BeforeEach
      internal fun setup() {
        courtSentencingMappingApiMockServer.stubGetCourtAppearanceByNomisId(
          nomisCourtAppearanceId = NOMIS_COURT_APPEARANCE_ID,
          dpsCourtAppearanceId = DPS_APPEARANCE_ID,
        )

        courtSentencingNomisApiMockServer.stubGetCourtAppearance(
          courtAppearanceId = eventId,
          courtCaseId = caseId,
          offenderNo = offenderNo,
        )

        courtSentencingMappingApiMockServer.stubGetByNomisId(
          nomisCourtCaseId = NOMIS_COURT_CASE_ID,
          dpsCourtCaseId = DPS_CASE_ID,
        )

        dpsCourtSentencingServer.stubPutCourtAppearanceForUpdate(
          courtAppearanceId = UUID.fromString(DPS_APPEARANCE_ID),
        )

        webTestClient.put().uri(
          "/prisoners/{offenderNo}/booking-id/{bookingId}/court-sentencing/court-cases/{caseId}/appearances/{eventId}/repair",
          offenderNo,
          bookingId,
          caseId,
          eventId,
        )
          .headers(setAuthorisation(roles = listOf("PRISONER_FROM_NOMIS__UPDATE__RW")))
          .header("Content-Type", "application/json")
          .exchange()
          .expectStatus().isOk
      }

      @Test
      fun `will update DPS with the changes`() {
        await untilAsserted {
          dpsCourtSentencingServer.verify(
            1,
            putRequestedFor(urlPathEqualTo("/legacy/court-appearance/$DPS_APPEARANCE_ID"))
              .withRequestBody(matchingJsonPath("courtCaseUuid", equalTo(DPS_CASE_ID)))
              .withRequestBody(matchingJsonPath("legacyData.nomisOutcomeCode", equalTo("4506"))),
          )
        }
      }

      @Test
      fun `will track a telemetry event for success`() {
        verify(telemetryClient).trackEvent(
          eq("court-sentencing-appearance-update-repaired"),
          check {
            assertThat(it["offenderNo"]).isEqualTo(offenderNo)
            assertThat(it["nomisBookingId"]).isEqualTo(bookingId.toString())
            assertThat(it["nomisCourtAppearanceId"]).isEqualTo(NOMIS_COURT_APPEARANCE_ID.toString())
            assertThat(it["nomisCaseId"]).isEqualTo(caseId.toString())
          },
          isNull(),
        )
        verify(telemetryClient).trackEvent(
          eq("court-appearance-synchronisation-updated-success"),
          check {
            assertThat(it["offenderNo"]).isEqualTo(offenderNo)
            assertThat(it["nomisBookingId"]).isEqualTo(bookingId.toString())
            assertThat(it["nomisCourtAppearanceId"]).isEqualTo(NOMIS_COURT_APPEARANCE_ID.toString())
            assertThat(it["nomisCaseId"]).isEqualTo(caseId.toString())
            assertThat(it["nomisOutcomeCode"]).isEqualTo("4506")
          },
          isNull(),
        )
      }
    }
  }

  @Nested
  @DisplayName("POST /prisoners/{offenderNo}/booking-id/{bookingId}/court-sentencing/court-cases/{caseId}/appearances/{eventId}/repair")
  inner class RepairAppearanceCreate {
    val offenderNo = "A1234KT"
    val bookingId = NOMIS_BOOKING_ID
    val caseId = NOMIS_COURT_CASE_ID
    val dpsCaseId = DPS_CASE_ID
    val eventId = NOMIS_COURT_APPEARANCE_ID
    val dpsAppearanceId = DPS_APPEARANCE_ID

    @Nested
    inner class Security {

      @Test
      internal fun `must have valid token`() {
        webTestClient.post().uri(
          "/prisoners/{offenderNo}/booking-id/{bookingId}/court-sentencing/court-cases/{caseId}/appearances/{eventId}/repair",
          offenderNo,
          bookingId,
          caseId,
          eventId,
        )
          .header("Content-Type", "application/json")
          .exchange()
          .expectStatus().isUnauthorized
      }

      @Test
      internal fun `must have correct role`() {
        webTestClient.post().uri(
          "/prisoners/{offenderNo}/booking-id/{bookingId}/court-sentencing/court-cases/{caseId}/appearances/{eventId}/repair",
          offenderNo,
          bookingId,
          caseId,
          eventId,
        )
          .headers(setAuthorisation(roles = listOf("ROLE_MIGRATE_BANANAS")))
          .header("Content-Type", "application/json")
          .exchange()
          .expectStatus().isForbidden
      }
    }

    @Nested
    inner class HappyPath {

      @BeforeEach
      internal fun setup() {
        courtSentencingMappingApiMockServer.stubGetCourtAppearanceByNomisId(status = NOT_FOUND)

        courtSentencingNomisApiMockServer.stubGetCourtAppearance(
          courtAppearanceId = eventId,
          courtCaseId = caseId,
          offenderNo = offenderNo,
        )

        courtSentencingMappingApiMockServer.stubGetByNomisId(
          nomisCourtCaseId = NOMIS_COURT_CASE_ID,
          dpsCourtCaseId = DPS_CASE_ID,
        )

        dpsCourtSentencingServer.stubPostCourtAppearanceForCreate(
          courtAppearanceId = UUID.fromString(
            dpsAppearanceId,
          ),
          courtCaseId = dpsCaseId,
        )
        courtSentencingMappingApiMockServer.stubPostCourtAppearanceMapping()

        webTestClient.post().uri(
          "/prisoners/{offenderNo}/booking-id/{bookingId}/court-sentencing/court-cases/{caseId}/appearances/{eventId}/repair",
          offenderNo,
          bookingId,
          caseId,
          eventId,
        )
          .headers(setAuthorisation(roles = listOf("PRISONER_FROM_NOMIS__UPDATE__RW")))
          .header("Content-Type", "application/json")
          .exchange()
          .expectStatus().isOk
      }

      @Test
      fun `will create appearance in DPS`() {
        dpsCourtSentencingServer.verify(postRequestedFor(urlPathEqualTo("/legacy/court-appearance")))
      }

      @Test
      fun `will track a telemetry event for success`() {
        verify(telemetryClient).trackEvent(
          eq("court-sentencing-appearance-created-repaired"),
          check {
            assertThat(it["offenderNo"]).isEqualTo(offenderNo)
            assertThat(it["nomisBookingId"]).isEqualTo(bookingId.toString())
            assertThat(it["nomisCourtAppearanceId"]).isEqualTo(NOMIS_COURT_APPEARANCE_ID.toString())
            assertThat(it["nomisCaseId"]).isEqualTo(caseId.toString())
          },
          isNull(),
        )
        verify(telemetryClient).trackEvent(
          eq("court-appearance-synchronisation-created-success"),
          check {
            assertThat(it["offenderNo"]).isEqualTo(offenderNo)
            assertThat(it["nomisBookingId"]).isEqualTo(bookingId.toString())
            assertThat(it["nomisCourtAppearanceId"]).isEqualTo(NOMIS_COURT_APPEARANCE_ID.toString())
            assertThat(it["nomisCourtCaseId"]).isEqualTo(caseId.toString())
          },
          isNull(),
        )
      }
    }
  }

  @Nested
  @DisplayName("DELETE /prisoners/{offenderNo}/court-sentencing/court-cases/{caseId}/court-appearances/prune-dps")
  inner class PruneDPSCourtAppearances {
    val offenderNo = "A1234KT"
    val nomisCaseId = NOMIS_COURT_CASE_ID
    val dpsCaseId = UUID.randomUUID().toString()

    @Nested
    inner class Security {

      @Test
      internal fun `must have valid token`() {
        webTestClient.delete().uri(
          "/prisoners/{offenderNo}/court-sentencing/court-cases/{caseId}/court-appearances/prune-dps",
          offenderNo,
          nomisCaseId,
        )
          .header("Content-Type", "application/json")
          .exchange()
          .expectStatus().isUnauthorized
      }

      @Test
      internal fun `must have correct role`() {
        webTestClient.delete().uri(
          "/prisoners/{offenderNo}/court-sentencing/court-cases/{caseId}/court-appearances/prune-dps",
          offenderNo,
          nomisCaseId,
        )
          .headers(setAuthorisation(roles = listOf("ROLE_MIGRATE_BANANAS")))
          .header("Content-Type", "application/json")
          .exchange()
          .expectStatus().isForbidden
      }
    }

    @Nested
    inner class HappyPath {
      val dpsCourtAppearanceId1: UUID = UUID.randomUUID()
      val dpsCourtAppearanceId2: UUID = UUID.randomUUID()
      val dpsCourtAppearanceId3: UUID = UUID.randomUUID()

      @BeforeEach
      internal fun setup() {
        courtSentencingMappingApiMockServer.stubGetByNomisId(
          nomisCourtCaseId = nomisCaseId,
          dpsCourtCaseId = dpsCaseId,
        )
        courtSentencingNomisApiMockServer.stubGetCourtCase(
          offenderNo = offenderNo,
          courtCaseId = nomisCaseId,
          response = courtCaseResponse().copy(
            courtEvents = listOf(
              courtEventResponse(eventId = 1),
              courtEventResponse(eventId = 2),
            ),
          ),
        )
        dpsCourtSentencingServer.stubGetCourtCase(
          courtCaseId = dpsCaseId,
          response = reconciliationCourtCase().copy(
            appearances = listOf(
              reconciliationCourtAppearance(dpsCourtAppearanceId1),
              reconciliationCourtAppearance(dpsCourtAppearanceId2),
              reconciliationCourtAppearance(dpsCourtAppearanceId3),
            ),
          ),
        )
        courtSentencingMappingApiMockServer.stubGetCourtAppearanceByNomisId(
          1,
          dpsCourtAppearanceId = dpsCourtAppearanceId1.toString(),
        )
        courtSentencingMappingApiMockServer.stubGetCourtAppearanceByNomisId(
          2,
          dpsCourtAppearanceId = dpsCourtAppearanceId2.toString(),
        )

        dpsCourtSentencingServer.stubDeleteCourtAppearance(dpsCourtAppearanceId3.toString())

        webTestClient.delete().uri(
          "/prisoners/{offenderNo}/court-sentencing/court-cases/{caseId}/court-appearances/prune-dps",
          offenderNo,
          nomisCaseId,
        )
          .headers(setAuthorisation(roles = listOf("PRISONER_FROM_NOMIS__UPDATE__RW")))
          .header("Content-Type", "application/json")
          .exchange()
          .expectStatus().isOk
      }

      @Test
      fun `will delete additional appearances from DPS`() {
        dpsCourtSentencingServer.verify(deleteRequestedFor(urlPathEqualTo("/legacy/court-appearance/$dpsCourtAppearanceId3")))
      }

      @Test
      fun `will track a telemetry event for success`() {
        verify(telemetryClient).trackEvent(
          eq("court-sentencing-prisoner-court-appearances-pruned"),
          check {
            assertThat(it["offenderNo"]).isEqualTo(offenderNo)
            assertThat(it["nomisCaseId"]).isEqualTo(nomisCaseId.toString())
            assertThat(it["numberOfNomisCourtAppearances"]).isEqualTo("2")
            assertThat(it["numberOfDpsCourtAppearances"]).isEqualTo("3")
            assertThat(it["numberOfAdditionalAppearances"]).isEqualTo("1")
            assertThat(it["dpsCourtAppearanceIdsDeleted"]).isEqualTo(dpsCourtAppearanceId3.toString())
          },
          isNull(),
        )
      }
    }
  }

  @Nested
  @DisplayName("PUT /prisoners/{offenderNo}/court-sentencing/court-cases/{caseId}/court-info-numbers")
  inner class RepairCourtCaseInfoNumbersByCaseId {
    val offenderNo = "A1234KT"
    val nomisCaseId = NOMIS_COURT_CASE_ID
    val dpsCaseId = UUID.randomUUID().toString()

    @Nested
    inner class Security {

      @Test
      internal fun `must have valid token`() {
        webTestClient.put().uri(
          "/prisoners/{offenderNo}/court-sentencing/court-cases/{caseId}/court-info-numbers",
          offenderNo,
          nomisCaseId,
        )
          .header("Content-Type", "application/json")
          .exchange()
          .expectStatus().isUnauthorized
      }

      @Test
      internal fun `must have correct role`() {
        webTestClient.put().uri(
          "/prisoners/{offenderNo}/court-sentencing/court-cases/{caseId}/court-info-numbers",
          offenderNo,
          nomisCaseId,
        )
          .headers(setAuthorisation(roles = listOf("ROLE_MIGRATE_BANANAS")))
          .header("Content-Type", "application/json")
          .exchange()
          .expectStatus().isForbidden
      }
    }

    @Nested
    inner class HappyPath {
      @BeforeEach
      internal fun setup() {
        courtSentencingNomisApiMockServer.stubGetCourtCaseNoOffenderVersion(
          caseId = NOMIS_COURT_CASE_ID,
          bookingId = NOMIS_BOOKING_ID,
          offenderNo = offenderNo,
          caseIndentifiers = listOf(
            CaseIdentifierResponse(
              reference = "GH123",
              createDateTime = LocalDateTime.now(),
              type = "CASE/INFO#",
            ),
            CaseIdentifierResponse(
              reference = "ref2",
              createDateTime = LocalDateTime.now().plusHours(1),
              type = "CASE/INFO#",
            ),
            CaseIdentifierResponse(
              reference = "ref2",
              createDateTime = LocalDateTime.now().plusHours(1),
              type = "NOT_OF_INTEREST_TO_DPS",
            ),
          ),
        )

        courtSentencingMappingApiMockServer.stubGetByNomisId(
          nomisCourtCaseId = NOMIS_COURT_CASE_ID,
          dpsCourtCaseId = dpsCaseId,
        )

        dpsCourtSentencingServer.stubPutCaseIdentifierRefresh(courtCaseId = dpsCaseId)
        webTestClient.put().uri(
          "/prisoners/{offenderNo}/court-sentencing/court-cases/{caseId}/court-info-numbers",
          offenderNo,
          nomisCaseId,
        )
          .headers(setAuthorisation(roles = listOf("PRISONER_FROM_NOMIS__UPDATE__RW")))
          .header("Content-Type", "application/json")
          .exchange()
          .expectStatus().isOk
      }

      @Test
      fun `will update DPS with the changes`() {
        dpsCourtSentencingServer.verify(
          1,
          putRequestedFor(urlPathEqualTo("/legacy/court-case/$dpsCaseId/case-references/refresh"))
            .withRequestBody(matchingJsonPath("caseReferences.size()", equalTo("2")))
            .withRequestBody(matchingJsonPath("caseReferences[0].offenderCaseReference", equalTo("GH123")))
            .withRequestBody(matchingJsonPath("caseReferences[1].offenderCaseReference", equalTo("ref2"))),
        )
      }

      @Test
      fun `will track a telemetry event for success`() {
        verify(telemetryClient).trackEvent(
          eq("court-sentencing-prisoner-court-case-info-numbers-updated"),
          check {
            assertThat(it["offenderNo"]).isEqualTo(offenderNo)
            assertThat(it["nomisCaseId"]).isEqualTo(nomisCaseId.toString())
          },
          isNull(),
        )
      }
    }
  }

  @Nested
  @DisplayName("POST /prisoners/{offenderNo}/booking-id/{bookingId}/court-sentencing/appearances/{eventId}/charges/{chargeId}/repair")
  inner class RepairCourtEventChargeInsert {
    val offenderNo = "A1234KT"
    val bookingId = NOMIS_BOOKING_ID
    val eventId = NOMIS_COURT_APPEARANCE_ID
    val chargeId = NOMIS_COURT_CHARGE_ID

    @Nested
    inner class Security {

      @Test
      internal fun `must have valid token`() {
        webTestClient.post().uri(
          "/prisoners/{offenderNo}/booking-id/{bookingId}/court-sentencing/appearances/{eventId}/charges/{chargeId}/repair",
          offenderNo,
          bookingId,
          eventId,
          chargeId,
        )
          .header("Content-Type", "application/json")
          .exchange()
          .expectStatus().isUnauthorized
      }

      @Test
      internal fun `must have correct role`() {
        webTestClient.post().uri(
          "/prisoners/{offenderNo}/booking-id/{bookingId}/court-sentencing/appearances/{eventId}/charges/{chargeId}/repair",
          offenderNo,
          bookingId,
          eventId,
          chargeId,
        )
          .headers(setAuthorisation(roles = listOf("ROLE_MIGRATE_BANANAS")))
          .header("Content-Type", "application/json")
          .exchange()
          .expectStatus().isForbidden
      }
    }

    @Nested
    inner class HappyPath {

      @BeforeEach
      internal fun setup() {
        courtSentencingMappingApiMockServer.stubGetCourtAppearanceByNomisId(
          nomisCourtAppearanceId = NOMIS_COURT_APPEARANCE_ID,
          dpsCourtAppearanceId = DPS_APPEARANCE_ID,
        )
        courtSentencingMappingApiMockServer.stubGetCourtChargeByNomisId(
          nomisCourtChargeId = NOMIS_COURT_CHARGE_ID,
          dpsCourtChargeId = DPS_CHARGE_ID,
        )

        courtSentencingNomisApiMockServer.stubGetCourtEventCharge(
          offenderChargeId = NOMIS_COURT_CHARGE_ID,
          courtAppearanceId = NOMIS_COURT_APPEARANCE_ID,
          offenderNo = offenderNo,
        )

        dpsCourtSentencingServer.stubPutCourtChargeForAddExistingChargeToAppearance(
          courtChargeId = DPS_CHARGE_ID,
          courtAppearanceId = DPS_APPEARANCE_ID,
        )

        webTestClient.post().uri(
          "/prisoners/{offenderNo}/booking-id/{bookingId}/court-sentencing/appearances/{eventId}/charges/{chargeId}/repair",
          offenderNo,
          bookingId,
          eventId,
          chargeId,
        )
          .headers(setAuthorisation(roles = listOf("PRISONER_FROM_NOMIS__UPDATE__RW")))
          .header("Content-Type", "application/json")
          .exchange()
          .expectStatus().isOk
      }

      @Test
      fun `will update DPS with the changes`() {
        dpsCourtSentencingServer.verify(
          1,
          putRequestedFor(urlPathEqualTo("/legacy/court-appearance/$DPS_APPEARANCE_ID/charge/$DPS_CHARGE_ID")),
        )
      }

      @Test
      fun `will track a telemetry event for success`() {
        verify(telemetryClient).trackEvent(
          eq("court-charge-synchronisation-created-repaired"),
          check {
            assertThat(it["offenderNo"]).isEqualTo(offenderNo)
            assertThat(it["nomisBookingId"]).isEqualTo(NOMIS_BOOKING_ID.toString())
            assertThat(it["nomisOffenderChargeId"]).isEqualTo(NOMIS_COURT_CHARGE_ID.toString())
            assertThat(it["nomisCourtAppearanceId"]).isEqualTo(NOMIS_COURT_APPEARANCE_ID.toString())
          },
          isNull(),
        )
        verify(telemetryClient).trackEvent(
          eq("court-charge-synchronisation-created-success"),
          check {
            assertThat(it["offenderNo"]).isEqualTo(offenderNo)
            assertThat(it["nomisBookingId"]).isEqualTo(NOMIS_BOOKING_ID.toString())
            assertThat(it["nomisOffenderChargeId"]).isEqualTo(NOMIS_COURT_CHARGE_ID.toString())
            assertThat(it["nomisCourtAppearanceId"]).isEqualTo(NOMIS_COURT_APPEARANCE_ID.toString())
            assertThat(it["dpsChargeId"]).isEqualTo(DPS_CHARGE_ID)
            assertThat(it["dpsCourtAppearanceId"]).isEqualTo(DPS_APPEARANCE_ID)
            assertThat(it["existingDpsCharge"]).isEqualTo("true")
          },
          isNull(),
        )
      }
    }
  }

  @Nested
  @DisplayName("PUT /prisoners/{offenderNo}/booking-id/{bookingId}/court-sentencing/appearances/{eventId}/charges/{chargeId}/repair")
  inner class RepairCourtEventChargeUpdate {
    val offenderNo = "A1234KT"
    val bookingId = NOMIS_BOOKING_ID
    val eventId = NOMIS_COURT_APPEARANCE_ID
    val chargeId = NOMIS_COURT_CHARGE_ID

    @Nested
    inner class Security {

      @Test
      internal fun `must have valid token`() {
        webTestClient.put().uri(
          "/prisoners/{offenderNo}/booking-id/{bookingId}/court-sentencing/appearances/{eventId}/charges/{chargeId}/repair",
          offenderNo,
          bookingId,
          eventId,
          chargeId,
        )
          .header("Content-Type", "application/json")
          .exchange()
          .expectStatus().isUnauthorized
      }

      @Test
      internal fun `must have correct role`() {
        webTestClient.put().uri(
          "/prisoners/{offenderNo}/booking-id/{bookingId}/court-sentencing/appearances/{eventId}/charges/{chargeId}/repair",
          offenderNo,
          bookingId,
          eventId,
          chargeId,
        )
          .headers(setAuthorisation(roles = listOf("ROLE_MIGRATE_BANANAS")))
          .header("Content-Type", "application/json")
          .exchange()
          .expectStatus().isForbidden
      }
    }

    @Nested
    inner class HappyPath {

      @BeforeEach
      internal fun setup() {
        courtSentencingMappingApiMockServer.stubGetCourtAppearanceByNomisId(
          nomisCourtAppearanceId = NOMIS_COURT_APPEARANCE_ID,
          dpsCourtAppearanceId = DPS_APPEARANCE_ID,
        )
        courtSentencingMappingApiMockServer.stubGetCourtChargeByNomisId(
          nomisCourtChargeId = NOMIS_COURT_CHARGE_ID,
          dpsCourtChargeId = DPS_CHARGE_ID,
        )

        courtSentencingNomisApiMockServer.stubGetCourtEventCharge(
          offenderChargeId = NOMIS_COURT_CHARGE_ID,
          courtAppearanceId = NOMIS_COURT_APPEARANCE_ID,
          offenderNo = offenderNo,
        )

        dpsCourtSentencingServer.stubPutAppearanceChargeForUpdate(
          chargeId = DPS_CHARGE_ID,
          appearanceId = DPS_APPEARANCE_ID,
        )

        webTestClient.put().uri(
          "/prisoners/{offenderNo}/booking-id/{bookingId}/court-sentencing/appearances/{eventId}/charges/{chargeId}/repair",
          offenderNo,
          bookingId,
          eventId,
          chargeId,
        )
          .headers(setAuthorisation(roles = listOf("PRISONER_FROM_NOMIS__UPDATE__RW")))
          .header("Content-Type", "application/json")
          .exchange()
          .expectStatus().isOk
      }

      @Test
      fun `will update DPS with the changes`() {
        dpsCourtSentencingServer.verify(
          1,
          putRequestedFor(urlPathEqualTo("/legacy/charge/$DPS_CHARGE_ID/appearance/$DPS_APPEARANCE_ID")),
        )
      }

      @Test
      fun `will track a telemetry event for success`() {
        verify(telemetryClient).trackEvent(
          eq("court-charge-synchronisation-updated-repaired"),
          check {
            assertThat(it["offenderNo"]).isEqualTo(offenderNo)
            assertThat(it["nomisBookingId"]).isEqualTo(NOMIS_BOOKING_ID.toString())
            assertThat(it["nomisOffenderChargeId"]).isEqualTo(NOMIS_COURT_CHARGE_ID.toString())
            assertThat(it["nomisCourtAppearanceId"]).isEqualTo(NOMIS_COURT_APPEARANCE_ID.toString())
          },
          isNull(),
        )
        verify(telemetryClient).trackEvent(
          eq("court-charge-synchronisation-updated-success"),
          check {
            assertThat(it["offenderNo"]).isEqualTo(offenderNo)
            assertThat(it["nomisBookingId"]).isEqualTo(NOMIS_BOOKING_ID.toString())
            assertThat(it["nomisOffenderChargeId"]).isEqualTo(NOMIS_COURT_CHARGE_ID.toString())
            assertThat(it["nomisCourtAppearanceId"]).isEqualTo(NOMIS_COURT_APPEARANCE_ID.toString())
            assertThat(it["dpsChargeId"]).isEqualTo(DPS_CHARGE_ID)
            assertThat(it["dpsCourtAppearanceId"]).isEqualTo(DPS_APPEARANCE_ID)
            assertThat(it["propertyValue"]).isEqualTo("123.45")
          },
          isNull(),
        )
      }
    }
  }

  @Nested
  @DisplayName("POST /prisoners/court-sentencing/court-event-charges/property-value/repair")
  inner class RepairCourtEventChargesWithPropertyValue {
    val offenderNo = "A1234KT"
    val otherOffenderNo = "B4321KT"
    val uri = "/prisoners/court-sentencing/court-event-charges/property-value/repair"

    private fun casesWithCharges(offenderNo: String, vararg chargeIdsAndValues: Pair<Long, BigDecimal?>) = listOf(
      courtCaseResponse(
        bookingId = NOMIS_BOOKING_ID,
        offenderNo = offenderNo,
        courtEvents = listOf(
          courtEventResponse(NOMIS_COURT_APPEARANCE_ID).copy(
            courtEventCharges = chargeIdsAndValues.map { (chargeId, value) ->
              courtEventChargeResponse(NOMIS_COURT_APPEARANCE_ID, chargeId).copy(propertyValue = value)
            },
          ),
        ),
      ),
    )

    private fun callRepair(offenderNos: List<String>) = webTestClient.post().uri(uri)
      .headers(setAuthorisation(roles = listOf("PRISONER_FROM_NOMIS__UPDATE__RW")))
      .header("Content-Type", "application/json")
      .bodyValue(offenderNos)
      .exchange()

    @Nested
    inner class Security {
      @Test
      internal fun `must have valid token`() {
        webTestClient.post().uri(uri)
          .header("Content-Type", "application/json")
          .bodyValue(listOf(offenderNo))
          .exchange()
          .expectStatus().isUnauthorized
      }

      @Test
      internal fun `must have correct role`() {
        webTestClient.post().uri(uri)
          .headers(setAuthorisation(roles = listOf("ROLE_MIGRATE_BANANAS")))
          .header("Content-Type", "application/json")
          .bodyValue(listOf(offenderNo))
          .exchange()
          .expectStatus().isForbidden
      }
    }

    @Nested
    inner class HappyPath {
      @BeforeEach
      internal fun setup() {
        courtSentencingNomisApiMockServer.stubGetCourtCasesByOffenderForMigration(
          offenderNo,
          casesWithCharges(
            offenderNo,
            NOMIS_COURT_CHARGE_ID to BigDecimal("123.45"),
            NOMIS_COURT_CHARGE_2_ID to null,
          ),
        )
        courtSentencingNomisApiMockServer.stubGetCourtCasesByOffenderForMigration(otherOffenderNo, emptyList())
        courtSentencingMappingApiMockServer.stubGetCourtAppearanceByNomisId(
          nomisCourtAppearanceId = NOMIS_COURT_APPEARANCE_ID,
          dpsCourtAppearanceId = DPS_APPEARANCE_ID,
        )
        courtSentencingMappingApiMockServer.stubGetCourtChargeByNomisId(
          nomisCourtChargeId = NOMIS_COURT_CHARGE_ID,
          dpsCourtChargeId = DPS_CHARGE_ID,
        )
        courtSentencingNomisApiMockServer.stubGetCourtEventCharge(
          offenderChargeId = NOMIS_COURT_CHARGE_ID,
          courtAppearanceId = NOMIS_COURT_APPEARANCE_ID,
          offenderNo = offenderNo,
        )
        dpsCourtSentencingServer.stubPutAppearanceChargeForUpdate(
          chargeId = DPS_CHARGE_ID,
          appearanceId = DPS_APPEARANCE_ID,
        )

        callRepair(listOf(offenderNo, otherOffenderNo))
          .expectStatus().isOk
      }

      @Test
      fun `will update DPS only for the charge with a property value`() {
        dpsCourtSentencingServer.verify(
          1,
          putRequestedFor(urlPathEqualTo("/legacy/charge/$DPS_CHARGE_ID/appearance/$DPS_APPEARANCE_ID")),
        )
        dpsCourtSentencingServer.verify(1, putRequestedFor(anyUrl()))
      }

      @Test
      fun `will track the charges with a property value for each offender`() {
        verify(telemetryClient).trackEvent(
          eq("court-charge-property-value-repair"),
          check {
            assertThat(it["offenderNo"]).isEqualTo(offenderNo)
            assertThat(it["chargeWithPropertyValueCount"]).isEqualTo("1")
            assertThat(it["charges"]).isEqualTo("$NOMIS_BOOKING_ID:$NOMIS_COURT_APPEARANCE_ID:$NOMIS_COURT_CHARGE_ID:123.45")
          },
          isNull(),
        )
        verify(telemetryClient).trackEvent(
          eq("court-charge-property-value-repair"),
          check {
            assertThat(it["offenderNo"]).isEqualTo(otherOffenderNo)
            assertThat(it["chargeWithPropertyValueCount"]).isEqualTo("0")
            assertThat(it["charges"]).isEqualTo("")
          },
          isNull(),
        )
      }

      @Test
      fun `will track telemetry for the resynchronised charge`() {
        verify(telemetryClient).trackEvent(
          eq("court-charge-synchronisation-updated-repaired"),
          check {
            assertThat(it["offenderNo"]).isEqualTo(offenderNo)
            assertThat(it["nomisBookingId"]).isEqualTo(NOMIS_BOOKING_ID.toString())
            assertThat(it["nomisOffenderChargeId"]).isEqualTo(NOMIS_COURT_CHARGE_ID.toString())
            assertThat(it["nomisCourtAppearanceId"]).isEqualTo(NOMIS_COURT_APPEARANCE_ID.toString())
          },
          isNull(),
        )
        verify(telemetryClient).trackEvent(
          eq("court-charge-synchronisation-updated-success"),
          check {
            assertThat(it["nomisOffenderChargeId"]).isEqualTo(NOMIS_COURT_CHARGE_ID.toString())
            assertThat(it["dpsChargeId"]).isEqualTo(DPS_CHARGE_ID)
            assertThat(it["propertyValue"]).isEqualTo("123.45")
          },
          isNull(),
        )
      }
    }
  }

  @Nested
  @DisplayName("PUT /prisoners/{offenderNo}/court-sentencing/court-cases/{caseId}/appearances/{eventId}/repair-charges")
  inner class RepairCourtAppearanceCharges {
    val offenderNo = "A1234KT"
    val caseId = NOMIS_COURT_CASE_ID
    val eventId = NOMIS_COURT_APPEARANCE_ID

    @Nested
    inner class Security {

      @Test
      internal fun `must have valid token`() {
        webTestClient.put().uri(
          "/prisoners/{offenderNo}/court-sentencing/court-cases/{caseId}/appearances/{eventId}/repair-charges",
          offenderNo,
          caseId,
          eventId,
        )
          .header("Content-Type", "application/json")
          .exchange()
          .expectStatus().isUnauthorized
      }

      @Test
      internal fun `must have correct role`() {
        webTestClient.put().uri(
          "/prisoners/{offenderNo}/court-sentencing/court-cases/{caseId}/appearances/{eventId}/repair-charges",
          offenderNo,
          caseId,
          eventId,
        )
          .headers(setAuthorisation(roles = listOf("ROLE_MIGRATE_BANANAS")))
          .header("Content-Type", "application/json")
          .exchange()
          .expectStatus().isForbidden
      }
    }

    @Nested
    inner class HappyPath {
      @BeforeEach
      internal fun setup() {
        courtSentencingMappingApiMockServer.stubGetCourtAppearanceByNomisId(
          nomisCourtAppearanceId = eventId,
          dpsCourtAppearanceId = DPS_APPEARANCE_ID,
        )

        courtSentencingNomisApiMockServer.stubGetCourtAppearance(
          offenderNo = offenderNo,
          courtAppearanceId = eventId,
          courtEventCharges = listOf(
            courtEventChargeResponse(
              eventId = eventId,
              offenderChargeId = NOMIS_COURT_CHARGE_ID,
            ),
          ),
        )

        courtSentencingMappingApiMockServer.stubGetCourtChargeByNomisId(
          nomisCourtChargeId = NOMIS_COURT_CHARGE_ID,
          dpsCourtChargeId = DPS_CHARGE_ID,
        )

        // 1 unmapped charge
        dpsCourtSentencingServer.stubGetCourtAppearance(
          courtAppearanceId = DPS_APPEARANCE_ID,
          response = LegacyCourtAppearance(
            lifetimeUuid = UUID.fromString(DPS_APPEARANCE_ID),
            courtCaseUuid = DPS_CASE_ID,
            prisonerId = offenderNo,
            courtCode = "SHFCC",
            appearanceDate = LocalDate.parse("2020-01-01"),
            appearanceTime = "10:00",
            charges = listOf(
              LegacyCharge(
                prisonerId = offenderNo,
                courtCaseUuid = DPS_CASE_ID,
                lifetimeUuid = UUID.fromString(DPS_CHARGE_2_ID),
                offenceCode = "AN100",
              ),
            ),
            nomisAppearanceTypeCode = "1001",
            dateToBeFixed = false,
          ),
        )

        dpsCourtSentencingServer.stubRemoveCourtCharge(
          chargeId = DPS_CHARGE_2_ID,
          courtAppearanceId = DPS_APPEARANCE_ID,
        )
        dpsCourtSentencingServer.stubPutCourtChargeForAddExistingChargeToAppearance(
          courtChargeId = DPS_CHARGE_ID,
          courtAppearanceId = DPS_APPEARANCE_ID,
        )

        webTestClient.put().uri(
          "/prisoners/{offenderNo}/court-sentencing/court-cases/{caseId}/appearances/{eventId}/repair-charges",
          offenderNo,
          caseId,
          eventId,
        )
          .headers(setAuthorisation(roles = listOf("PRISONER_FROM_NOMIS__UPDATE__RW")))
          .header("Content-Type", "application/json")
          .exchange()
          .expectStatus().isOk
      }

      @Test
      fun `will remove unmapped dps charge and associate mapped nomis charge and track telemetry`() {
        dpsCourtSentencingServer.verify(deleteRequestedFor(urlPathEqualTo("/legacy/court-appearance/$DPS_APPEARANCE_ID/charge/$DPS_CHARGE_2_ID")))
        dpsCourtSentencingServer.verify(putRequestedFor(urlPathEqualTo("/legacy/court-appearance/$DPS_APPEARANCE_ID/charge/$DPS_CHARGE_ID")))

        verify(telemetryClient).trackEvent(
          eq("court-sentencing-prisoner-court-appearance-charges-repaired"),
          check {
            assertThat(it["offenderNo"]).isEqualTo(offenderNo)
            assertThat(it["nomisCaseId"]).isEqualTo(caseId.toString())
            assertThat(it["nomisCourtAppearanceId"]).isEqualTo(eventId.toString())
            assertThat(it["dpsChargesRemoved"]).isEqualTo(DPS_CHARGE_2_ID)
            assertThat(it["dpsChargeAssociationsAdded"]).isEqualTo(DPS_CHARGE_ID)
          },
          isNull(),
        )
      }
    }

    @Nested
    inner class UnmappedExtraChargeInNomis {
      @BeforeEach
      internal fun setup() {
        courtSentencingMappingApiMockServer.stubGetCourtAppearanceByNomisId(
          nomisCourtAppearanceId = eventId,
          dpsCourtAppearanceId = DPS_APPEARANCE_ID,
        )

        courtSentencingNomisApiMockServer.stubGetCourtAppearance(
          offenderNo = offenderNo,
          courtAppearanceId = eventId,
          courtEventCharges = listOf(
            courtEventChargeResponse(
              eventId = eventId,
              offenderChargeId = NOMIS_COURT_CHARGE_ID,
            ),
            courtEventChargeResponse(
              eventId = eventId,
              offenderChargeId = NOMIS_COURT_CHARGE_2_ID,
            ),
          ),
        )
        courtSentencingMappingApiMockServer.stubGetCourtChargeByNomisIdNotFoundThreeTimeFollowedBySuccess(
          nomisChargeId = NOMIS_COURT_CHARGE_ID,
          dpsChargeId = DPS_CHARGE_ID,
        )
        courtSentencingMappingApiMockServer.stubGetCourtChargeByNomisId(NOMIS_COURT_CHARGE_2_ID, DPS_CHARGE_2_ID)

        courtSentencingMappingApiMockServer.stubPostCourtChargeMapping()

        courtSentencingNomisApiMockServer.stubGetCourtEventCharge(
          offenderChargeId = NOMIS_COURT_CHARGE_ID,
          courtAppearanceId = NOMIS_COURT_APPEARANCE_ID,
          offenderNo = offenderNo,
        )

        dpsCourtSentencingServer.stubPostCourtChargeForCreate(
          courtChargeId = DPS_CHARGE_ID,
          courtCaseId = DPS_CASE_ID,
          offenderNo = offenderNo,
        )

        // 1 unmapped charge
        dpsCourtSentencingServer.stubGetCourtAppearance(
          courtAppearanceId = DPS_APPEARANCE_ID,
          response = LegacyCourtAppearance(
            lifetimeUuid = UUID.fromString(DPS_APPEARANCE_ID),
            courtCaseUuid = DPS_CASE_ID,
            prisonerId = offenderNo,
            courtCode = "SHFCC",
            appearanceDate = LocalDate.parse("2020-01-01"),
            appearanceTime = "10:00",
            charges = listOf(
              LegacyCharge(
                prisonerId = offenderNo,
                courtCaseUuid = DPS_CASE_ID,
                lifetimeUuid = UUID.fromString(DPS_CHARGE_2_ID),
                offenceCode = "AN100",
              ),
            ),
            nomisAppearanceTypeCode = "1001",
            dateToBeFixed = false,
          ),
        )

        webTestClient.put().uri(
          "/prisoners/{offenderNo}/court-sentencing/court-cases/{caseId}/appearances/{eventId}/repair-charges",
          offenderNo,
          caseId,
          eventId,
        )
          .headers(setAuthorisation(roles = listOf("PRISONER_FROM_NOMIS__UPDATE__RW")))
          .header("Content-Type", "application/json")
          .exchange()
          .expectStatus().isOk
      }

      @Test
      fun `will associate new nomis charge and track telemetry`() {
        dpsCourtSentencingServer.verify(0, deleteRequestedFor(anyUrl()))
        dpsCourtSentencingServer.verify(0, putRequestedFor(anyUrl()))
        dpsCourtSentencingServer.verify(postRequestedFor(urlPathEqualTo("/legacy/charge")))

        verify(telemetryClient).trackEvent(
          eq("court-sentencing-prisoner-court-appearance-charges-repaired"),
          check {
            assertThat(it["offenderNo"]).isEqualTo(offenderNo)
            assertThat(it["nomisCaseId"]).isEqualTo(caseId.toString())
            assertThat(it["nomisCourtAppearanceId"]).isEqualTo(eventId.toString())
            assertThat(it["dpsChargesRemoved"]).isEmpty()
            assertThat(it["dpsChargeAssociationsAdded"]).isEqualTo(DPS_CHARGE_ID)
          },
          isNull(),
        )
      }
    }

    @Nested
    inner class ChargesAreCorrectNoUpdateRequired {
      @BeforeEach
      internal fun setup() {
        courtSentencingMappingApiMockServer.stubGetCourtAppearanceByNomisId(
          nomisCourtAppearanceId = eventId,
          dpsCourtAppearanceId = DPS_APPEARANCE_ID,
        )

        courtSentencingNomisApiMockServer.stubGetCourtAppearance(
          offenderNo = offenderNo,
          courtAppearanceId = eventId,
          courtEventCharges = listOf(
            courtEventChargeResponse(
              eventId = eventId,
              offenderChargeId = NOMIS_COURT_CHARGE_ID,
            ),
          ),
        )

        courtSentencingMappingApiMockServer.stubGetCourtChargeByNomisId(
          nomisCourtChargeId = NOMIS_COURT_CHARGE_ID,
          dpsCourtChargeId = DPS_CHARGE_ID,
        )

        courtSentencingMappingApiMockServer.stubPostCourtChargeMapping()

        // charge exists in dps
        dpsCourtSentencingServer.stubGetCourtAppearance(
          courtAppearanceId = DPS_APPEARANCE_ID,
          response = LegacyCourtAppearance(
            lifetimeUuid = UUID.fromString(DPS_APPEARANCE_ID),
            courtCaseUuid = DPS_CASE_ID,
            prisonerId = offenderNo,
            courtCode = "SHFCC",
            appearanceDate = LocalDate.parse("2020-01-01"),
            appearanceTime = "10:00",
            charges = listOf(
              LegacyCharge(
                prisonerId = offenderNo,
                courtCaseUuid = DPS_CASE_ID,
                lifetimeUuid = UUID.fromString(DPS_CHARGE_ID),
                offenceCode = "AN100",
              ),
            ),
            nomisAppearanceTypeCode = "1001",
            dateToBeFixed = false,
          ),
        )

        dpsCourtSentencingServer.stubPostCourtChargeForCreate(
          courtChargeId = DPS_CHARGE_ID,
          courtCaseId = DPS_CASE_ID,
          offenderNo = offenderNo,
        )

        webTestClient.put().uri(
          "/prisoners/{offenderNo}/court-sentencing/court-cases/{caseId}/appearances/{eventId}/repair-charges",
          offenderNo,
          caseId,
          eventId,
        )
          .headers(setAuthorisation(roles = listOf("PRISONER_FROM_NOMIS__UPDATE__RW")))
          .header("Content-Type", "application/json")
          .exchange()
          .expectStatus().isOk
      }

      @Test
      fun `no updates`() {
        dpsCourtSentencingServer.verify(0, deleteRequestedFor(anyUrl()))
        dpsCourtSentencingServer.verify(0, putRequestedFor(anyUrl()))
        dpsCourtSentencingServer.verify(0, postRequestedFor(anyUrl()))

        verify(telemetryClient).trackEvent(
          eq("court-sentencing-prisoner-court-appearance-charges-repaired"),
          check {
            assertThat(it["offenderNo"]).isEqualTo(offenderNo)
            assertThat(it["nomisCaseId"]).isEqualTo(caseId.toString())
            assertThat(it["nomisCourtAppearanceId"]).isEqualTo(eventId.toString())
            assertThat(it["dpsChargesRemoved"]).isEmpty()
            assertThat(it["dpsChargeAssociationsAdded"]).isEmpty()
          },
          isNull(),
        )
      }
    }
  }
}
private fun dpsMigrationCreateResponse(): MigrationCreateCourtCasesResponse {
  val courtCaseIds: List<MigrationCreateCourtCaseResponse> = listOf(
    MigrationCreateCourtCaseResponse(courtCaseUuid = "99C", caseId = 1L),
  )
  val courtChargesIds: List<MigrationCreateChargeResponse> =
    listOf(
      MigrationCreateChargeResponse(
        chargeUuid = UUID.fromString("a04f7a8d-61aa-222c-9395-f4dc62f36ab0"),
        chargeNOMISId = 222L,
      ),
    )
  val courtAppearancesIds: List<MigrationCreateCourtAppearanceResponse> = listOf(
    MigrationCreateCourtAppearanceResponse(
      appearanceUuid = UUID.fromString("a04f7a8d-61aa-222a-9395-f4dc62f36ab0"),
      eventId = 22L,
    ),
  )
  val sentenceIds: List<MigrationCreateSentenceResponse> = listOf(
    MigrationCreateSentenceResponse(
      sentenceUuid = UUID.fromString("a14f7a8d-61aa-111c-9395-f4dc62f36ab0"),
      sentenceNOMISId = MigrationSentenceId(
        offenderBookingId = 2L,
        sequence = 112,
      ),
    ),
  )
  val sentenceTermIds: List<MigrationCreatePeriodLengthResponse> = listOf(
    MigrationCreatePeriodLengthResponse(
      periodLengthUuid = UUID.fromString("b14f7a8d-61aa-111c-9395-f4dc62f36ab0"),
      sentenceTermNOMISId = NomisPeriodLengthId(
        offenderBookingId = 2L,
        sentenceSequence = 112,
        termSequence = 111,
      ),
    ),
  )
  return MigrationCreateCourtCasesResponse(
    courtCases = courtCaseIds,
    appearances = courtAppearancesIds,
    charges = courtChargesIds,
    sentences = sentenceIds,
    sentenceTerms = sentenceTermIds,
  )
}
