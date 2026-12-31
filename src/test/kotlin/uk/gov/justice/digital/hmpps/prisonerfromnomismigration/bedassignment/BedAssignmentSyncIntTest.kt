package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.bedassignment

import com.github.tomakehurst.wiremock.client.WireMock.aResponse
import com.github.tomakehurst.wiremock.client.WireMock.equalToJson
import com.github.tomakehurst.wiremock.client.WireMock.get
import com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.jsonResponse
import com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath
import com.github.tomakehurst.wiremock.client.WireMock.not
import com.github.tomakehurst.wiremock.client.WireMock.post
import com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.putRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo
import com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching
import com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED
import org.assertj.core.api.Assertions.assertThat
import org.awaitility.kotlin.await
import org.awaitility.kotlin.matches
import org.awaitility.kotlin.untilCallTo
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.anyMap
import org.mockito.kotlin.check
import org.mockito.kotlin.eq
import org.mockito.kotlin.isNull
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpStatus
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.bedassignment.BedAssignmentDpsApiExtension.Companion.bedAssignmentApi
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.bedassignment.model.NomisBedAssignment
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.integration.countAllMessagesOnDLQQueue
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.integration.sendMessage
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.BedAssignmentMappingDto
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.wiremock.MappingApiExtension
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.wiremock.MappingApiExtension.Companion.mappingApi
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.wiremock.NomisApiExtension.Companion.nomisApi
import uk.gov.justice.hmpps.sqs.HmppsQueue
import uk.gov.justice.hmpps.sqs.countAllMessagesOnQueue
import java.time.LocalDateTime
import java.util.UUID

private const val OFFENDER_NO = "A1234KT"
private const val BOOKING_ID = 123456L
private const val SEQUENCE = 1
private const val DPS_ID = "e52d7268-6e10-41a8-a0b9-2319b32520d6"
private const val OTHER_DPS_ID = "f3f31737-6ee3-4ec5-8a79-0ac110fe50e2"
private const val LOCATION_ID = "abcdef12-1234-5678-9012-abcdef123456"

