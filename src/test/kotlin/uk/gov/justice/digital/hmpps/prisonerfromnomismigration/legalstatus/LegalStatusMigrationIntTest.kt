package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus

import com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo
import kotlinx.coroutines.runBlocking
import org.assertj.core.api.Assertions.assertThat
import org.awaitility.kotlin.atMost
import org.awaitility.kotlin.await
import org.awaitility.kotlin.matches
import org.awaitility.kotlin.untilAsserted
import org.awaitility.kotlin.untilCallTo
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.mockito.kotlin.any
import org.mockito.kotlin.atLeast
import org.mockito.kotlin.check
import org.mockito.kotlin.eq
import org.mockito.kotlin.isNull
import org.mockito.kotlin.reset
import org.mockito.kotlin.verify
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.reactive.server.returnResult
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helper.MigrationResult
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus.LegalStatusDpsApiExtension.Companion.dpsLegalStatusServer
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus.LegalStatusDpsApiMockServer.Companion.syncMigrationBulkCreateImprisonmentStatusesResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus.model.ImprisonmentStatusIdMapping
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus.model.SyncMigrationBulkCreateImprisonmentStatusesResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus.model.SyncMigrationCreateImprisonmentStatusRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus.model.SyncMigrationCreateImprisonmentStatusesRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.DuplicateErrorContentObject
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.DuplicateMappingErrorResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.ImprisonmentStatusMappingDto.MappingType.MIGRATED
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.CodeDescription
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.ImprisonmentStatusResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.persistence.repository.MigrationHistoryRepository
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.wiremock.MappingApiExtension
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.wiremock.NomisApiExtension
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.wiremock.withRequestBodyJsonPath
import uk.gov.justice.hmpps.sqs.countMessagesOnQueue
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.UUID

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class LegalStatusMigrationIntTest(
  @Autowired private val nomisApiMock: LegalStatusNomisApiMockServer,
  @Autowired private val mappingApiMock: LegalStatusMappingApiMockServer,
  @Autowired private val migrationHistoryRepository: MigrationHistoryRepository,
) : LegalStatusIntegrationTestBase() {
  private val nomisApi = NomisApiExtension.nomisApi
  private val dpsApi = dpsLegalStatusServer

  override fun resetTelemetryClient() {}

  override fun getQueues() = listOf(legalStatusMigrationQueue)

  internal fun setupMigrationTest() = runBlocking {
    migrationHistoryRepository.deleteAll()
    NomisApiExtension.resetAndDisableResetBeforeEach()
    MappingApiExtension.resetAndDisableResetBeforeEach()
    LegalStatusDpsApiExtension.resetAndDisableResetBeforeEach()
    tearDownTelemetryClient()
  }

  @AfterAll
  fun tearDownTelemetryClient() = reset(telemetryClient)

  @Nested
  @TestInstance(TestInstance.Lifecycle.PER_CLASS)
  inner class StartMigration {
    @Nested
    inner class Security {
      @Test
      fun `access forbidden when no role`() {
        webTestClient.post().uri("/migrate/legal-status")
          .headers(setAuthorisation(roles = listOf()))
          .contentType(MediaType.APPLICATION_JSON)
          .bodyValue("{}")
          .exchange()
          .expectStatus().isForbidden
      }

      @Test
      fun `access forbidden with wrong role`() {
        webTestClient.post().uri("/migrate/legal-status")
          .headers(setAuthorisation(roles = listOf("ROLE_BANANAS")))
          .contentType(MediaType.APPLICATION_JSON)
          .bodyValue("{}")
          .exchange()
          .expectStatus().isForbidden
      }

      @Test
      fun `access unauthorised with no auth token`() {
        webTestClient.post().uri("/migrate/legal-status")
          .contentType(MediaType.APPLICATION_JSON)
          .bodyValue("{}")
          .exchange()
          .expectStatus().isUnauthorized
      }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    inner class HappyPath {
      private lateinit var migrationResult: MigrationResult
      private val dpsId1 = UUID.randomUUID()
      private val dpsId2 = UUID.randomUUID()

      @BeforeAll
      fun setUp() {
        setupMigrationTest()
        nomisApi.stubGetPrisonerIds(totalElements = 1, pageSize = 1)
        nomisApi.stubGetAllPrisonersIdRangesAndInRange(pageSize = 1, totalElements = 1)
        nomisApiMock.stubGetImprisonmentStatuses(
          "A0000KT",
          listOf(
            // Every NOMIS field is given a distinct value so that any mix-up between fields is detected
            ImprisonmentStatusResponse(
              bookingId = 222,
              sequence = 1,
              offenderNo = "A0000KT",
              prisonId = "BXI",
              status = CodeDescription(code = "SENT03", description = "Adult Imprisonment Without Option"),
              createdBy = "CREATE.USER",
              createdAt = LocalDateTime.parse("2024-03-04T05:06:07"),
              updatedBy = "MODIFY.USER",
              updatedAt = LocalDateTime.parse("2024-03-05T05:06:08"),
              comment = "A comment",
              // The following have no DPS equivalent and are not migrated
              active = false,
              bookingSequence = 3,
              bookingBeginDate = LocalDateTime.parse("2024-02-01T08:09:10"),
              bookingEndDate = LocalDateTime.parse("2024-05-01T00:00"),
              effectiveDateTime = LocalDateTime.parse("2024-03-06T05:06:09"),
              expiryDate = LocalDate.parse("2024-04-01"),
            ),
            imprisonmentStatusResponse(bookingId = 222, sequence = 2, offenderNo = "A0000KT", statusCode = "REMAND"),
          ),
        )
        dpsApi.stubMigrateImprisonmentStatuses(
          "A0000KT",
          SyncMigrationBulkCreateImprisonmentStatusesResponse(
            createdImprisonmentStatusIds = listOf(
              ImprisonmentStatusIdMapping(nomisBookingId = 222, nomisSequenceNumber = 1, dpsId = dpsId1),
              ImprisonmentStatusIdMapping(nomisBookingId = 222, nomisSequenceNumber = 2, dpsId = dpsId2),
            ),
          ),
        )
        mappingApiMock.stubCreateMappings()

        migrationResult = performMigration()
      }

      @Test
      fun `will retrieve all prisoner ids to migrate`() {
        nomisApi.verify(getRequestedFor(urlPathEqualTo("/prisoners/id-ranges")))
        nomisApi.verify(getRequestedFor(urlPathEqualTo("/prisoners/ids-in-range")))
      }

      @Test
      fun `will retrieve the imprisonment statuses for the prisoner`() {
        nomisApi.verify(getRequestedFor(urlPathEqualTo("/prisoners/A0000KT/imprisonment-statuses")))
      }

      @Test
      fun `will migrate the prisoner into DPS`() {
        dpsApi.verify(postRequestedFor(urlPathEqualTo("/sync/migration/A0000KT")))
      }

      @Test
      fun `will pass every field to DPS`() {
        val request: SyncMigrationCreateImprisonmentStatusesRequest = LegalStatusDpsApiMockServer.getRequestBody(postRequestedFor(urlPathEqualTo("/sync/migration/A0000KT")))
        assertThat(request.imprisonmentStatuses).hasSize(2)
        assertThat(request.imprisonmentStatuses[0])
          .usingRecursiveComparison()
          .isEqualTo(
            SyncMigrationCreateImprisonmentStatusRequest(
              nomisBookingId = 222,
              nomisSequenceNumber = 1,
              prisonNumber = "A0000KT",
              prisonId = "BXI",
              status = "SENT03",
              createdBy = "CREATE.USER",
              createdAt = LocalDateTime.parse("2024-03-04T05:06:07"),
              updatedBy = "MODIFY.USER",
              updatedAt = LocalDateTime.parse("2024-03-05T05:06:08"),
              comment = "A comment",
            ),
          )
      }

      @Test
      fun `will default the updated fields to the created fields when the status has never been updated`() {
        val request: SyncMigrationCreateImprisonmentStatusesRequest = LegalStatusDpsApiMockServer.getRequestBody(postRequestedFor(urlPathEqualTo("/sync/migration/A0000KT")))
        with(request.imprisonmentStatuses[1]) {
          assertThat(status).isEqualTo("REMAND")
          assertThat(updatedBy).isEqualTo("USER1")
          assertThat(updatedAt).isEqualTo(LocalDateTime.parse("2026-01-01T10:00:00"))
        }
      }

      @Test
      fun `will create mappings for all the imprisonment statuses migrated`() {
        mappingApiMock.verify(
          postRequestedFor(urlPathEqualTo("/mapping/legal-status/batch"))
            .withRequestBodyJsonPath("$.size()", 2)
            .withRequestBodyJsonPath("$[0].dpsId", dpsId1.toString())
            .withRequestBodyJsonPath("$[0].nomisBookingId", 222)
            .withRequestBodyJsonPath("$[0].nomisSequenceNumber", 1)
            .withRequestBodyJsonPath("$[0].mappingType", MIGRATED.value)
            .withRequestBodyJsonPath("$[0].label", migrationResult.migrationId)
            .withRequestBodyJsonPath("$[1].dpsId", dpsId2.toString())
            .withRequestBodyJsonPath("$[1].nomisBookingId", 222)
            .withRequestBodyJsonPath("$[1].nomisSequenceNumber", 2),
        )
      }

      @Test
      fun `will track telemetry for the entity`() {
        verify(telemetryClient).trackEvent(
          eq("legalstatus-migration-entity-migrated"),
          check {
            assertThat(it["offenderNo"]).isEqualTo("A0000KT")
            assertThat(it["migrationId"]).isEqualTo(migrationResult.migrationId)
            assertThat(it["count"]).isEqualTo("2")
          },
          isNull(),
        )
      }

      @Test
      fun `will mark migration as complete`() {
        assertMigrationCompleted(migrationResult.migrationId)
      }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    inner class HappyPathMultiplePrisoners {
      private lateinit var migrationResult: MigrationResult

      @BeforeAll
      fun setUp() {
        setupMigrationTest()
        nomisApi.stubGetPrisonerIds(totalElements = 3, pageSize = 1)
        nomisApi.stubGetAllPrisonersIdRangesAndInRange(pageSize = 2, totalElements = 3)
        listOf("A0000KT", "A0001KT", "A0002KT").forEach {
          nomisApiMock.stubGetImprisonmentStatuses(it)
          dpsApi.stubMigrateImprisonmentStatuses(it)
        }
        mappingApiMock.stubCreateMappings()

        migrationResult = performMigration()
      }

      @Test
      fun `will migrate every prisoner into DPS`() {
        listOf("A0000KT", "A0001KT", "A0002KT").forEach {
          dpsApi.verify(postRequestedFor(urlPathEqualTo("/sync/migration/$it")))
        }
      }

      @Test
      fun `will create mappings for every prisoner`() {
        mappingApiMock.verify(3, postRequestedFor(urlPathEqualTo("/mapping/legal-status/batch")))
      }

      @Test
      fun `will mark migration as complete`() {
        assertMigrationCompleted(migrationResult.migrationId)
      }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    inner class SinglePrisoner {
      @BeforeAll
      fun setUp() {
        setupMigrationTest()
        nomisApiMock.stubGetImprisonmentStatuses("A1234BC")
        dpsApi.stubMigrateImprisonmentStatuses("A1234BC")
        mappingApiMock.stubCreateMappings()

        performMigration(prisonerNumber = "A1234BC")
      }

      @Test
      fun `will not look up prisoner ids in NOMIS`() {
        nomisApi.verify(0, getRequestedFor(urlPathEqualTo("/prisoners/id-ranges")))
        nomisApi.verify(0, getRequestedFor(urlPathEqualTo("/prisoners/ids-in-range")))
      }

      @Test
      fun `will migrate only the requested prisoner`() {
        dpsApi.verify(1, postRequestedFor(urlPathEqualTo("/sync/migration/A1234BC")))
      }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    inner class PrisonerWithNoImprisonmentStatuses {
      @BeforeAll
      fun setUp() {
        setupMigrationTest()
        nomisApiMock.stubGetImprisonmentStatuses("A1234BC", emptyList())
        dpsApi.stubMigrateImprisonmentStatuses("A1234BC", SyncMigrationBulkCreateImprisonmentStatusesResponse(createdImprisonmentStatusIds = emptyList()))
        mappingApiMock.stubCreateMappings()

        performMigration(prisonerNumber = "A1234BC")
      }

      @Test
      fun `will migrate an empty list to DPS`() {
        val request: SyncMigrationCreateImprisonmentStatusesRequest = LegalStatusDpsApiMockServer.getRequestBody(postRequestedFor(urlPathEqualTo("/sync/migration/A1234BC")))
        assertThat(request.imprisonmentStatuses).isEmpty()
      }

      @Test
      fun `will track telemetry with a zero count`() {
        verify(telemetryClient).trackEvent(
          eq("legalstatus-migration-entity-migrated"),
          check {
            assertThat(it["offenderNo"]).isEqualTo("A1234BC")
            assertThat(it["count"]).isEqualTo("0")
          },
          isNull(),
        )
      }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    inner class MappingCreateFailsThenSucceeds {
      @BeforeAll
      fun setUp() {
        setupMigrationTest()
        nomisApiMock.stubGetImprisonmentStatuses("A1234BC")
        dpsApi.stubMigrateImprisonmentStatuses("A1234BC")
        mappingApiMock.stubCreateMappingsFailureFollowedBySuccess()

        performMigration(prisonerNumber = "A1234BC")
      }

      @Test
      fun `will migrate the imprisonment statuses to DPS only once`() {
        dpsApi.verify(1, postRequestedFor(urlPathEqualTo("/sync/migration/A1234BC")))
      }

      @Test
      fun `will retry creating the mappings`() {
        await untilAsserted {
          mappingApiMock.verify(2, postRequestedFor(urlPathEqualTo("/mapping/legal-status/batch")))
        }
      }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    inner class DuplicateMapping {
      private lateinit var migrationResult: MigrationResult
      private val dpsId = UUID.randomUUID()
      private val existingDpsId = UUID.randomUUID()

      @BeforeAll
      fun setUp() {
        setupMigrationTest()
        nomisApiMock.stubGetImprisonmentStatuses("A1234BC")
        dpsApi.stubMigrateImprisonmentStatuses("A1234BC", syncMigrationBulkCreateImprisonmentStatusesResponse(dpsId = dpsId))
        mappingApiMock.stubCreateMappingsConflict(
          DuplicateMappingErrorResponse(
            moreInfo = DuplicateErrorContentObject(
              duplicate = imprisonmentStatusMapping(dpsId = dpsId, mappingType = MIGRATED),
              existing = imprisonmentStatusMapping(dpsId = existingDpsId, mappingType = MIGRATED),
            ),
            status = DuplicateMappingErrorResponse.Status._409_CONFLICT,
            errorCode = 1409,
            userMessage = "Duplicate mapping",
          ),
        )

        migrationResult = performMigration(prisonerNumber = "A1234BC")
      }

      @Test
      fun `will not retry creating the mappings`() {
        mappingApiMock.verify(1, postRequestedFor(urlPathEqualTo("/mapping/legal-status/batch")))
      }

      @Test
      fun `will track duplicate telemetry`() {
        verify(telemetryClient).trackEvent(
          eq("legalstatus-migration-entity-duplicate"),
          check {
            assertThat(it["offenderNo"]).isEqualTo("A1234BC")
            assertThat(it["migrationId"]).isEqualTo(migrationResult.migrationId)
            assertThat(it["duplicateDpsId"]).isEqualTo(dpsId.toString())
            assertThat(it["duplicateNomisBookingId"]).isEqualTo("12345")
            assertThat(it["duplicateNomisSequenceNumber"]).isEqualTo("1")
            assertThat(it["existingDpsId"]).isEqualTo(existingDpsId.toString())
            assertThat(it["existingNomisBookingId"]).isEqualTo("12345")
            assertThat(it["existingNomisSequenceNumber"]).isEqualTo("1")
          },
          isNull(),
        )
      }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    inner class DpsFailure {
      private lateinit var migrationResult: MigrationResult

      @BeforeAll
      fun setUp() {
        setupMigrationTest()
        nomisApiMock.stubGetImprisonmentStatuses("A1234BC")
        dpsApi.stubMigrateImprisonmentStatuses("A1234BC", status = 400)

        migrationResult = performMigration(prisonerNumber = "A1234BC")

        await untilCallTo {
          legalStatusMigrationDlqClient.countMessagesOnQueue(legalStatusMigrationDlqUrl).get()
        } matches { it == 1 }
      }

      @Test
      fun `will attempt to migrate to DPS as per dlqMaxReceiveCount but not create mappings`() {
        dpsApi.verify(2, postRequestedFor(urlPathEqualTo("/sync/migration/A1234BC")))
        mappingApiMock.verify(0, postRequestedFor(urlPathEqualTo("/mapping/legal-status/batch")))
      }

      @Test
      fun `will publish fail telemetry`() {
        verify(telemetryClient, atLeast(2)).trackEvent(
          eq("legalstatus-migration-entity-failed"),
          check {
            assertThat(it["offenderNo"]).isEqualTo("A1234BC")
            assertThat(it["migrationId"]).isEqualTo(migrationResult.migrationId)
            assertThat(it["reason"]).contains("400 Bad Request")
          },
          isNull(),
        )
      }
    }
  }

  private fun assertMigrationCompleted(migrationId: String) {
    webTestClient.get().uri("/migrate/history/$migrationId")
      .headers(setAuthorisation(roles = listOf("ROLE_PRISONER_FROM_NOMIS__MIGRATION__RW")))
      .header("Content-Type", "application/json")
      .exchange()
      .expectStatus().isOk
      .expectBody()
      .jsonPath("$.migrationId").isEqualTo(migrationId)
      .jsonPath("$.status").isEqualTo("COMPLETED")
  }

  private fun performMigration(prisonerNumber: String? = null): MigrationResult = webTestClient.post().uri("/migrate/legal-status")
    .headers(setAuthorisation(roles = listOf("PRISONER_FROM_NOMIS__MIGRATION__RW")))
    .contentType(MediaType.APPLICATION_JSON)
    .bodyValue(LegalStatusMigrationFilter(prisonerNumber = prisonerNumber))
    .exchange()
    .expectStatus().isAccepted.returnResult<MigrationResult>().responseBody.blockFirst()!!
    .also {
      await atMost Duration.ofSeconds(60) untilAsserted {
        verify(telemetryClient).trackEvent(eq("legalstatus-migration-completed"), any(), isNull())
      }
    }
}
