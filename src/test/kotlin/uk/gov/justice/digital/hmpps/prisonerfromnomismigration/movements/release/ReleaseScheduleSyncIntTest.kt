package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.movements.release

import com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.putRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo
import org.assertj.core.api.Assertions.assertThat
import org.awaitility.kotlin.await
import org.awaitility.kotlin.untilAsserted
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.kotlin.any
import org.mockito.kotlin.check
import org.mockito.kotlin.eq
import org.mockito.kotlin.isNull
import org.mockito.kotlin.never
import org.mockito.kotlin.reset
import org.mockito.kotlin.verify
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpStatus.NOT_FOUND
import software.amazon.awssdk.services.sqs.SqsAsyncClient
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.integration.sendMessage
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.movements.MovementsIntegrationTestBase
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.movements.release.ReleaseScheduleDpsApiExtension.Companion.dpsReleaseSchedulerServer
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.movements.release.ReleaseScheduleDpsApiMockServer.Companion.referenceId
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.DuplicateErrorContentObject
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.DuplicateMappingErrorResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.releaseschedule.model.SyncReleaseRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.service.RELEASE_SCHEDULES_SYNC_QUEUE_ID
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.wiremock.MappingApiExtension
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.wiremock.NomisApiExtension
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.wiremock.withRequestBodyJsonPath
import uk.gov.justice.hmpps.sqs.HmppsQueue
import uk.gov.justice.hmpps.sqs.countAllMessagesOnQueue
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.UUID