class BedAssignmentSyncIntTest(
  @Autowired private val nomisMockServer: BedAssignmentNomisApiMockServer,
  @Autowired private val mappingMockServer: BedAssignmentMappingApiMockServer,
) : BedAssignmentIntegrationTestBase() {
  override fun getQueues(): List<HmppsQueue> = listOf(bedAssignmentEventQueue)

  @Nested
  @DisplayName("BED_ASSIGNMENT_HISTORY-INSERTED")
  inner class Inserted {
    private val eventType = "BED_ASSIGNMENT_HISTORY-INSERTED"

    @Nested
    inner class SourceOriginatedEvents {
      @Test
      fun `skips DPS originated events`() {
        send(eventType, "DPS_SYNCHRONISATION")
        waitForAnyProcessingToComplete("bedassignment-synchronisation-created-skipped")
        assertNoDownstreamCalls()
      }

      @Test
      fun `skips events without an audit module`() {
        send(eventType, null)
        waitForAnyProcessingToComplete("bedassignment-synchronisation-created-skipped")
        assertNoDownstreamCalls()
      }
    }

    @Nested
    inner class NewAssignment {
      @Test
      fun `creates one assignment and its mapping`() {
        stubNomisAssignment()
        stubMissingMapping()
        stubDpsCreate()
        mappingMockServer.stubCreateMapping()

        send(eventType)
        waitForAnyProcessingToComplete("bedassignment-synchronisation-created-success")

        nomisApi.verify(getRequestedFor(urlEqualTo(nomisPath())))
        nomisApi.verify(0, getRequestedFor(urlEqualTo("/prisoners/$OFFENDER_NO/bed-assignments")))
        val assignment = BedAssignmentDpsApiExtension.getRequestBody<NomisBedAssignment>(postRequestedFor(urlEqualTo(createPath())))
        with(assignment) {
          assertThat(bookingId).isEqualTo(BOOKING_ID)
          assertThat(sequence).isEqualTo(SEQUENCE)
          assertThat(livingUnitId).isEqualTo(987654)
          assertThat(livingUnitDescription).isEqualTo("A-1-001")
          assertThat(locationId).isEqualTo(UUID.fromString(LOCATION_ID))
          assertThat(assignmentDateTime).isEqualTo(LocalDateTime.parse("2024-01-02T03:04:05"))
          assertThat(assignmentReasonCode).isEqualTo("TRANSFER")
          assertThat(createdBy).isEqualTo("NOMIS.USER")
        }
        val mapping = MappingApiExtension.getRequestBody<BedAssignmentMappingDto>(postRequestedFor(urlEqualTo("/mapping/bed-assignments")))
        with(mapping) {
          assertThat(dpsBedAssignmentId).isEqualTo(DPS_ID)
          assertThat(nomisBookingId).isEqualTo(BOOKING_ID)
          assertThat(nomisSequence).isEqualTo(SEQUENCE)
          assertThat(mappingType).isEqualTo(BedAssignmentMappingDto.MappingType.NOMIS_CREATED)
        }
        mappingApi.verify(1, getRequestedFor(urlEqualTo(mappingPath())))
      }

      @Test
      fun `creates with a missing location mapping`() {
        nomisMockServer.stubGetBedAssignment(BOOKING_ID, SEQUENCE)
        mappingApi.stubFor(get("/mapping/locations/nomis/987654").willReturn(aResponse().withStatus(404)))
        stubMissingMapping()
        stubDpsCreate()
        mappingMockServer.stubCreateMapping()

        send(eventType)
        waitForAnyProcessingToComplete("bedassignment-synchronisation-created-success")

        bedAssignmentApi.verify(
          postRequestedFor(urlEqualTo(createPath()))
            .withRequestBody(equalToJson("""{"livingUnitId":987654}""", true, true))
            .withRequestBody(not(matchingJsonPath("$.locationId"))),
        )
      }
    }

    @Nested
    inner class ExistingOrMissingRows {
      @Nested
      inner class ExistingMapping {
        @Test
        fun `acknowledges a mapped insert without fetching or changing the assignment`() {
          stubExistingMapping()
          nomisMockServer.stubGetBedAssignmentError(BOOKING_ID, SEQUENCE, 404)

          send(eventType)
          waitForAnyProcessingToComplete("bedassignment-synchronisation-created-success")

          verify(telemetryClient).trackEvent(
            eq("bedassignment-synchronisation-created-success"),
            check {
              assertThat(it).containsEntry("dpsBedAssignmentId", DPS_ID)
              assertThat(it).containsEntry("ignored", "mapping-exists")
            },
            isNull(),
          )
          assertThat(bedAssignmentEventQueue.countAllMessagesOnDLQQueue()).isZero()
          mappingApi.verify(1, getRequestedFor(urlEqualTo(mappingPath())))
          mappingApi.verify(0, getRequestedFor(urlEqualTo("/mapping/locations/nomis/987654")))
          nomisApi.verify(0, getRequestedFor(urlEqualTo(nomisPath())))
          bedAssignmentApi.verify(0, putRequestedFor(urlEqualTo(updatePath())))
          bedAssignmentApi.verify(0, postRequestedFor(urlEqualTo(createPath())))
          mappingApi.verify(0, postRequestedFor(urlEqualTo("/mapping/bed-assignments")))
        }

        @Test
        fun `a redelivered insert creates only one assignment and mapping`() {
          stubNomisAssignment()
          stubDpsCreate()
          mappingApi.stubFor(
            get(urlEqualTo(mappingPath())).inScenario("Bed assignment redelivery")
              .whenScenarioStateIs(STARTED)
              .willReturn(aResponse().withStatus(404)),
          )
          mappingApi.stubFor(
            post("/mapping/bed-assignments").inScenario("Bed assignment redelivery")
              .whenScenarioStateIs(STARTED)
              .willReturn(aResponse().withStatus(201))
              .willSetStateTo("Mapping created"),
          )
          mappingApi.stubFor(
            get(urlEqualTo(mappingPath())).inScenario("Bed assignment redelivery")
              .whenScenarioStateIs("Mapping created")
              .willReturn(jsonResponse(bedAssignmentMappingJson(mappingType = "NOMIS_CREATED"), 200)),
          )

          send(eventType)
          waitForAnyProcessingToComplete("bedassignment-synchronisation-created-success")
          send(eventType)
          waitForAnyProcessingToComplete("bedassignment-synchronisation-created-success", times = 2)
          await untilCallTo { bedAssignmentEventClient.countAllMessagesOnQueue(bedAssignmentEventQueueUrl).get() } matches { it == 0 }

          verify(telemetryClient).trackEvent(
            eq("bedassignment-synchronisation-created-success"),
            check {
              assertThat(it).containsEntry("dpsBedAssignmentId", DPS_ID)
              assertThat(it).containsEntry("ignored", "mapping-exists")
            },
            isNull(),
          )
          assertThat(bedAssignmentEventQueue.countAllMessagesOnDLQQueue()).isZero()
          nomisApi.verify(1, getRequestedFor(urlEqualTo(nomisPath())))
          mappingApi.verify(2, getRequestedFor(urlEqualTo(mappingPath())))
          bedAssignmentApi.verify(1, postRequestedFor(urlEqualTo(createPath())))
          bedAssignmentApi.verify(0, putRequestedFor(urlEqualTo(updatePath())))
          mappingApi.verify(1, postRequestedFor(urlEqualTo("/mapping/bed-assignments")))
        }
      }

      @Test
      fun `retries and dead letters a creation whose NOMIS row has disappeared`() {
        stubMissingMapping()
        nomisMockServer.stubGetBedAssignmentError(BOOKING_ID, SEQUENCE, 404)
        send(eventType)
        await untilCallTo { bedAssignmentEventQueue.countAllMessagesOnDLQQueue() } matches { it == 1 }

        verify(telemetryClient, times(2)).trackEvent(eq("bedassignment-synchronisation-created-error"), anyMap(), isNull())
        bedAssignmentApi.verify(0, postRequestedFor(urlEqualTo(createPath())))
        bedAssignmentApi.verify(0, putRequestedFor(urlEqualTo(updatePath())))
        mappingApi.verify(2, getRequestedFor(urlEqualTo(mappingPath())))
      }

      @Nested
      inner class DuplicateDpsAssignment {
        @Test
        fun `creates a mapping using the existing DPS assignment id`() {
          stubNomisAssignment()
          stubMissingMapping()
          bedAssignmentApi.stubCreateConflict(OFFENDER_NO, duplicateBedAssignmentResponse(id = OTHER_DPS_ID))
          mappingMockServer.stubCreateMapping()

          send(eventType)
          waitForAnyProcessingToComplete("bedassignment-synchronisation-created-success")

          bedAssignmentApi.verify(1, postRequestedFor(urlEqualTo(createPath())))
          bedAssignmentApi.verify(0, putRequestedFor(urlEqualTo(updatePath())))
          val mapping = MappingApiExtension.getRequestBody<BedAssignmentMappingDto>(postRequestedFor(urlEqualTo("/mapping/bed-assignments")))
          with(mapping) {
            assertThat(dpsBedAssignmentId).isEqualTo(OTHER_DPS_ID)
            assertThat(nomisBookingId).isEqualTo(BOOKING_ID)
            assertThat(nomisSequence).isEqualTo(SEQUENCE)
            assertThat(mappingType).isEqualTo(BedAssignmentMappingDto.MappingType.NOMIS_CREATED)
          }
        }

        @Test
        fun `retries mapping creation using the existing DPS assignment id`() {
          stubNomisAssignment()
          stubMissingMapping()
          bedAssignmentApi.stubCreateConflict(OFFENDER_NO, duplicateBedAssignmentResponse(id = OTHER_DPS_ID))
          mappingMockServer.stubCreateMappingFailureFollowedBySuccess()

          send(eventType)
          waitForAnyProcessingToComplete("bedassignment-synchronisation-mapping-created-success")

          bedAssignmentApi.verify(1, postRequestedFor(urlEqualTo(createPath())))
          val mappings = MappingApiExtension.getRequestBodies<BedAssignmentMappingDto>(
            postRequestedFor(urlEqualTo("/mapping/bed-assignments")),
          )
          assertThat(mappings).hasSize(2).allSatisfy { assertThat(it.dpsBedAssignmentId).isEqualTo(OTHER_DPS_ID) }
        }

        @Test
        fun `retries an invalid conflict without creating a mapping`() {
          stubNomisAssignment()
          stubMissingMapping()
          bedAssignmentApi.stubCreateConflict(OFFENDER_NO, duplicateBedAssignmentResponse(id = "null"))

          send(eventType)
          await untilCallTo { bedAssignmentEventQueue.countAllMessagesOnDLQQueue() } matches { it == 1 }

          bedAssignmentApi.verify(2, postRequestedFor(urlEqualTo(createPath())))
          mappingApi.verify(0, postRequestedFor(urlEqualTo("/mapping/bed-assignments")))
        }
      }
    }

    @Nested
    inner class MappingRecovery {
      @Test
      fun `retries mapping creation without creating the assignment again`() {
        stubNomisAssignment()
        stubMissingMapping()
        stubDpsCreate()
        mappingMockServer.stubCreateMappingFailureFollowedBySuccess()
        send(eventType)
        waitForAnyProcessingToComplete("bedassignment-synchronisation-mapping-created-success")

        bedAssignmentApi.verify(1, postRequestedFor(urlEqualTo(createPath())))
        mappingApi.verify(1, getRequestedFor(urlEqualTo(mappingPath())))
        mappingApi.verify(2, postRequestedFor(urlEqualTo("/mapping/bed-assignments")))
        verify(telemetryClient).trackEvent(
          eq("bedassignment-synchronisation-created-success"),
          check { assertThat(it).containsEntry("mapping", "initial-failure") },
          isNull(),
        )
      }

      @Test
      fun `dead letters permanent mapping failures without repeating DPS creation`() {
        stubNomisAssignment()
        stubMissingMapping()
        stubDpsCreate()
        mappingMockServer.stubCreateMapping(HttpStatus.INTERNAL_SERVER_ERROR)
        send(eventType)
        await untilCallTo { bedAssignmentEventQueue.countAllMessagesOnDLQQueue() } matches { it == 1 }

        bedAssignmentApi.verify(1, postRequestedFor(urlEqualTo(createPath())))
        verify(telemetryClient, times(2)).trackEvent(eq("bedassignment-synchronisation-mapping-created-failure"), anyMap(), isNull())
      }

      @Test
      fun `rejects conflicting duplicate mappings`() {
        stubNomisAssignment()
        stubMissingMapping()
        stubDpsCreate()
        mappingApi.stubFor(
          post("/mapping/bed-assignments").willReturn(
            jsonResponse(
              """{"status":409,"moreInfo":{"duplicate":${bedAssignmentMappingJson(BOOKING_ID, SEQUENCE, DPS_ID)},"existing":${bedAssignmentMappingJson(BOOKING_ID, SEQUENCE, OTHER_DPS_ID)}}}""",
              409,
            ),
          ),
        )
        send(eventType)
        await untilCallTo { bedAssignmentEventQueue.countAllMessagesOnDLQQueue() } matches { it == 1 }

        bedAssignmentApi.verify(1, postRequestedFor(urlEqualTo(createPath())))
        verify(telemetryClient, times(3)).trackEvent(eq("bedassignment-synchronisation-duplicate"), anyMap(), isNull())
      }

      @Test
      fun `accepts an identical duplicate mapping`() {
        stubNomisAssignment()
        stubMissingMapping()
        stubDpsCreate()
        mappingApi.stubFor(
          post("/mapping/bed-assignments").willReturn(
            jsonResponse(
              """{"status":409,"moreInfo":{"duplicate":${bedAssignmentMappingJson(BOOKING_ID, SEQUENCE, DPS_ID)},"existing":${bedAssignmentMappingJson(BOOKING_ID, SEQUENCE, DPS_ID)}}}""",
              409,
            ),
          ),
        )
        send(eventType)
        waitForAnyProcessingToComplete("bedassignment-synchronisation-created-success")
        verify(telemetryClient).trackEvent(eq("bedassignment-synchronisation-duplicate"), anyMap(), isNull())
        bedAssignmentApi.verify(1, postRequestedFor(urlEqualTo(createPath())))
      }
    }

    @Nested
    inner class Failures {
      @Test
      fun `retries NOMIS failures`() {
        stubMissingMapping()
        nomisMockServer.stubGetBedAssignmentError(BOOKING_ID, SEQUENCE)
        send(eventType)
        await untilCallTo { bedAssignmentEventQueue.countAllMessagesOnDLQQueue() } matches { it == 1 }
        bedAssignmentApi.verify(0, postRequestedFor(urlEqualTo(createPath())))
      }

      @Test
      fun `retries DPS create failures`() {
        stubNomisAssignment()
        stubMissingMapping()
        bedAssignmentApi.stubCreateError(OFFENDER_NO, 400)
        send(eventType)
        await untilCallTo { bedAssignmentEventQueue.countAllMessagesOnDLQQueue() } matches { it == 1 }
        bedAssignmentApi.verify(2, postRequestedFor(urlEqualTo(createPath())))
        mappingApi.verify(0, postRequestedFor(urlEqualTo("/mapping/bed-assignments")))
      }

      @Test
      fun `retries location mapping failures`() {
        nomisMockServer.stubGetBedAssignment(BOOKING_ID, SEQUENCE)
        stubMissingMapping()
        mappingApi.stubFor(get("/mapping/locations/nomis/987654").willReturn(aResponse().withStatus(500)))
        send(eventType)
        await untilCallTo { bedAssignmentEventQueue.countAllMessagesOnDLQQueue() } matches { it == 1 }
        bedAssignmentApi.verify(0, postRequestedFor(urlEqualTo(createPath())))
      }

      @Test
      fun `retries mapping lookup failures before creating DPS assignment`() {
        stubNomisAssignment()
        mappingMockServer.stubGetByNomisId(BOOKING_ID, SEQUENCE, HttpStatus.INTERNAL_SERVER_ERROR)
        send(eventType)
        await untilCallTo { bedAssignmentEventQueue.countAllMessagesOnDLQQueue() } matches { it == 1 }
        bedAssignmentApi.verify(0, postRequestedFor(urlEqualTo(createPath())))
      }

      @Test
      fun `dead letters events missing their required key`() {
        bedAssignmentEventClient.sendMessage(bedAssignmentEventQueueUrl, malformedEvent(eventType, missingBookingId = true))
        bedAssignmentEventClient.sendMessage(bedAssignmentEventQueueUrl, malformedEvent(eventType, missingSequence = true))
        await untilCallTo { bedAssignmentEventQueue.countAllMessagesOnDLQQueue() } matches { it == 2 }
      }
    }
  }

  @Nested
  @DisplayName("BED_ASSIGNMENT_HISTORY-UPDATED")
  inner class Updated {
    private val eventType = "BED_ASSIGNMENT_HISTORY-UPDATED"

    @Nested
    inner class SourceOriginatedEvents {
      @Test
      fun `skips DPS originated events`() {
        send(eventType, "DPS_SYNCHRONISATION")
        waitForAnyProcessingToComplete("bedassignment-synchronisation-updated-skipped")
        assertNoDownstreamCalls()
      }

      @Test
      fun `skips events without audit`() {
        send(eventType, null)
        waitForAnyProcessingToComplete("bedassignment-synchronisation-updated-skipped")
        assertNoDownstreamCalls()
      }
    }

    @Nested
    inner class ExistingAssignment {
      @Test
      fun `updates only the mapped assignment using the current NOMIS row`() {
        stubNomisAssignment()
        stubExistingMapping()
        stubDpsUpdate()
        send(eventType)
        waitForAnyProcessingToComplete("bedassignment-synchronisation-updated-success")

        nomisApi.verify(getRequestedFor(urlEqualTo(nomisPath())))
        val assignment = BedAssignmentDpsApiExtension.getRequestBody<NomisBedAssignment>(putRequestedFor(urlEqualTo(updatePath())))
        with(assignment) {
          assertThat(bookingId).isEqualTo(BOOKING_ID)
          assertThat(sequence).isEqualTo(SEQUENCE)
          assertThat(locationId).isEqualTo(UUID.fromString(LOCATION_ID))
          assertThat(createdBy).isEqualTo("NOMIS.USER")
        }
        mappingApi.verify(0, postRequestedFor(urlEqualTo("/mapping/bed-assignments")))
      }
    }

    @Nested
    inner class MissingOrFailingDependencies {
      @Test
      fun `retries a missing mapping rather than creating an unrelated assignment`() {
        stubNomisAssignment()
        stubMissingMapping()
        send(eventType)
        await untilCallTo { bedAssignmentEventQueue.countAllMessagesOnDLQQueue() } matches { it == 1 }
        bedAssignmentApi.verify(0, putRequestedFor(urlEqualTo(updatePath())))
        bedAssignmentApi.verify(0, postRequestedFor(urlEqualTo(createPath())))
      }

      @Test
      fun `retries a missing NOMIS assignment`() {
        nomisMockServer.stubGetBedAssignmentError(BOOKING_ID, SEQUENCE, 404)
        send(eventType)
        await untilCallTo { bedAssignmentEventQueue.countAllMessagesOnDLQQueue() } matches { it == 1 }
        bedAssignmentApi.verify(0, putRequestedFor(urlEqualTo(updatePath())))
      }

      @Test
      fun `retries a failed DPS update`() {
        stubNomisAssignment()
        stubExistingMapping()
        bedAssignmentApi.stubUpdateError(OFFENDER_NO, UUID.fromString(DPS_ID), 500)
        send(eventType)
        await untilCallTo { bedAssignmentEventQueue.countAllMessagesOnDLQQueue() } matches { it == 1 }
        bedAssignmentApi.verify(2, putRequestedFor(urlEqualTo(updatePath())))
      }

      @Test
      fun `retries mapping lookup failures`() {
        stubNomisAssignment()
        mappingMockServer.stubGetByNomisId(BOOKING_ID, SEQUENCE, HttpStatus.INTERNAL_SERVER_ERROR)
        send(eventType)
        await untilCallTo { bedAssignmentEventQueue.countAllMessagesOnDLQQueue() } matches { it == 1 }
        bedAssignmentApi.verify(0, putRequestedFor(urlEqualTo(updatePath())))
      }

      @Test
      fun `retries location lookup failures`() {
        nomisMockServer.stubGetBedAssignment(BOOKING_ID, SEQUENCE)
        stubExistingMapping()
        mappingApi.stubFor(get("/mapping/locations/nomis/987654").willReturn(aResponse().withStatus(500)))
        send(eventType)
        await untilCallTo { bedAssignmentEventQueue.countAllMessagesOnDLQQueue() } matches { it == 1 }
        bedAssignmentApi.verify(0, putRequestedFor(urlEqualTo(updatePath())))
      }

      @Test
      fun `dead letters events missing their required key`() {
        bedAssignmentEventClient.sendMessage(bedAssignmentEventQueueUrl, malformedEvent(eventType, missingBookingId = true))
        bedAssignmentEventClient.sendMessage(bedAssignmentEventQueueUrl, malformedEvent(eventType, missingSequence = true))
        await untilCallTo { bedAssignmentEventQueue.countAllMessagesOnDLQQueue() } matches { it == 2 }
      }
    }
  }

  @Nested
  @DisplayName("BED_ASSIGNMENT_HISTORY-DELETED")
  inner class Deleted {
    private val eventType = "BED_ASSIGNMENT_HISTORY-DELETED"

    @Nested
    inner class SourceOriginatedEvents {
      @Test
      fun `skips DPS originated events`() {
        send(eventType, "DPS_SYNCHRONISATION")
        waitForAnyProcessingToComplete("bedassignment-synchronisation-deleted-skipped")
        assertNoDownstreamCalls()
      }

      @Test
      fun `skips events without audit`() {
        send(eventType, null)
        waitForAnyProcessingToComplete("bedassignment-synchronisation-deleted-skipped")
        assertNoDownstreamCalls()
      }
    }

    @Nested
    inner class NotImplemented {
      @Test
      fun `does not acknowledge unimplemented deletions`() {
        send(eventType)
        await untilCallTo { bedAssignmentEventQueue.countAllMessagesOnDLQQueue() } matches { it == 1 }
        assertNoDownstreamCalls()
      }
    }
  }

  private fun send(eventType: String, auditModuleName: String? = "OIDSTUFF") {
    bedAssignmentEventClient.sendMessage(bedAssignmentEventQueueUrl, bedAssignmentEvent(eventType, auditModuleName))
  }

  private fun stubNomisAssignment() {
    nomisMockServer.stubGetBedAssignment(BOOKING_ID, SEQUENCE)
    mappingApi.stubFor(
      get("/mapping/locations/nomis/987654")
        .willReturn(jsonResponse("""{"dpsLocationId":"$LOCATION_ID","nomisLocationId":987654,"mappingType":"MIGRATED"}""", 200)),
    )
  }

  private fun stubMissingMapping() = mappingMockServer.stubGetByNomisId(BOOKING_ID, SEQUENCE, HttpStatus.NOT_FOUND)
  private fun stubExistingMapping() = mappingMockServer.stubGetByNomisId(BOOKING_ID, SEQUENCE, bedAssignmentMappingJson())
  private fun stubDpsCreate() = bedAssignmentApi.stubCreate(OFFENDER_NO, """{"id":"$DPS_ID","bookingId":$BOOKING_ID,"sequence":$SEQUENCE}""")
  private fun stubDpsUpdate() = bedAssignmentApi.stubUpdate(OFFENDER_NO, UUID.fromString(DPS_ID))
  private fun assertNoDownstreamCalls() {
    nomisApi.verify(0, getRequestedFor(urlPathMatching("/prisoners/.*")))
    bedAssignmentApi.verify(0, postRequestedFor(urlPathMatching("/nomis-sync/bed-assignments/.*")))
    bedAssignmentApi.verify(0, putRequestedFor(urlPathMatching("/nomis-sync/bed-assignments/.*")))
  }
}

