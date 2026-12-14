package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.csra

import com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.jsonResponse
import com.github.tomakehurst.wiremock.client.WireMock.post
import com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.putRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo
import com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching
import org.assertj.core.api.Assertions.assertThat
import org.awaitility.kotlin.await
import org.awaitility.kotlin.untilAsserted
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.eq
import org.mockito.kotlin.check
import org.mockito.kotlin.isNull
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpStatus
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.csra.CsraApiExtension.Companion.csraApi
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helper.mergeDomainEvent
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.integration.history.DuplicateErrorContent
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.integration.history.DuplicateErrorResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.integration.sendMessage
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.CsraMappingDto
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.CsraMappingDto.MappingType.NOMIS_CREATED
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.wiremock.MappingApiExtension.Companion.mappingApi
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.wiremock.withRequestBodyJsonPath
import java.time.OffsetDateTime
import java.util.UUID

class CsraMergeIntTest(
  @Autowired private val csraMappingApiMockServer: CsraMappingApiMockServer,
  @Autowired private val csraNomisApiMockServer: CsraNomisApiMockServer,
) : CsraIntegrationTestBase() {
  override fun getQueues() = listOf(csraEventQueue)
  private val survivorOffenderNo = "A1234BB"
  private val removedOffenderNo = "A1234AA"
  private val bookingId = 10L

  @Nested
  inner class OffenderMerged {
    private val copiedCsra = csraGetDto(bookingId).copy(auditModuleName = "MERGE")
    private val dpsCsraId = UUID.randomUUID().toString()
    private val nomisPath = "/prisoners/$survivorOffenderNo/csras"
    private val syncPath = "/nomis-sync/sync/$survivorOffenderNo"
    private val mappingPath = "/mapping/csras"

    @BeforeEach
    fun setUp() {
      csraMappingApiMockServer.stubUpdateMappingsByNomisId()
    }

    private fun sendMergeMessage() {
      awsSqsCsraEventClient.sendMessage(
        csraEventQueueUrl,
        mergeDomainEvent(
          offenderNo = survivorOffenderNo,
          removedOffenderNo = removedOffenderNo,
          bookingId = bookingId,
          occurredAt = OffsetDateTime.now().toString(),
        ),
      )
    }

    private fun waitForMergeSuccess(assertProperties: (Map<String, String>) -> Unit = {}) {
      await untilAsserted {
        verify(telemetryClient).trackEvent(
          eq("csra-synchronisation-prisoner-merged-success"),
          check {
            assertThat(it).containsEntry("nomsNumber", survivorOffenderNo)
              .containsEntry("removedNomsNumber", removedOffenderNo)
              .containsEntry("bookingId", bookingId.toString())
              .doesNotContainKey("dpsCsraId")
            assertProperties(it)
          },
          isNull(),
        )
      }
    }

    @Nested
    inner class HappyPath {
      @Test
      fun `will correct the mappings between the existing DPS and NOMIS CSRAs`() {
        csraNomisApiMockServer.stubGetCsrasForPrisoner(survivorOffenderNo, emptyList())

        sendMergeMessage()
        waitForMergeSuccess()

        csraMappingApiMockServer.verify(
          putRequestedFor(urlPathEqualTo("/mapping/csras/merge/from/$removedOffenderNo/to/$survivorOffenderNo")),
        )
        csraNomisApiMockServer.verify(1, getRequestedFor(urlPathEqualTo(nomisPath)))
      }

      @Test
      fun `will ignore CSRAs from a different booking or not copied by the merge`() {
        csraNomisApiMockServer.stubGetCsrasForPrisoner(
          survivorOffenderNo,
          listOf(copiedCsra.copy(bookingId = 11L), copiedCsra.copy(sequence = 2, auditModuleName = "OCDNOQUE")),
        )

        sendMergeMessage()
        waitForMergeSuccess()

        csraMappingApiMockServer.verify(0, getRequestedFor(urlPathMatching("$mappingPath/booking-id/.*")))
        verifyNoCsraCreated()
      }

      @Test
      fun `will not recreate a copied CSRA that already has a mapping`() {
        csraNomisApiMockServer.stubGetCsrasForPrisoner(survivorOffenderNo, listOf(copiedCsra))
        csraMappingApiMockServer.stubGetByNomisId(bookingId = bookingId, sequence = copiedCsra.sequence)

        sendMergeMessage()
        waitForMergeSuccess()

        verifyMappingLookup(copiedCsra.sequence)
        verifyNoCsraCreated()
      }

      @Test
      fun `will create DPS reviews and mappings for each unmapped CSRA copied by the merge`() {
        val dpsIdsBySequence = mapOf(copiedCsra.sequence to dpsCsraId, 2 to UUID.randomUUID().toString())
        csraNomisApiMockServer.stubGetCsrasForPrisoner(
          survivorOffenderNo,
          dpsIdsBySequence.keys.map { copiedCsra.copy(sequence = it) },
        )
        csraMappingApiMockServer.stubPostMapping()
        dpsIdsBySequence.forEach { (sequence, dpsId) ->
          csraMappingApiMockServer.stubGetByNomisId(bookingId = bookingId, sequence = sequence, status = HttpStatus.NOT_FOUND)
          csraApi.stubSyncCsraCreate(survivorOffenderNo, sequence, dpsId)
        }

        sendMergeMessage()
        waitForMergeSuccess {
          dpsIdsBySequence.forEach { (sequence, dpsId) ->
            assertThat(it).containsEntry("merge-csra-$sequence-dpsCsraId", dpsId)
          }
        }

        dpsIdsBySequence.forEach { (sequence, dpsId) ->
          verifyMappingLookup(sequence)
          csraApi.verify(
            1,
            postRequestedFor(urlPathEqualTo(syncPath))
              .withRequestBodyJsonPath("review.bookingId", bookingId)
              .withRequestBodyJsonPath("review.nomisSequence", sequence),
          )
          verifyMappingCreated(sequence, dpsId)
        }
      }
    }

    @Nested
    inner class MappingCreationFailures {
      @BeforeEach
      fun setUp() {
        csraNomisApiMockServer.stubGetCsrasForPrisoner(survivorOffenderNo, listOf(copiedCsra))
        csraMappingApiMockServer.stubGetByNomisId(bookingId = bookingId, sequence = copiedCsra.sequence, status = HttpStatus.NOT_FOUND)
        csraApi.stubSyncCsraCreate(survivorOffenderNo, dpsCsraId)
      }

      @Test
      fun `will report a duplicate mapping without retrying creation`() {
        val duplicate = CsraMappingDto(dpsCsraId, bookingId, copiedCsra.sequence, survivorOffenderNo, NOMIS_CREATED)
        val existing = duplicate.copy(dpsCsraId = UUID.randomUUID().toString())
        mappingApi.stubFor(
          post(mappingPath).willReturn(jsonResponse(DuplicateErrorResponse(DuplicateErrorContent(duplicate, existing)), 409)),
        )

        sendMergeMessage()
        waitForMergeSuccess { assertThat(it).doesNotContainKey("mapping") }

        verify(telemetryClient).trackEvent(
          eq("csra-from-nomis-sync-duplicate"),
          check {
            assertThat(it).containsEntry("duplicateDpsCsraId", dpsCsraId)
            assertThat(it).containsEntry("existingDpsCsraId", existing.dpsCsraId)
          },
          isNull(),
        )
        verifyMappingCreated(copiedCsra.sequence, dpsCsraId)
      }

      @Test
      fun `will retry mapping creation without creating a second DPS review`() {
        csraMappingApiMockServer.stubPostMappingFailureFollowedBySuccess()

        sendMergeMessage()
        waitForMergeSuccess { assertThat(it).containsEntry("mapping", "initial-failure") }
        waitForAnyProcessingToComplete("csra-mapping-created-success")

        csraApi.verify(1, postRequestedFor(urlPathEqualTo(syncPath)))
        verifyMappingCreated(copiedCsra.sequence, dpsCsraId, attempts = 2)
      }

      @Test
      fun `will report repeated mapping failures without creating a second DPS review`() {
        csraMappingApiMockServer.stubPostMapping(HttpStatus.INTERNAL_SERVER_ERROR)

        sendMergeMessage()
        waitForMergeSuccess { assertThat(it).containsEntry("mapping", "initial-failure") }

        await untilAsserted {
          verify(telemetryClient, times(2)).trackEvent(
            eq("csra-mapping-created-failure"),
            check {
              assertThat(it).containsEntry("dpsCsraId", dpsCsraId)
              assertThat(it["error"]).startsWith("500 Internal Server Error")
            },
            isNull(),
          )
        }
        csraApi.verify(1, postRequestedFor(urlPathEqualTo(syncPath)))
      }
    }

    private fun verifyMappingLookup(sequence: Int) {
      csraMappingApiMockServer.verify(
        1,
        getRequestedFor(urlPathEqualTo("$mappingPath/booking-id/$bookingId/sequence/$sequence")),
      )
    }

    private fun verifyMappingCreated(sequence: Int, dpsId: String, attempts: Int = 1) {
      csraMappingApiMockServer.verify(
        attempts,
        postRequestedFor(urlPathEqualTo(mappingPath))
          .withRequestBodyJsonPath("nomisBookingId", bookingId)
          .withRequestBodyJsonPath("nomisSequence", sequence)
          .withRequestBodyJsonPath("offenderNo", survivorOffenderNo)
          .withRequestBodyJsonPath("dpsCsraId", dpsId)
          .withRequestBodyJsonPath("mappingType", "NOMIS_CREATED"),
      )
    }

    private fun verifyNoCsraCreated() {
      csraApi.verify(0, postRequestedFor(urlPathMatching("/nomis-sync/sync/.*")))
      csraMappingApiMockServer.verify(0, postRequestedFor(urlPathEqualTo(mappingPath)))
    }
  }
}