@ExtendWith(ReleaseScheduleDpsApiExtension::class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ReleaseScheduleSyncIntTest(
  @Autowired private val nomisApi: ReleaseScheduleNomisApiMockServer,
  @Autowired private val mappingApi: ReleaseScheduleMappingApiMockServer,
) : MovementsIntegrationTestBase() {
  private val releaseSchedulesQueue by lazy { hmppsQueueService.findByQueueId(RELEASE_SCHEDULES_SYNC_QUEUE_ID) as HmppsQueue }
  private val dlqClient by lazy { releaseSchedulesQueue.sqsDlqClient as SqsAsyncClient }
  private val dlqUrl by lazy { releaseSchedulesQueue.dlqUrl as String }

  private val dpsApi = dpsReleaseSchedulerServer

  override fun getQueues(): List<HmppsQueue> = listOf(releaseSchedulesQueue)

  override fun resetTelemetryClient() {}

  private fun setUpTestClass() {
    NomisApiExtension.resetAndDisableResetBeforeEach()
    MappingApiExtension.resetAndDisableResetBeforeEach()
    ReleaseScheduleDpsApiExtension.resetAndDisableResetBeforeEach()

    reset(telemetryClient)
  }

  @Test
  fun `should publish telemetry for release details deleted event`() {
    setUpTestClass()

    sendMessage(releaseDetailsEvent("OFFENDER_RELEASE_DETAILS-DELETED"))
      .also { waitForAnyProcessingToComplete("releaseschedule-sync-deleted-received") }

    verify(telemetryClient).trackEvent(
      eq("releaseschedule-sync-deleted-received"),
      check {
        assertThat(it["bookingId"]).isEqualTo("12345")
        assertThat(it["offenderNo"]).isEqualTo("A1234BC")
      },
      isNull(),
    )
    assertThat(dlqClient.countAllMessagesOnQueue(dlqUrl).get()).isEqualTo(0)
  }

  @Nested
  @DisplayName("OFFENDER_RELEASE_DETAILS-INSERTED")
  @TestInstance(TestInstance.Lifecycle.PER_CLASS)
  inner class ReleaseDetailsInserted {
    private val dpsId = UUID.randomUUID()
    private val created = LocalDateTime.parse("2026-11-01T10:00:00")
    private val modified = LocalDateTime.parse("2026-11-02T11:30:00")

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    inner class HappyPath {
      @BeforeEach
      fun setUp() {
        setUpTestClass()

        nomisApi.stubGetReleaseDetails(
          bookingId = 12345L,
          response = releaseDetailsResponse(
            bookingId = 12345L,
            audit = releaseDetailsAudit(createDatetime = created, createUsername = "CREATE_USER"),
          ),
        )
        dpsApi.stubSyncRelease(personIdentifier = "A1234BC", response = referenceId(dpsId))
        mappingApi.stubUpsertReleaseDetailsMapping()

        sendMessage(releaseDetailsEvent("OFFENDER_RELEASE_DETAILS-INSERTED"))
          .also { waitForAnyProcessingToComplete("releaseschedule-sync-inserted-success") }
      }

      @Test
      fun `should get NOMIS release details`() {
        NomisApiExtension.nomisApi.verify(getRequestedFor(urlPathEqualTo("/movements/12345/release-details")))
      }

      @Test
      fun `should create DPS release`() {
        ReleaseScheduleDpsApiMockServer.getRequestBody<SyncReleaseRequest>(
          putRequestedFor(urlPathEqualTo("/sync/releases/A1234BC")),
        ).apply {
          assertThat(occurredAt).isEqualTo(created)
          assertThat(syncUser.username).isEqualTo("CREATE_USER")
          assertThat(syncUser.activeCaseloadId).isEqualTo("MDI")
          assertThat(release.dpsId).isNull()
          assertThat(release.legacyBookingId).isEqualTo(12345L)
          assertThat(release.legacySequenceNumber).isNull()
          assertThat(release.releaseDate).isEqualTo(LocalDate.parse("2026-12-25"))
          assertThat(release.reasonCode).isEqualTo("CR")
          assertThat(release.statusCode).isEqualTo("SCH")
          assertThat(release.verified).isTrue
          assertThat(release.comments).isEqualTo("some release comment")
          assertThat(release.approvedReleaseDate).isEqualTo(LocalDate.parse("2026-12-24"))
          assertThat(release.autoReleaseDate).isEqualTo(LocalDate.parse("2026-12-23"))
          assertThat(release.dtoApprovedDate).isEqualTo(LocalDate.parse("2026-12-22"))
          assertThat(release.dtoMidTermDate).isEqualTo(LocalDate.parse("2026-12-21"))
        }
      }

      @Test
      fun `should create mapping`() {
        mappingApi.verify(
          putRequestedFor(urlPathEqualTo("/mapping/release-schedule"))
            .withRequestBodyJsonPath("nomisBookingId", 12345)
            .withRequestBodyJsonPath("dpsId", dpsId)
            .withRequestBodyJsonPath("mappingType", "NOMIS_CREATED"),
        )
      }

      @Test
      fun `should raise telemetry`() {
        verify(telemetryClient).trackEvent(
          eq("releaseschedule-sync-inserted-success"),
          check {
            assertThat(it["offenderNo"]).isEqualTo("A1234BC")
            assertThat(it["bookingId"]).isEqualTo("12345")
            assertThat(it["dpsReleaseId"]).isEqualTo("$dpsId")
          },
          isNull(),
        )
      }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    inner class WhenModifyAuditPresent {
      @BeforeEach
      fun setUp() {
        setUpTestClass()

        nomisApi.stubGetReleaseDetails(
          bookingId = 12345L,
          response = releaseDetailsResponse(
            bookingId = 12345L,
            audit = releaseDetailsAudit(
              createDatetime = created,
              createUsername = "CREATE_USER",
              modifyDatetime = modified,
              modifyUserId = "MODIFY_USER",
            ),
          ),
        )
        dpsApi.stubSyncRelease(personIdentifier = "A1234BC", response = referenceId(dpsId))
        mappingApi.stubUpsertReleaseDetailsMapping()

        sendMessage(releaseDetailsEvent("OFFENDER_RELEASE_DETAILS-INSERTED"))
          .also { waitForAnyProcessingToComplete("releaseschedule-sync-inserted-success") }
      }

      @Test
      fun `should create DPS release with the modify audit`() {
        ReleaseScheduleDpsApiMockServer.getRequestBody<SyncReleaseRequest>(
          putRequestedFor(urlPathEqualTo("/sync/releases/A1234BC")),
        ).apply {
          assertThat(occurredAt).isEqualTo(modified)
          assertThat(syncUser.username).isEqualTo("MODIFY_USER")
        }
      }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    inner class WhenAuditModuleMissing {
      @BeforeEach
      fun setUp() {
        setUpTestClass()

        nomisApi.stubGetReleaseDetails(bookingId = 12345L)
        dpsApi.stubSyncRelease(personIdentifier = "A1234BC", response = referenceId(dpsId))
        mappingApi.stubUpsertReleaseDetailsMapping()

        sendMessage(releaseDetailsEvent("OFFENDER_RELEASE_DETAILS-INSERTED", auditModule = null))
          .also { waitForAnyProcessingToComplete("releaseschedule-sync-inserted-success") }
      }

      @Test
      fun `should create DPS release`() {
        dpsApi.verify(1, putRequestedFor(urlPathEqualTo("/sync/releases/A1234BC")))
      }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    inner class WhenCreatedInDps {
      @ParameterizedTest
      @ValueSource(strings = ["DPS_SYNCHRONISATION", "DPS_SYNCHRONISATION_RELEASE"])
      fun `should ignore event originating in DPS`(auditModule: String) {
        setUpTestClass()

        sendMessage(releaseDetailsEvent("OFFENDER_RELEASE_DETAILS-INSERTED", auditModule))
          .also { waitForAnyProcessingToComplete("releaseschedule-sync-inserted-ignored") }

        NomisApiExtension.nomisApi.verify(0, getRequestedFor(urlPathEqualTo("/movements/12345/release-details")))
        dpsApi.verify(0, putRequestedFor(urlPathEqualTo("/sync/releases/A1234BC")))
        verify(telemetryClient).trackEvent(
          eq("releaseschedule-sync-inserted-ignored"),
          check {
            assertThat(it["offenderNo"]).isEqualTo("A1234BC")
            assertThat(it["bookingId"]).isEqualTo("12345")
          },
          isNull(),
        )
      }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    inner class WhenNomisFails {
      @BeforeEach
      fun setUp() {
        setUpTestClass()

        nomisApi.stubGetReleaseDetails(bookingId = 12345L, status = NOT_FOUND)

        sendMessage(releaseDetailsEvent("OFFENDER_RELEASE_DETAILS-INSERTED"))
          .also { waitForAnyProcessingToComplete("releaseschedule-sync-inserted-error", times = 2) }
      }

      @Test
      fun `should not create DPS release`() {
        dpsApi.verify(0, putRequestedFor(urlPathEqualTo("/sync/releases/A1234BC")))
      }

      @Test
      fun `should send event to DLQ`() {
        await untilAsserted {
          assertThat(dlqClient.countAllMessagesOnQueue(dlqUrl).get()).isEqualTo(1)
        }
      }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    inner class WhenMappingFails {
      @BeforeEach
      fun setUp() {
        setUpTestClass()

        nomisApi.stubGetReleaseDetails(bookingId = 12345L)
        dpsApi.stubSyncRelease(personIdentifier = "A1234BC", response = referenceId(dpsId))
        mappingApi.stubUpsertReleaseDetailsMappingFailureFollowedBySuccess()

        sendMessage(releaseDetailsEvent("OFFENDER_RELEASE_DETAILS-INSERTED"))
          .also { waitForAnyProcessingToComplete("releaseschedule-sync-mapping-retry-created") }
      }

      @Test
      fun `should create DPS release once`() {
        dpsApi.verify(1, putRequestedFor(urlPathEqualTo("/sync/releases/A1234BC")))
      }

      @Test
      fun `should create mapping on the retry`() {
        mappingApi.verify(
          2,
          putRequestedFor(urlPathEqualTo("/mapping/release-schedule"))
            .withRequestBodyJsonPath("nomisBookingId", 12345)
            .withRequestBodyJsonPath("dpsId", dpsId),
        )
      }

      @Test
      fun `should raise success telemetry`() {
        verify(telemetryClient).trackEvent(eq("releaseschedule-sync-inserted-success"), any(), isNull())
      }

      @Test
      fun `should raise mapping retry telemetry`() {
        verify(telemetryClient).trackEvent(
          eq("releaseschedule-sync-mapping-retry-created"),
          check {
            assertThat(it["offenderNo"]).isEqualTo("A1234BC")
            assertThat(it["bookingId"]).isEqualTo("12345")
            assertThat(it["dpsReleaseId"]).isEqualTo("$dpsId")
          },
          isNull(),
        )
      }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    inner class WhenMappingDuplicate {
      private val existingDpsId = UUID.randomUUID()

      @BeforeEach
      fun setUp() {
        setUpTestClass()

        nomisApi.stubGetReleaseDetails(bookingId = 12345L)
        dpsApi.stubSyncRelease(personIdentifier = "A1234BC", response = referenceId(dpsId))
        mappingApi.stubUpsertReleaseDetailsMappingConflict(
          DuplicateMappingErrorResponse(
            moreInfo = DuplicateErrorContentObject(
              existing = releaseDetailsMapping(nomisBookingId = 999L, dpsId = existingDpsId),
              duplicate = releaseDetailsMapping(nomisBookingId = 12345L, dpsId = dpsId),
            ),
            status = DuplicateMappingErrorResponse.Status._409_CONFLICT,
            errorCode = 1409,
            userMessage = "Duplicate mapping",
          ),
        )

        sendMessage(releaseDetailsEvent("OFFENDER_RELEASE_DETAILS-INSERTED"))
          .also { waitForAnyProcessingToComplete("releaseschedule-sync-inserted-duplicate") }
      }

      @Test
      fun `should not retry the mapping`() {
        mappingApi.verify(1, putRequestedFor(urlPathEqualTo("/mapping/release-schedule")))
      }

      @Test
      fun `should raise duplicate telemetry`() {
        verify(telemetryClient).trackEvent(
          eq("releaseschedule-sync-inserted-duplicate"),
          check {
            assertThat(it["offenderNo"]).isEqualTo("A1234BC")
            assertThat(it["bookingId"]).isEqualTo("12345")
            assertThat(it["existingBookingId"]).isEqualTo("999")
            assertThat(it["existingDpsId"]).isEqualTo("$existingDpsId")
            assertThat(it["duplicateBookingId"]).isEqualTo("12345")
            assertThat(it["duplicateDpsId"]).isEqualTo("$dpsId")
          },
          isNull(),
        )
      }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    inner class WhenMappingAlreadyExists {
      @BeforeEach
      fun setUp() {
        setUpTestClass()

        nomisApi.stubGetReleaseDetails(bookingId = 12345L)
        dpsApi.stubSyncRelease(personIdentifier = "A1234BC", response = referenceId(dpsId))
        mappingApi.stubUpsertReleaseDetailsMapping()

        sendMessage(releaseDetailsEvent("OFFENDER_RELEASE_DETAILS-INSERTED"))
          .also { waitForAnyProcessingToComplete("releaseschedule-sync-inserted-success") }
      }

      @Test
      fun `should still create DPS release`() {
        dpsApi.verify(1, putRequestedFor(urlPathEqualTo("/sync/releases/A1234BC")))
      }

      @Test
      fun `should replace the mapping`() {
        mappingApi.verify(
          1,
          putRequestedFor(urlPathEqualTo("/mapping/release-schedule"))
            .withRequestBodyJsonPath("nomisBookingId", 12345)
            .withRequestBodyJsonPath("dpsId", dpsId),
        )
      }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    inner class WhenMappingRetryConflict {
      @BeforeEach
      fun setUp() {
        setUpTestClass()

        nomisApi.stubGetReleaseDetails(bookingId = 12345L)
        dpsApi.stubSyncRelease(personIdentifier = "A1234BC", response = referenceId(dpsId))
        mappingApi.stubUpsertReleaseDetailsMappingFailureFollowedByConflict(
          DuplicateMappingErrorResponse(
            moreInfo = DuplicateErrorContentObject(
              existing = releaseDetailsMapping(nomisBookingId = 999L, dpsId = UUID.randomUUID()),
              duplicate = releaseDetailsMapping(nomisBookingId = 12345L, dpsId = dpsId),
            ),
            status = DuplicateMappingErrorResponse.Status._409_CONFLICT,
            errorCode = 1409,
            userMessage = "Duplicate mapping",
          ),
        )

        sendMessage(releaseDetailsEvent("OFFENDER_RELEASE_DETAILS-INSERTED"))
          .also {
            waitForAnyProcessingToComplete("releaseschedule-sync-inserted-duplicate")
            await untilAsserted {
              assertThat(releaseSchedulesQueue.sqsClient.countAllMessagesOnQueue(releaseSchedulesQueue.queueUrl).get()).isEqualTo(0)
            }
          }
      }

      @Test
      fun `should not raise mapping retry telemetry`() {
        verify(telemetryClient, never()).trackEvent(eq("releaseschedule-sync-mapping-retry-created"), any(), isNull())
      }
    }
  }

  @Nested
  @DisplayName("OFFENDER_RELEASE_DETAILS-UPDATED")
  @TestInstance(TestInstance.Lifecycle.PER_CLASS)
  inner class ReleaseDetailsUpdated {
    private val dpsId = UUID.randomUUID()
    private val modified = LocalDateTime.parse("2026-11-02T11:30:00")

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    inner class WhenUpdated {
      @BeforeEach
      fun setUp() {
        setUpTestClass()

        mappingApi.stubGetReleaseDetailsMapping(nomisBookingId = 12345L, dpsId = dpsId)
        nomisApi.stubGetReleaseDetails(
          bookingId = 12345L,
          response = releaseDetailsResponse(
            bookingId = 12345L,
            audit = releaseDetailsAudit(modifyDatetime = modified, modifyUserId = "MODIFY_USER"),
          ),
        )
        dpsApi.stubSyncRelease(personIdentifier = "A1234BC", response = referenceId(dpsId))

        sendMessage(releaseDetailsEvent("OFFENDER_RELEASE_DETAILS-UPDATED"))
          .also { waitForAnyProcessingToComplete("releaseschedule-sync-updated-success") }
      }

      @Test
      fun `should get NOMIS release details`() {
        NomisApiExtension.nomisApi.verify(getRequestedFor(urlPathEqualTo("/movements/12345/release-details")))
      }

      @Test
      fun `should update DPS release using the mapped id`() {
        ReleaseScheduleDpsApiMockServer.getRequestBody<SyncReleaseRequest>(
          putRequestedFor(urlPathEqualTo("/sync/releases/A1234BC")),
        ).apply {
          assertThat(occurredAt).isEqualTo(modified)
          assertThat(syncUser.username).isEqualTo("MODIFY_USER")
          assertThat(release.dpsId).isEqualTo(dpsId)
          assertThat(release.legacyBookingId).isEqualTo(12345L)
        }
      }

      @Test
      fun `should not write the mapping`() {
        mappingApi.verify(0, putRequestedFor(urlPathEqualTo("/mapping/release-schedule")))
      }

      @Test
      fun `should raise telemetry`() {
        verify(telemetryClient).trackEvent(
          eq("releaseschedule-sync-updated-success"),
          check {
            assertThat(it["offenderNo"]).isEqualTo("A1234BC")
            assertThat(it["bookingId"]).isEqualTo("12345")
            assertThat(it["dpsReleaseId"]).isEqualTo("$dpsId")
          },
          isNull(),
        )
      }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    inner class WhenUpdatedInDps {
      @BeforeEach
      fun setUp() {
        setUpTestClass()

        sendMessage(releaseDetailsEvent("OFFENDER_RELEASE_DETAILS-UPDATED", "DPS_SYNCHRONISATION"))
          .also { waitForAnyProcessingToComplete("releaseschedule-sync-updated-ignored") }
      }

      @Test
      fun `should ignore event originating in DPS`() {
        mappingApi.verify(0, getRequestedFor(urlPathEqualTo("/mapping/release-schedule/nomis-id/12345")))
        NomisApiExtension.nomisApi.verify(0, getRequestedFor(urlPathEqualTo("/movements/12345/release-details")))
        dpsApi.verify(0, putRequestedFor(urlPathEqualTo("/sync/releases/A1234BC")))
        verify(telemetryClient).trackEvent(
          eq("releaseschedule-sync-updated-ignored"),
          check {
            assertThat(it["offenderNo"]).isEqualTo("A1234BC")
            assertThat(it["bookingId"]).isEqualTo("12345")
          },
          isNull(),
        )
      }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    inner class WhenUpdatedWithoutMapping {
      @BeforeEach
      fun setUp() {
        setUpTestClass()

        mappingApi.stubGetReleaseDetailsMapping(nomisBookingId = 12345L, status = NOT_FOUND)

        sendMessage(releaseDetailsEvent("OFFENDER_RELEASE_DETAILS-UPDATED"))
          .also { waitForAnyProcessingToComplete("releaseschedule-sync-updated-error", times = 2) }
      }

      @Test
      fun `should not update DPS release`() {
        dpsApi.verify(0, putRequestedFor(urlPathEqualTo("/sync/releases/A1234BC")))
      }

      @Test
      fun `should send event to DLQ`() {
        await untilAsserted {
          assertThat(dlqClient.countAllMessagesOnQueue(dlqUrl).get()).isEqualTo(1)
        }
      }
    }
  }

  private fun sendMessage(event: String) = releaseSchedulesQueue.sendMessage(event)

  private fun releaseDetailsEvent(eventType: String, auditModule: String? = "OIDADMIS"): String {
    val auditField = auditModule?.let { ",\\\"auditModuleName\\\":\\\"$it\\\"" }.orEmpty()
    return """{
         "Type" : "Notification",
         "MessageId" : "57126174-e2d7-518f-914e-0056a63363b0",
         "TopicArn" : "arn:aws:sns:eu-west-2:754256621582:cloud-platform-Digital-Prison-Services-f221e27fcfcf78f6ab4f4c3cc165eee7",
         "Message" : "{\"eventType\":\"$eventType\",\"eventDatetime\":\"2026-11-11T11:21:42\",\"nomisEventType\":\"$eventType\",\"bookingId\":12345,\"offenderIdDisplay\":\"A1234BC\"$auditField}",
         "Timestamp" : "2026-11-11T11:21:42.998Z",
         "SignatureVersion" : "1",
         "Signature" : "eePe/HtUdMyeFriH6GJe4FAJjYhQFjohJOu0+t8qULvpaw+qsGBfolKYa83fARpGDZJf9ceKd6kYGwF+OVeNViXluqPeUyoWbJ/lOjCs1tvlUuceCLy/7+eGGxkNASKJ1sWdwhO5J5I8WKUq5vfyYgL/Mygae6U71Bc0H9I2uVkw7tUYg0ZQBMSkA8HpuLLAN06qR5ahJnNDDxxoV07KY6E2dy8TheEo2Dhxq8hicl272LxWKMifM9VfR+D1i1eZNXDGsvvHmMCjumpxxYAJmrU+aqUzAU2KnhoZJTfeZT+RV+ZazjPLqX52zwA47ZFcqzCBnmrU6XwuHT4gKJcj1Q==",
         "SigningCertURL" : "https://sns.eu-west-2.amazonaws.com/SimpleNotificationService-6209c161c6221fdf56ec1eb5c821d112.pem",
         "UnsubscribeURL" : "https://sns.eu-west-2.amazonaws.com/?Action=Unsubscribe&SubscriptionArn=arn:aws:sns:eu-west-2:754256621582:cloud-platform-Digital-Prison-Services-f221e27fcfcf78f6ab4f4c3cc165eee7:3b68e1dd-c229-490f-bff9-05bd53595ddc",
         "MessageAttributes" : {
           "publishedAt" : {"Type":"String","Value":"2026-11-11T11:21:42.976312166+00:00"},
           "traceparent" : {"Type":"String","Value":"00-a0103c496069d331bd417cac78f4085c-0158c9f6485e8841-01"},
           "eventType" : {"Type":"String","Value":"$eventType"}
         }
       }
    """.trimMargin()
  }
}