private fun nomisPath() = "/prisoners/booking-id/$BOOKING_ID/bed-assignments/$SEQUENCE"
private fun mappingPath() = "/mapping/bed-assignments/booking-id/$BOOKING_ID/sequence/$SEQUENCE"
private fun createPath() = "/nomis-sync/bed-assignments/sync/$OFFENDER_NO/assignment"
private fun updatePath() = "${createPath()}/$DPS_ID"

private fun bedAssignmentEvent(eventType: String, auditModuleName: String?) = """
{
  "MessageId":"ae06c49e-1f41-4b9f-b2f2-dcca610d02cd",
  "Type":"Notification",
  "Timestamp":"2019-10-21T14:01:18.500Z",
  "Message":"{\"eventType\":\"$eventType\",\"eventDatetime\":\"2024-07-10T15:00:25.489964\",\"bookingId\":$BOOKING_ID,\"offenderIdDisplay\":\"$OFFENDER_NO\",\"bedAssignmentSeq\":$SEQUENCE${auditModuleName?.let { ",\\\"auditModuleName\\\":\\\"$it\\\"" } ?: ""}}",
  "TopicArn":"arn:aws:sns:eu-west-1:000000000000:offender_events",
  "MessageAttributes":{"eventType":{"Type":"String","Value":"$eventType"}}
}
""".trimIndent()

private fun malformedEvent(eventType: String, missingBookingId: Boolean = false, missingSequence: Boolean = false) = """
{
  "MessageId":"ae06c49e-1f41-4b9f-b2f2-dcca610d02cd",
  "Type":"Notification",
  "Message":"{\"eventType\":\"$eventType\",\"eventDatetime\":\"2024-07-10T15:00:25.489964\",\"offenderIdDisplay\":\"$OFFENDER_NO\"${if (missingBookingId) "" else ",\\\"bookingId\\\":$BOOKING_ID"}${if (missingSequence) "" else ",\\\"bedAssignmentSeq\\\":$SEQUENCE"}}",
  "MessageAttributes":{"eventType":{"Type":"String","Value":"$eventType"}}
}
""".trimIndent()
