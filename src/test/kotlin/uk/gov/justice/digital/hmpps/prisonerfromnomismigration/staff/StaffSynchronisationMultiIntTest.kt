package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.staff

import com.github.tomakehurst.wiremock.client.WireMock.aResponse
import com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.put
import com.github.tomakehurst.wiremock.client.WireMock.putRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo
import kotlinx.coroutines.runBlocking
import org.assertj.core.api.Assertions.assertThat
import org.awaitility.kotlin.atLeast
import org.awaitility.kotlin.await
import org.awaitility.kotlin.matches
import org.awaitility.kotlin.untilAsserted
import org.awaitility.kotlin.untilCallTo
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mockingDetails
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.context.TestPropertySource
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.integration.countAllMessagesOnDLQQueue
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.integration.sendMessage
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.staff.StaffDpsApiExtension.Companion.dpsStaffServer
import java.time.Duration

@TestPropertySource(properties = ["staff.synchronisation.forwardingDelaySeconds=1"])
class StaffSynchronisationMultiIntTest(
  @Autowired private val nomisApiMock: StaffNomisApiMockServer,
) : StaffIntegrationTestBase() {

  private val dpsApiMock = dpsStaffServer
  private val nomisStaffId = 1234L
  private val username = "JOHNSMITH_ADM"
  private val caseloadId = "ASI"

  private fun sendEventsForSameStaffMember() {
    staffOffenderEventsQueue.sendMessage(staffEvent(eventType = "STAFF_MEMBERS-UPDATED", staffId = nomisStaffId))
    staffOffenderEventsQueue.sendMessage(staffUserAccountEvent(eventType = "STAFF_USER_ACCOUNTS-UPDATED", staffId = nomisStaffId, username = username))
    staffOffenderEventsQueue.sendMessage(userAccessibleCaseloadEvent(eventType = "USER_ACCESSIBLE_CASELOADS-INSERTED", staffId = nomisStaffId, username = username, caseloadId = caseloadId))
    staffOffenderEventsQueue.sendMessage(userCaseloadRoleEvent(eventType = "USER_CASELOAD_ROLES-INSERTED", staffId = nomisStaffId, username = username, caseloadId = caseloadId, roleId = 1))
  }

  private val eventNamesForSameStaffMember = listOf(
    "staff-synchronisation-updated",
    "staffuseraccount-synchronisation-updated",
    "useraccessiblecaseload-synchronisation-created",
    "usercaseloadrole-synchronisation-created",
  )

  private fun trackedEventNames(): List<String> = mockingDetails(telemetryClient).invocations
    .filter { it.method.name == "trackEvent" }
    .map { it.arguments[0] as String }

  private fun waitForTrackedEvents(suffix: String, count: Int) {
    await untilAsserted {
      assertThat(trackedEventNames().filter { name -> eventNamesForSameStaffMember.any { name == "$it-$suffix" } }).hasSize(count)
    }
  }

  private fun verifyStaffIdRemovedFromBuffer(staffId: Long = nomisStaffId) {
    await untilAsserted {
      assertThat(runBlocking { staffIdBufferRepository.existsById(staffId) }).isFalse
    }
  }

  @Nested
  @DisplayName("When multiple events are received for the same staff member")
  inner class MultipleEventsSameStaff {

    @Nested
    @DisplayName("When the events originate in DPS")
    inner class WhenCreatedInDps {
      @BeforeEach
      fun setUp() {
        staffOffenderEventsQueue.sendMessage(staffEvent(eventType = "STAFF_MEMBERS-UPDATED", staffId = nomisStaffId, auditModuleName = "DPS_SYNCHRONISATION"))
        staffOffenderEventsQueue.sendMessage(staffUserAccountEvent(eventType = "STAFF_USER_ACCOUNTS-UPDATED", staffId = nomisStaffId, username = username, auditModuleName = "DPS_SYNCHRONISATION"))
        waitForAnyProcessingToComplete("staff-synchronisation-updated-skipped", "staffuseraccount-synchronisation-updated-skipped")
      }

      @Test
      fun `will not buffer the staff id or synchronise the staff member`() {
        assertThat(runBlocking { staffIdBufferRepository.existsById(nomisStaffId) }).isFalse
        nomisApiMock.verify(0, getRequestedFor(urlPathEqualTo("/staff/id/$nomisStaffId")))
        dpsApiMock.verify(0, putRequestedFor(urlPathEqualTo("/sync/user/$nomisStaffId")))
      }
    }

    @Nested
    @DisplayName("When the events originate in NOMIS")
    inner class WhenCreatedInNomis {

      @Nested
      inner class HappyPath {
        @BeforeEach
        fun setUp() {
          nomisApiMock.stubGetStaffDetailsById()
          dpsApiMock.stubUpdateStaff()
          sendEventsForSameStaffMember()
        }

        @Test
        fun `will only synchronise the staff member once and remove the staff id from the buffer`() {
          await atLeast Duration.ofSeconds(1) untilAsserted {
            dpsApiMock.verify(1, putRequestedFor(urlPathEqualTo("/sync/user/$nomisStaffId")))
          }
          nomisApiMock.verify(1, getRequestedFor(urlPathEqualTo("/staff/id/$nomisStaffId")))
          verifyStaffIdRemovedFromBuffer()
        }

        @Test
        fun `will track success for one event and ignored for the others`() {
          waitForTrackedEvents("success", 1)
          waitForTrackedEvents("ignored", 3)
          eventNamesForSameStaffMember.forEach { name ->
            assertThat(trackedEventNames().count { it == "$name-success" || it == "$name-ignored" }).isEqualTo(1)
          }
        }
      }

      @Nested
      @DisplayName("When an event is received after the buffered sync has completed")
      inner class EventAfterSync {
        @BeforeEach
        fun setUp() {
          nomisApiMock.stubGetStaffDetailsById()
          dpsApiMock.stubUpdateStaff()
          sendEventsForSameStaffMember()
          waitForTrackedEvents("success", 1)
          verifyStaffIdRemovedFromBuffer()

          staffOffenderEventsQueue.sendMessage(staffUserAccountEvent(eventType = "STAFF_USER_ACCOUNTS-LOCKED", staffId = nomisStaffId, username = username))
          waitForAnyProcessingToComplete("staffuseraccount-synchronisation-locked-success")
        }

        @Test
        fun `will synchronise the staff member again`() {
          dpsApiMock.verify(2, putRequestedFor(urlPathEqualTo("/sync/user/$nomisStaffId")))
          verifyStaffIdRemovedFromBuffer()
        }
      }

      @Nested
      @DisplayName("When the DPS sync fails")
      inner class DpsSyncFailure {
        @BeforeEach
        fun setUp() {
          nomisApiMock.stubGetStaffDetailsById()
          dpsApiMock.stubFor(put("/sync/user/$nomisStaffId").willReturn(aResponse().withStatus(500)))
          sendEventsForSameStaffMember()
          await untilCallTo { staffOffenderEventsQueue.countAllMessagesOnDLQQueue() } matches { it == 1 }
        }

        @Test
        fun `will put a single sync message on the DLQ and remove the staff id from the buffer`() {
          dpsApiMock.verify(1, putRequestedFor(urlPathEqualTo("/sync/user/$nomisStaffId")))
          verifyStaffIdRemovedFromBuffer()
          waitForTrackedEvents("error", 1)
          waitForTrackedEvents("ignored", 3)
        }
      }
    }
  }

  @Nested
  @DisplayName("When events are received for different staff members")
  inner class MultipleEventsDifferentStaff {
    private val otherStaffId = 5678L

    @BeforeEach
    fun setUp() {
      nomisApiMock.stubGetStaffDetailsById(nomisStaffId)
      nomisApiMock.stubGetStaffDetailsById(otherStaffId)
      dpsApiMock.stubUpdateStaff(nomisStaffId)
      dpsApiMock.stubUpdateStaff(otherStaffId)

      staffOffenderEventsQueue.sendMessage(staffEvent(eventType = "STAFF_MEMBERS-UPDATED", staffId = nomisStaffId))
      staffOffenderEventsQueue.sendMessage(staffEvent(eventType = "STAFF_MEMBERS-UPDATED", staffId = otherStaffId))
      waitForAnyProcessingToComplete("staff-synchronisation-updated-success", times = 2)
    }

    @Test
    fun `will synchronise each staff member once`() {
      dpsApiMock.verify(1, putRequestedFor(urlPathEqualTo("/sync/user/$nomisStaffId")))
      dpsApiMock.verify(1, putRequestedFor(urlPathEqualTo("/sync/user/$otherStaffId")))
      verifyStaffIdRemovedFromBuffer(nomisStaffId)
      verifyStaffIdRemovedFromBuffer(otherStaffId)
    }
  }
}
