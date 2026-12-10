package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.movements.release

import com.github.tomakehurst.wiremock.client.WireMock.equalToJson
import com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.putRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo
import kotlinx.coroutines.runBlocking
import org.assertj.core.api.Assertions.assertThat
import org.awaitility.kotlin.atMost
import org.awaitility.kotlin.await
import org.awaitility.kotlin.untilAsserted
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.check
import org.mockito.kotlin.eq
import org.mockito.kotlin.isNull
import org.mockito.kotlin.reset
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyBlocking
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.test.web.reactive.server.returnResult
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.data.MigrationContext
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helper.MigrationResult
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.movements.release.ReleaseScheduleDpsApiExtension.Companion.dpsReleaseSchedulerServer
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.DuplicateErrorContentObject
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.DuplicateMappingErrorResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.ReleaseDetailsBookingMappingDto
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.ReleaseDetailsMappingsDto
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.BookingReleaseResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.OffenderReleaseResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.PrisonNumberAndRootOffenderId
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.ReleaseDetailsHistoryResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.ReleaseDetailsResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.persistence.repository.MigrationHistoryRepository
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.releaseschedule.model.AtAndBy
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.releaseschedule.model.ReleaseMapping
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.releaseschedule.model.ResyncReleasesRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.releaseschedule.model.ResyncResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.wiremock.MappingApiExtension
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.wiremock.NomisApiExtension
import java.time.Duration
import java.time.LocalDateTime
import java.util.UUID

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ReleaseScheduleMigrationIntTest(
  @Autowired private val migrationHistoryRepository: MigrationHistoryRepository,
  @Autowired private val releaseNomisApi: ReleaseScheduleNomisApiMockServer,
  @Autowired private val mappingApi: ReleaseScheduleMappingApiMockServer,
) : ReleaseScheduleIntegrationTestBase() {

  private val nomisApi = NomisApiExtension.nomisApi
  private val dpsApi = dpsReleaseSchedulerServer
  private lateinit var migrationId: String

  override fun resetTelemetryClient() {}

  internal fun setupMigrationTest() = runBlocking {
    migrationHistoryRepository.deleteAll()

    NomisApiExtension.resetAndDisableResetBeforeEach()
    MappingApiExtension.resetAndDisableResetBeforeEach()
    ReleaseScheduleDpsApiExtension.resetAndDisableResetBeforeEach()

    tearDownTelemetryClient()
    reset(releaseScheduleMigrationService)
  }

  @AfterAll
  fun tearDownTelemetryClient() = reset(telemetryClient)

  private fun stubMigrationDependencies(entities: Int, pageSize: Long) {
    nomisApi.stubGetPrisonerIds(entities.toLong(), 1, "A0000KT")
    nomisApi.stubGetAllPrisonersIdRangesAndInRange(pageSize = pageSize, totalElements = entities.toLong())
    ((0 until entities).map { index -> "A%04dKT".format(index) } + "A1234BC").forEach { prisonerNumber ->
      releaseNomisApi.stubGetOffenderReleaseDetails(prisonerNumber)
      dpsApi.stubResyncReleases(prisonerNumber)
    }
    mappingApi.stubGetReleaseDetailsMappingsByBookingIds()
    mappingApi.stubCreateReleaseDetailsMigrationMappings()
  }

  private fun migratedPrisonerNumbers(count: Int): List<String> = argumentCaptor<MigrationContext<PrisonNumberAndRootOffenderId>>().run {
    verifyBlocking(releaseScheduleMigrationService, times(count)) { migrateNomisEntity(capture()) }
    allValues.map { it.body.prisonNumber }
  }

  @Nested
  @TestInstance(TestInstance.Lifecycle.PER_CLASS)
  inner class FullMigration {
    @BeforeAll
    fun setUp() {
      setupMigrationTest()

      stubMigrationDependencies(entities = 3, pageSize = 2)
      performMigration()
    }

    @Test
    fun `should migrate all prisoners`() {
      assertThat(migratedPrisonerNumbers(3)).containsExactlyInAnyOrder("A0000KT", "A0001KT", "A0002KT")
    }
  }

  @Nested
  @TestInstance(TestInstance.Lifecycle.PER_CLASS)
  inner class MigrateSinglePrisoner {
    @BeforeAll
    fun setUp() {
      setupMigrationTest()

      stubMigrationDependencies(entities = 100, pageSize = 10)
      performMigration("A1234BC")
    }

    @Test
    fun `should migrate only the requested prisoner`() {
      assertThat(migratedPrisonerNumbers(1)).containsExactly("A1234BC")
    }
  }

  @Nested
  @TestInstance(TestInstance.Lifecycle.PER_CLASS)
  inner class MigrateEntity {
    private val prisonerNumber = "A0000KT"
    private val dpsReleaseId1 = UUID.randomUUID()
    private val dpsHistoryReleaseId1 = UUID.randomUUID()
    private val dpsHistoryReleaseId2 = UUID.randomUUID()
    private val dpsReleaseId2 = UUID.randomUUID()

    @BeforeAll
    fun setUp() {
      setupMigrationTest()

      stubMigrationDependencies(entities = 1, pageSize = 1)
      releaseNomisApi.stubGetOffenderReleaseDetails(
        prisonerNumber,
        OffenderReleaseResponse(
          offenderNo = prisonerNumber,
          bookings = listOf(
            booking(
              bookingId = 12345L,
              current = releaseDetailsResponse(12345L),
              history = listOf(
                ReleaseDetailsHistoryResponse(
                  sequence = 1,
                  details = releaseDetailsResponse(12345L, statusCode = "CANC", audit = releaseDetailsAudit(LocalDateTime.parse("2026-11-10T08:00:00"), "MOVE_USER1")),
                ),
                ReleaseDetailsHistoryResponse(
                  sequence = 2,
                  details = releaseDetailsResponse(12345L, statusCode = "CANC", audit = releaseDetailsAudit(LocalDateTime.parse("2026-11-20T08:00:00"), "MOVE_USER2")),
                ),
              ),
              bookingBeginDate = LocalDateTime.parse("2026-10-01T09:00:00"),
            ),
            booking(
              bookingId = 67890L,
              current = releaseDetailsResponse(
                67890L,
                audit = releaseDetailsAudit(modifyDatetime = LocalDateTime.parse("2026-11-02T11:00:00"), modifyUserId = "MODIFY_USER"),
              ),
            ),
          ),
        ),
      )
      dpsApi.stubResyncReleases(
        prisonerNumber,
        ResyncResponse(
          releases = listOf(
            ReleaseMapping(dpsId = dpsHistoryReleaseId1, legacyBookingId = 12345L, legacySequenceNumber = 1),
            ReleaseMapping(dpsId = dpsHistoryReleaseId2, legacyBookingId = 12345L, legacySequenceNumber = 2),
            ReleaseMapping(dpsId = dpsReleaseId1, legacyBookingId = 12345L),
            ReleaseMapping(dpsId = dpsReleaseId2, legacyBookingId = 67890L),
          ),
        ),
      )
      migrationId = performMigration()
    }

    @Test
    fun `should send current release details and history to the DPS resync API`() {
      ReleaseScheduleDpsApiMockServer.getRequestBody<ResyncReleasesRequest>(
        putRequestedFor(urlPathEqualTo("/resync/releases/$prisonerNumber")),
      ).apply {
        assertThat(releases.map { Triple(it.release.legacyBookingId, it.release.legacySequenceNumber, it.release.statusCode) })
          .containsExactly(Triple(12345L, 1, "CANC"), Triple(12345L, 2, "CANC"), Triple(12345L, null, "SCH"), Triple(67890L, null, "SCH"))
        assertThat(releases.map { it.release.dpsId }).containsOnlyNulls()
        assertThat(releases[2].created).isEqualTo(AtAndBy(LocalDateTime.parse("2026-11-01T10:00:00"), "CREATE_USER"))
        assertThat(releases[2].modified).isNull()
        assertThat(releases[3].modified).isEqualTo(AtAndBy(LocalDateTime.parse("2026-11-02T11:00:00"), "MODIFY_USER"))
      }
    }

    // NOMIS stamps a history row with the time it was moved, which is when the next release was created
    @Test
    fun `should send history created audit from the booking begin date and the previous history row`() {
      ReleaseScheduleDpsApiMockServer.getRequestBody<ResyncReleasesRequest>(
        putRequestedFor(urlPathEqualTo("/resync/releases/$prisonerNumber")),
      ).apply {
        assertThat(releases[0].created).isEqualTo(AtAndBy(LocalDateTime.parse("2026-10-01T09:00:00"), "MOVE_USER1"))
        assertThat(releases[1].created).isEqualTo(AtAndBy(LocalDateTime.parse("2026-11-10T08:00:00"), "MOVE_USER1"))
      }
    }

    @Test
    fun `should create mappings for the current releases only`() {
      ReleaseScheduleMappingApiMockServer.getRequestBody<ReleaseDetailsMappingsDto>(
        putRequestedFor(urlPathEqualTo("/mapping/release-schedule/migrate")),
      ).apply {
        assertThat(offenderNo).isEqualTo(prisonerNumber)
        assertThat(migrationId).isEqualTo(this@ReleaseScheduleMigrationIntTest.migrationId)
        assertThat(bookings).containsExactly(
          ReleaseDetailsBookingMappingDto(bookingId = 12345L, dpsId = dpsReleaseId1),
          ReleaseDetailsBookingMappingDto(bookingId = 67890L, dpsId = dpsReleaseId2),
        )
      }
    }

    @Test
    fun `should publish telemetry`() {
      verify(telemetryClient).trackEvent(
        eq("release-schedule-migration-entity-migrated"),
        check {
          assertThat(it["offenderNo"]).isEqualTo(prisonerNumber)
          assertThat(it["migrationId"]).isEqualTo(migrationId)
        },
        isNull(),
      )
    }
  }

  @Nested
  @TestInstance(TestInstance.Lifecycle.PER_CLASS)
  inner class RemigrationReusesExistingDpsIds {
    private val prisonerNumber = "A0000KT"
    private val existingDpsId = UUID.randomUUID()

    @BeforeAll
    fun setUp() {
      setupMigrationTest()

      stubMigrationDependencies(entities = 1, pageSize = 1)
      releaseNomisApi.stubGetOffenderReleaseDetails(
        prisonerNumber,
        OffenderReleaseResponse(
          offenderNo = prisonerNumber,
          bookings = listOf(
            booking(
              bookingId = 12345L,
              current = releaseDetailsResponse(12345L),
              history = listOf(ReleaseDetailsHistoryResponse(sequence = 1, details = releaseDetailsResponse(12345L, statusCode = "CANC"))),
            ),
            booking(bookingId = 67890L, current = releaseDetailsResponse(67890L)),
          ),
        ),
      )
      mappingApi.stubGetReleaseDetailsMappingsByBookingIds(listOf(ReleaseDetailsBookingMappingDto(bookingId = 12345L, dpsId = existingDpsId)))
      migrationId = performMigration()
    }

    @Test
    fun `should look up mappings for the bookings with current release details`() {
      mappingApi.verify(
        postRequestedFor(urlPathEqualTo("/mapping/release-schedule/nomis-booking-ids/get-list"))
          .withRequestBody(equalToJson("[12345, 67890]")),
      )
    }

    @Test
    fun `should send the existing DPS id for the mapped current release only`() {
      ReleaseScheduleDpsApiMockServer.getRequestBody<ResyncReleasesRequest>(
        putRequestedFor(urlPathEqualTo("/resync/releases/$prisonerNumber")),
      ).apply {
        assertThat(releases.map { Triple(it.release.legacyBookingId, it.release.legacySequenceNumber, it.release.dpsId) })
          .containsExactly(Triple(12345L, 1, null), Triple(12345L, null, existingDpsId), Triple(67890L, null, null))
      }
    }
  }

  @Nested
  @TestInstance(TestInstance.Lifecycle.PER_CLASS)
  inner class MappingErrorRecovery {
    private val prisonerNumber = "A0000KT"
    private val dpsReleaseId = UUID.randomUUID()

    @BeforeAll
    fun setUp() {
      setupMigrationTest()

      stubMigrationDependencies(entities = 1, pageSize = 1)
      dpsApi.stubResyncReleases(
        prisonerNumber,
        ResyncResponse(releases = listOf(ReleaseMapping(dpsId = dpsReleaseId, legacyBookingId = 12345L))),
      )
      // The call to create mappings fails then succeeds on a retry
      mappingApi.stubCreateReleaseDetailsMigrationMappingsFailureFollowedBySuccess()
      migrationId = performMigration()
      await atMost Duration.ofSeconds(10) untilAsserted {
        mappingApi.verify(2, putRequestedFor(urlPathEqualTo("/mapping/release-schedule/migrate")))
        verify(telemetryClient).trackEvent(eq("release-schedule-migration-entity-migrated"), any(), isNull())
      }
    }

    @Test
    fun `should call DPS resync API once`() {
      dpsApi.verify(1, putRequestedFor(urlPathEqualTo("/resync/releases/$prisonerNumber")))
    }

    @Test
    fun `should attempt to create the same mappings twice`() {
      ReleaseScheduleMappingApiMockServer.getRequestBodies<ReleaseDetailsMappingsDto>(
        putRequestedFor(urlPathEqualTo("/mapping/release-schedule/migrate")),
      ).also { attempts ->
        assertThat(attempts).hasSize(2)
        assertThat(attempts).allSatisfy {
          assertThat(it.offenderNo).isEqualTo(prisonerNumber)
          assertThat(it.migrationId).isEqualTo(migrationId)
          assertThat(it.bookings).containsExactly(ReleaseDetailsBookingMappingDto(bookingId = 12345L, dpsId = dpsReleaseId))
        }
      }
    }
  }

  @Nested
  @TestInstance(TestInstance.Lifecycle.PER_CLASS)
  inner class MigrationFailure {
    private val prisonerNumber = "A0000KT"

    @BeforeAll
    fun setUp() {
      setupMigrationTest()

      stubMigrationDependencies(entities = 1, pageSize = 1)
      // The call to DPS fails
      dpsApi.stubResyncReleases(prisonerNumber, status = HttpStatus.BAD_REQUEST)
      migrationId = performMigration()
    }

    @Test
    fun `should call DPS resync API`() {
      dpsApi.verify(putRequestedFor(urlPathEqualTo("/resync/releases/$prisonerNumber")))
    }

    @Test
    fun `should NOT create mappings`() {
      mappingApi.verify(0, putRequestedFor(urlPathEqualTo("/mapping/release-schedule/migrate")))
    }

    @Test
    fun `should publish failed telemetry`() {
      verify(telemetryClient).trackEvent(
        eq("release-schedule-migration-entity-failed"),
        check {
          assertThat(it["offenderNo"]).isEqualTo(prisonerNumber)
          assertThat(it["migrationId"]).isEqualTo(migrationId)
          assertThat(it["reason"]).isNotBlank()
        },
        isNull(),
      )
    }
  }

  @Nested
  @TestInstance(TestInstance.Lifecycle.PER_CLASS)
  inner class MappingLookupFailure {
    private val prisonerNumber = "A0000KT"

    @BeforeAll
    fun setUp() {
      setupMigrationTest()

      stubMigrationDependencies(entities = 1, pageSize = 1)
      // Failing to look up existing mappings must not be mistaken for there being none
      mappingApi.stubGetReleaseDetailsMappingsByBookingIds(status = HttpStatus.INTERNAL_SERVER_ERROR)
      migrationId = performMigration()
    }

    @Test
    fun `should NOT call DPS resync API`() {
      dpsApi.verify(0, putRequestedFor(urlPathEqualTo("/resync/releases/$prisonerNumber")))
    }

    @Test
    fun `should NOT create mappings`() {
      mappingApi.verify(0, putRequestedFor(urlPathEqualTo("/mapping/release-schedule/migrate")))
    }

    @Test
    fun `should publish failed telemetry`() {
      verify(telemetryClient).trackEvent(
        eq("release-schedule-migration-entity-failed"),
        check {
          assertThat(it["offenderNo"]).isEqualTo(prisonerNumber)
          assertThat(it["migrationId"]).isEqualTo(migrationId)
          assertThat(it["reason"]).isNotBlank()
        },
        isNull(),
      )
    }
  }

  @Nested
  @TestInstance(TestInstance.Lifecycle.PER_CLASS)
  inner class IgnorePrisonerNotFoundInNomis {
    private val prisonerNumber = "A0000KT"

    @BeforeAll
    fun setUp() {
      setupMigrationTest()

      stubMigrationDependencies(entities = 1, pageSize = 1)
      releaseNomisApi.stubGetOffenderReleaseDetails(prisonerNumber, status = HttpStatus.NOT_FOUND)
      migrationId = performMigration()
    }

    @Test
    fun `should NOT call DPS resync API`() {
      dpsApi.verify(0, putRequestedFor(urlPathEqualTo("/resync/releases/$prisonerNumber")))
    }

    @Test
    fun `should NOT create mappings`() {
      mappingApi.verify(0, putRequestedFor(urlPathEqualTo("/mapping/release-schedule/migrate")))
    }

    @Test
    fun `should publish ignored telemetry`() {
      verifyIgnoredTelemetry(prisonerNumber)
    }
  }

  @Nested
  @TestInstance(TestInstance.Lifecycle.PER_CLASS)
  inner class IgnorePrisonerWithNoReleases {
    private val prisonerNumber = "A0000KT"

    @BeforeAll
    fun setUp() {
      setupMigrationTest()

      stubMigrationDependencies(entities = 1, pageSize = 1)
      releaseNomisApi.stubGetOffenderReleaseDetails(
        prisonerNumber,
        OffenderReleaseResponse(
          offenderNo = prisonerNumber,
          bookings = listOf(booking(bookingId = 12345L, current = null)),
        ),
      )
      migrationId = performMigration()
    }

    @Test
    fun `should NOT call DPS resync API`() {
      dpsApi.verify(0, putRequestedFor(urlPathEqualTo("/resync/releases/$prisonerNumber")))
    }

    @Test
    fun `should NOT create mappings`() {
      mappingApi.verify(0, putRequestedFor(urlPathEqualTo("/mapping/release-schedule/migrate")))
    }

    @Test
    fun `should publish ignored telemetry`() {
      verifyIgnoredTelemetry(prisonerNumber)
    }
  }

  @Nested
  @TestInstance(TestInstance.Lifecycle.PER_CLASS)
  inner class BookingWithHistoryButNoCurrentRelease {
    private val prisonerNumber = "A0000KT"
    private val dpsReleaseId = UUID.randomUUID()

    @BeforeAll
    fun setUp() {
      setupMigrationTest()

      stubMigrationDependencies(entities = 1, pageSize = 1)
      releaseNomisApi.stubGetOffenderReleaseDetails(
        prisonerNumber,
        OffenderReleaseResponse(
          offenderNo = prisonerNumber,
          bookings = listOf(
            booking(
              bookingId = 12345L,
              current = null,
              history = listOf(ReleaseDetailsHistoryResponse(sequence = 1, details = releaseDetailsResponse(12345L, statusCode = "CANC"))),
            ),
            booking(bookingId = 67890L, current = releaseDetailsResponse(67890L)),
          ),
        ),
      )
      dpsApi.stubResyncReleases(
        prisonerNumber,
        ResyncResponse(
          releases = listOf(
            ReleaseMapping(dpsId = UUID.randomUUID(), legacyBookingId = 12345L, legacySequenceNumber = 1),
            ReleaseMapping(dpsId = dpsReleaseId, legacyBookingId = 67890L),
          ),
        ),
      )
      migrationId = performMigration()
    }

    @Test
    fun `should send the history to the DPS resync API`() {
      ReleaseScheduleDpsApiMockServer.getRequestBody<ResyncReleasesRequest>(
        putRequestedFor(urlPathEqualTo("/resync/releases/$prisonerNumber")),
      ).apply {
        assertThat(releases.map { Triple(it.release.legacyBookingId, it.release.legacySequenceNumber, it.release.statusCode) })
          .containsExactly(Triple(12345L, 1, "CANC"), Triple(67890L, null, "SCH"))
      }
    }

    @Test
    fun `should only create a mapping for the booking with a current release`() {
      ReleaseScheduleMappingApiMockServer.getRequestBody<ReleaseDetailsMappingsDto>(
        putRequestedFor(urlPathEqualTo("/mapping/release-schedule/migrate")),
      ).apply {
        assertThat(bookings).containsExactly(ReleaseDetailsBookingMappingDto(bookingId = 67890L, dpsId = dpsReleaseId))
      }
    }
  }

  @Nested
  @TestInstance(TestInstance.Lifecycle.PER_CLASS)
  inner class DuplicateMapping {
    private val prisonerNumber = "A0000KT"
    private val dpsId = UUID.randomUUID()

    @BeforeAll
    fun setUp() {
      setupMigrationTest()

      stubMigrationDependencies(entities = 1, pageSize = 1)
      // The mapping API reports a DPS id already mapped to a different booking
      mappingApi.stubCreateReleaseDetailsMigrationMappingsConflict(
        error = DuplicateMappingErrorResponse(
          moreInfo = DuplicateErrorContentObject(
            existing = releaseDetailsMappings(nomisBookingId = 1L, dpsId = dpsId),
            duplicate = releaseDetailsMappings(nomisBookingId = 2L, dpsId = dpsId),
          ),
          status = DuplicateMappingErrorResponse.Status._409_CONFLICT,
          errorCode = 1409,
          userMessage = "Duplicate mapping",
        ),
      )
      migrationId = performMigration()
      await atMost Duration.ofSeconds(10) untilAsserted {
        verify(telemetryClient).trackEvent(eq("release-schedule-migration-entity-duplicate"), any(), isNull())
      }
    }

    @Test
    fun `should call DPS resync API once`() {
      dpsApi.verify(1, putRequestedFor(urlPathEqualTo("/resync/releases/$prisonerNumber")))
    }

    @Test
    fun `should NOT retry creating the mappings`() {
      mappingApi.verify(1, putRequestedFor(urlPathEqualTo("/mapping/release-schedule/migrate")))
    }

    @Test
    fun `should publish duplicate telemetry`() {
      verify(telemetryClient).trackEvent(
        eq("release-schedule-migration-entity-duplicate"),
        check {
          assertThat(it["offenderNo"]).isEqualTo(prisonerNumber)
          assertThat(it["migrationId"]).isEqualTo(migrationId)
        },
        isNull(),
      )
    }
  }

  @Nested
  inner class Repair {
    private val prisonerNumber = "A0000KT"

    private fun repairPrisoner(role: String = "ROLE_PRISONER_FROM_NOMIS__MIGRATION__RW") = webTestClient.put()
      .uri("/migrate/release-schedule/repair/$prisonerNumber")
      .headers(setAuthorisation(roles = listOf(role)))
      .exchange()

    private fun stubRepairDependencies() {
      dpsApi.stubResyncReleases(prisonerNumber)
      mappingApi.stubGetReleaseDetailsMappingsByBookingIds()
      mappingApi.stubCreateReleaseDetailsMigrationMappings()
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    inner class HappyPath {
      private val dpsReleaseId = UUID.randomUUID()

      @BeforeAll
      fun setUp() {
        setupMigrationTest()
        releaseNomisApi.stubGetOffenderReleaseDetails(
          prisonerNumber,
          OffenderReleaseResponse(
            offenderNo = prisonerNumber,
            bookings = listOf(booking(bookingId = 12345L, current = releaseDetailsResponse(12345L))),
          ),
        )
        stubRepairDependencies()
        dpsApi.stubResyncReleases(
          prisonerNumber,
          ResyncResponse(releases = listOf(ReleaseMapping(dpsId = dpsReleaseId, legacyBookingId = 12345L))),
        )
        repairPrisoner().expectStatus().isOk
      }

      @Test
      fun `should send the releases to the DPS resync API`() {
        dpsApi.verify(1, putRequestedFor(urlPathEqualTo("/resync/releases/$prisonerNumber")))
      }

      @Test
      fun `should create mappings`() {
        ReleaseScheduleMappingApiMockServer.getRequestBody<ReleaseDetailsMappingsDto>(
          putRequestedFor(urlPathEqualTo("/mapping/release-schedule/migrate")),
        ).apply {
          assertThat(offenderNo).isEqualTo(prisonerNumber)
          assertThat(bookings).containsExactly(ReleaseDetailsBookingMappingDto(bookingId = 12345L, dpsId = dpsReleaseId))
        }
      }

      @Test
      fun `should publish telemetry`() {
        verify(telemetryClient).trackEvent(
          eq("release-schedule-migration-entity-repair-requested"),
          check { assertThat(it["offenderNo"]).isEqualTo(prisonerNumber) },
          isNull(),
        )
        verify(telemetryClient).trackEvent(
          eq("release-schedule-migration-entity-migrated"),
          check { assertThat(it["offenderNo"]).isEqualTo(prisonerNumber) },
          isNull(),
        )
      }
    }

    // The prisoner may have had their releases moved to another prisoner, so DPS must be told to remove them
    private fun verifyEmptyResyncAndNoMappings() {
      ReleaseScheduleDpsApiMockServer.getRequestBody<ResyncReleasesRequest>(
        putRequestedFor(urlPathEqualTo("/resync/releases/$prisonerNumber")),
      ).apply { assertThat(releases).isEmpty() }
      ReleaseScheduleMappingApiMockServer.getRequestBody<ReleaseDetailsMappingsDto>(
        putRequestedFor(urlPathEqualTo("/mapping/release-schedule/migrate")),
      ).apply {
        assertThat(offenderNo).isEqualTo(prisonerNumber)
        assertThat(bookings).isEmpty()
      }
      verify(telemetryClient).trackEvent(
        eq("release-schedule-migration-entity-migrated"),
        check { assertThat(it["offenderNo"]).isEqualTo(prisonerNumber) },
        isNull(),
      )
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    inner class PrisonerNotFoundInNomis {
      @BeforeAll
      fun setUp() {
        setupMigrationTest()
        releaseNomisApi.stubGetOffenderReleaseDetails(prisonerNumber, status = HttpStatus.NOT_FOUND)
        stubRepairDependencies()
        repairPrisoner().expectStatus().isOk
      }

      @Test
      fun `should resync no releases to DPS and save no mappings`() {
        verifyEmptyResyncAndNoMappings()
      }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    inner class PrisonerWithNoReleases {
      @BeforeAll
      fun setUp() {
        setupMigrationTest()
        releaseNomisApi.stubGetOffenderReleaseDetails(
          prisonerNumber,
          OffenderReleaseResponse(
            offenderNo = prisonerNumber,
            bookings = listOf(booking(bookingId = 12345L, current = null)),
          ),
        )
        stubRepairDependencies()
        repairPrisoner().expectStatus().isOk
      }

      @Test
      fun `should resync no releases to DPS and save no mappings`() {
        verifyEmptyResyncAndNoMappings()
      }
    }

    @Nested
    inner class Security {
      @Test
      fun `access allowed with repair movements role`() {
        releaseNomisApi.stubGetOffenderReleaseDetails(prisonerNumber)
        stubRepairDependencies()
        repairPrisoner(role = "ROLE_PRISONER_FROM_NOMIS__REPAIR_MOVEMENTS__RW").expectStatus().isOk
      }

      @Test
      fun `access forbidden when no role`() {
        webTestClient.put().uri("/migrate/release-schedule/repair/$prisonerNumber")
          .headers(setAuthorisation(roles = listOf()))
          .exchange()
          .expectStatus().isForbidden
      }

      @Test
      fun `access forbidden with wrong role`() {
        repairPrisoner(role = "ROLE_BANANAS").expectStatus().isForbidden
      }

      @Test
      fun `access unauthorised with no auth token`() {
        webTestClient.put().uri("/migrate/release-schedule/repair/$prisonerNumber")
          .exchange()
          .expectStatus().isUnauthorized
      }
    }
  }

  private fun verifyIgnoredTelemetry(prisonerNumber: String) {
    verify(telemetryClient).trackEvent(
      eq("release-schedule-migration-entity-ignored"),
      check {
        assertThat(it["offenderNo"]).isEqualTo(prisonerNumber)
        assertThat(it["migrationId"]).isEqualTo(migrationId)
        assertThat(it["reason"]).isEqualTo("The offender has no release details to migrate")
      },
      isNull(),
    )
  }

  @Nested
  inner class Security {
    @Test
    fun `access forbidden when no role`() {
      webTestClient.post().uri("/migrate/release-schedule")
        .headers(setAuthorisation(roles = listOf()))
        .contentType(MediaType.APPLICATION_JSON)
        .bodyValue(ReleaseScheduleMigrationFilter())
        .exchange()
        .expectStatus().isForbidden
    }

    @Test
    fun `access forbidden with wrong role`() {
      webTestClient.post().uri("/migrate/release-schedule")
        .headers(setAuthorisation(roles = listOf("ROLE_BANANAS")))
        .contentType(MediaType.APPLICATION_JSON)
        .bodyValue(ReleaseScheduleMigrationFilter())
        .exchange()
        .expectStatus().isForbidden
    }

    @Test
    fun `access unauthorised with no auth token`() {
      webTestClient.post().uri("/migrate/release-schedule")
        .contentType(MediaType.APPLICATION_JSON)
        .bodyValue(ReleaseScheduleMigrationFilter())
        .exchange()
        .expectStatus().isUnauthorized
    }
  }

  private fun booking(
    bookingId: Long,
    current: ReleaseDetailsResponse?,
    history: List<ReleaseDetailsHistoryResponse> = listOf(),
    bookingBeginDate: LocalDateTime = LocalDateTime.parse("2026-10-01T09:00:00"),
  ) = BookingReleaseResponse(
    bookingId = bookingId,
    activeBooking = true,
    latestBooking = true,
    bookingBeginDate = bookingBeginDate,
    releaseDetails = current,
    history = history,
  )

  private fun performMigration(prisonerNumber: String? = null): String = webTestClient.post()
    .uri("/migrate/release-schedule")
    .headers(setAuthorisation(roles = listOf("ROLE_PRISONER_FROM_NOMIS__MIGRATION__RW")))
    .contentType(MediaType.APPLICATION_JSON)
    .bodyValue(ReleaseScheduleMigrationFilter(prisonerNumber = prisonerNumber))
    .exchange()
    .expectStatus().isAccepted
    .returnResult<MigrationResult>().responseBody.blockFirst()!!
    .migrationId
    .also {
      waitUntilCompleted()
    }

  private fun waitUntilCompleted() = await atMost Duration.ofSeconds(60) untilAsserted {
    verify(telemetryClient).trackEvent(
      eq("release-schedule-migration-completed"),
      any(),
      isNull(),
    )
  }
}
