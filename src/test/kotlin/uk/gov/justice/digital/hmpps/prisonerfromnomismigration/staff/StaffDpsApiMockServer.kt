package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.staff

import com.github.tomakehurst.wiremock.WireMockServer
import com.github.tomakehurst.wiremock.client.WireMock.aResponse
import com.github.tomakehurst.wiremock.client.WireMock.delete
import com.github.tomakehurst.wiremock.client.WireMock.get
import com.github.tomakehurst.wiremock.client.WireMock.post
import com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.put
import com.github.tomakehurst.wiremock.client.WireMock.putRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo
import com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching
import com.github.tomakehurst.wiremock.matching.RequestPatternBuilder
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.extension.AfterAllCallback
import org.junit.jupiter.api.extension.BeforeAllCallback
import org.junit.jupiter.api.extension.BeforeEachCallback
import org.junit.jupiter.api.extension.ExtensionContext
import org.springframework.test.context.junit.jupiter.SpringExtension
import tools.jackson.databind.json.JsonMapper
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.staff.StaffDpsApiExtension.Companion.jsonMapper
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.staff.model.NomisUserAccount
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.staff.model.NomisUserCaseload
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.staff.model.NomisUserCaseloadAdministrator
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.staff.model.NomisUserCaseloadMember
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.staff.model.NomisUserEmail
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.staff.model.NomisUserRole
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.staff.model.PrisonUserMigrationRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.staff.model.PrisonUserMigrationResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.staff.model.PrisonUserSyncRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.staff.model.PrisonUserSyncResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.wiremock.getRequestBodies
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.wiremock.getRequestBody
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.UUID

class StaffDpsApiExtension :
  BeforeAllCallback,
  AfterAllCallback,
  BeforeEachCallback {
  companion object {
    private var enableResetBeforeEach = true

    @JvmField
    val dpsStaffServer = StaffDpsApiMockServer()
    lateinit var jsonMapper: JsonMapper

    @Suppress("unused")
    inline fun <reified T> getRequestBody(pattern: RequestPatternBuilder): T = dpsStaffServer.getRequestBody(pattern, jsonMapper)
    inline fun <reified T> getRequestBodies(pattern: RequestPatternBuilder): List<T> = dpsStaffServer.getRequestBodies(pattern, jsonMapper)

    fun resetAndDisableResetBeforeEach() {
      enableResetBeforeEach = false
      dpsStaffServer.resetAll()
    }
  }

  override fun beforeAll(context: ExtensionContext) {
    dpsStaffServer.start()
    jsonMapper = (SpringExtension.getApplicationContext(context).getBean("jacksonJsonMapper") as JsonMapper)
  }

  override fun beforeEach(context: ExtensionContext) {
    if (enableResetBeforeEach) dpsStaffServer.resetAll()
  }

  override fun afterAll(context: ExtensionContext) {
    dpsStaffServer.stop()
    enableResetBeforeEach = true
  }
}

class StaffDpsApiMockServer : WireMockServer(WIREMOCK_PORT) {
  companion object {
    const val WIREMOCK_PORT = 8089

    fun migrateStaff() = PrisonUserMigrationRequest(
      legacyStaffId = 1234,
      firstName = "John",
      lastName = "Smith",
      status = PrisonUserMigrationRequest.Status.ACTIVE,
      emails = listOf(
        NomisUserEmail(
          email = "john.smith@justice.gov.uk",
          createdTimestamp = LocalDateTime.parse("2020-12-04T10:42:43"),
          createdBy = "JIM_BEAM",
          modifiedTimestamp = LocalDateTime.parse("2021-09-12T10:42:43"),
          modifiedBy = "FRED_BROWN",
        ),
      ),
      accounts = listOf(
        NomisUserAccount(
          username = "JOHNSMITH_ADM",
          accountType = NomisUserAccount.AccountType.ADMIN,
          accountStatus = NomisUserAccount.AccountStatus.OPEN,
          activeCaseloadId = "MDI",
          caseloads = listOf(
            NomisUserCaseload(
              caseloadId = "MDI",
              createdTimestamp = LocalDateTime.parse("2020-12-04T10:42:43"),
              createdBy = "JIM_BEAM4",
            ),
            NomisUserCaseload(
              caseloadId = "NWEB",
              createdTimestamp = LocalDateTime.parse("2020-12-04T10:42:43"),
              createdBy = "JIM_BEAM4",
            ),
          ),
          roles = listOf(
            NomisUserRole(
              roleCode = "DPS_CODE_1",
              createdTimestamp = LocalDateTime.parse("2020-12-04T10:42:43"),
              createdBy = "JIM_BEAM3",
            ),
            NomisUserRole(
              roleCode = "DPS_CODE_2",
              createdTimestamp = LocalDateTime.parse("2020-12-04T10:42:43"),
              createdBy = "JIM_BEAM3",
            ),
          ),
          administrationCaseloads = listOf(
            NomisUserCaseloadAdministrator(
              caseloadId = "MDI",
              active = true,
              expiryDate = LocalDate.parse("2028-12-04"),
              createdTimestamp = LocalDateTime.parse("2020-12-04T10:42:43"),
              createdBy = "JIM_BEAM6",
              modifiedTimestamp = LocalDateTime.parse("2020-12-05T10:42:43"),
              modifiedBy = "FREDDY_SMITH",
            ),
          ),
          memberCaseloads = listOf(
            NomisUserCaseloadMember(
              caseloadId = "MDI",
              active = true,
              startDate = LocalDate.parse("2020-12-04"),
              expiryDate = LocalDate.parse("2028-12-04"),
              createdTimestamp = LocalDateTime.parse("2020-12-04T10:42:43"),
              createdBy = "JIM_BEAM5",
              modifiedTimestamp = LocalDateTime.parse("2020-12-05T10:42:43"),
              modifiedBy = "FREDDY_SMITH",
            ),
          ),

          lastLoggedIn = LocalDateTime.parse("2026-03-17T12:30:00"),

          createdTimestamp = LocalDateTime.parse("2020-12-04T10:42:43"),
          createdBy = "JIM_BEAM2",
          modifiedTimestamp = LocalDateTime.parse("2020-12-04T10:42:43"),
          modifiedBy = "FRED_BROWN2",
        ),
      ),
      createdTimestamp = LocalDateTime.parse("2020-12-04T10:42:43"),
      createdBy = "JIM_BEAM",
      modifiedTimestamp = LocalDateTime.parse("2021-09-12T10:42:43"),
      modifiedBy = "FRED_BROWN",
    )

    fun syncStaff() = PrisonUserSyncRequest(
      firstName = "John",
      lastName = "Smith",
      status = PrisonUserSyncRequest.Status.ACTIVE,
      emails = listOf(
        NomisUserEmail(
          email = "john.smith@justice.gov.uk",
          createdTimestamp = LocalDateTime.parse("2020-12-04T10:42:43"),
          createdBy = "JIM_BEAM",
          modifiedTimestamp = LocalDateTime.parse("2021-09-12T10:42:43"),
          modifiedBy = "FRED_BROWN",
        ),
      ),
      accounts = listOf(
        NomisUserAccount(
          username = "JOHNSMITH_ADM",
          accountType = NomisUserAccount.AccountType.ADMIN,
          accountStatus = NomisUserAccount.AccountStatus.OPEN,
          activeCaseloadId = "MDI",
          caseloads = listOf(
            NomisUserCaseload(
              caseloadId = "MDI",
              createdTimestamp = LocalDateTime.parse("2020-12-04T10:42:43"),
              createdBy = "JIM_BEAM4",
            ),
            NomisUserCaseload(
              caseloadId = "NWEB",
              createdTimestamp = LocalDateTime.parse("2020-12-04T10:42:43"),
              createdBy = "JIM_BEAM4",
            ),
          ),
          roles = listOf(
            NomisUserRole(
              roleCode = "DPS_CODE_1",
              createdTimestamp = LocalDateTime.parse("2020-12-04T10:42:43"),
              createdBy = "JIM_BEAM3",
            ),
            NomisUserRole(
              roleCode = "DPS_CODE_2",
              createdTimestamp = LocalDateTime.parse("2020-12-04T10:42:43"),
              createdBy = "JIM_BEAM3",
            ),
          ),
          administrationCaseloads = listOf(
            NomisUserCaseloadAdministrator(
              caseloadId = "MDI",
              active = true,
              expiryDate = LocalDate.parse("2028-12-04"),
              createdTimestamp = LocalDateTime.parse("2020-12-04T10:42:43"),
              createdBy = "JIM_BEAM6",
              modifiedTimestamp = LocalDateTime.parse("2020-12-05T10:42:43"),
              modifiedBy = "FREDDY_SMITH",
            ),
          ),
          memberCaseloads = listOf(
            NomisUserCaseloadMember(
              caseloadId = "MDI",
              active = true,
              startDate = LocalDate.parse("2020-12-04"),
              expiryDate = LocalDate.parse("2028-12-04"),
              createdTimestamp = LocalDateTime.parse("2020-12-04T10:42:43"),
              createdBy = "JIM_BEAM5",
              modifiedTimestamp = LocalDateTime.parse("2020-12-05T10:42:43"),
              modifiedBy = "FREDDY_SMITH",
            ),
          ),

          lastLoggedIn = LocalDateTime.parse("2026-03-17T12:30:00"),

          createdTimestamp = LocalDateTime.parse("2020-12-04T10:42:43"),
          createdBy = "JIM_BEAM2",
          modifiedTimestamp = LocalDateTime.parse("2020-12-04T10:42:43"),
          modifiedBy = "FRED_BROWN2",
        ),
      ),
      createdTimestamp = LocalDateTime.parse("2020-12-04T10:42:43"),
      createdBy = "JIM_BEAM",
      modifiedTimestamp = LocalDateTime.parse("2021-09-12T10:42:43"),
      modifiedBy = "FRED_BROWN",
    )

    fun verifyUserMigrateRequest(staffId: Long = 1234) {
      val request: PrisonUserMigrationRequest = StaffDpsApiExtension.getRequestBody(
        postRequestedFor(urlPathEqualTo("/migrate/user")),
      )
      with(request) {
        assertThat(legacyStaffId).isEqualTo(staffId)
        assertThat(status).isEqualTo(PrisonUserMigrationRequest.Status.ACTIVE)
        verifyUserDetails(firstName, lastName, createdTimestamp, createdBy, modifiedTimestamp, modifiedBy)
        verifyUserEmails(emails)
        verifyUserAccounts(accounts)
      }
    }

    fun verifyUserSyncRequest(staffId: Long = 1234) {
      val request: PrisonUserSyncRequest = StaffDpsApiExtension.getRequestBody(
        putRequestedFor(urlPathEqualTo("/sync/user/$staffId")),
      )
      with(request) {
        assertThat(status).isEqualTo(PrisonUserSyncRequest.Status.ACTIVE)
        verifyUserDetails(firstName, lastName, createdTimestamp, createdBy, modifiedTimestamp, modifiedBy)
        verifyUserEmails(emails)
        verifyUserAccounts(accounts)
      }
    }

    private fun verifyUserDetails(
      firstName: String,
      lastName: String,
      createdTimestamp: LocalDateTime?,
      createdBy: String?,
      modifiedTimestamp: LocalDateTime?,
      modifiedBy: String?,
    ) {
      assertThat(firstName).isEqualTo("JOHN")
      assertThat(lastName).isEqualTo("SMITH")
      assertThat(createdTimestamp).isEqualTo(LocalDateTime.parse("2016-08-01T10:55:00"))
      assertThat(createdBy).isEqualTo("KOFEADDY")
      assertThat(modifiedTimestamp).isEqualTo(LocalDateTime.parse("2017-08-01T10:55:00"))
      assertThat(modifiedBy).isEqualTo("KOFE_MOD")
    }

    private fun verifyUserEmails(emails: List<NomisUserEmail>) {
      assertThat(emails.size).isEqualTo(1)
      with(emails[0]) {
        assertThat(email).isEqualTo("john.smith@justice.gov.uk")
        assertThat(createdTimestamp).isEqualTo(LocalDateTime.parse("2016-08-01T10:55:00"))
        assertThat(createdBy).isEqualTo("KOFEADDY")
        assertThat(modifiedTimestamp).isEqualTo(LocalDateTime.parse("2017-08-01T10:55:00"))
        assertThat(modifiedBy).isEqualTo("KOFE_MOD")
      }
    }

    private fun verifyUserAccounts(accounts: List<NomisUserAccount>) {
      assertThat(accounts.size).isEqualTo(1)
      with(accounts[0]) {
        assertThat(username).isEqualTo("JOHNSMITH_ADM")
        assertThat(accountType).isEqualTo(NomisUserAccount.AccountType.ADMIN)
        assertThat(accountStatus).isEqualTo(NomisUserAccount.AccountStatus.OPEN)
        assertThat(lastLoggedIn).isEqualTo(LocalDateTime.parse("2026-03-17T12:30:00"))
        assertThat(activeCaseloadId).isEqualTo("MDI")
        assertThat(createdTimestamp).isEqualTo(LocalDateTime.parse("2016-08-01T10:55:00"))
        assertThat(createdBy).isEqualTo("KOFEADDY")
        assertThat(modifiedTimestamp).isEqualTo(LocalDateTime.parse("2017-08-01T10:55:00"))
        assertThat(modifiedBy).isEqualTo("KOFE_MOD")

        assertThat(roles.size).isEqualTo(2)
        with(roles[0]) {
          assertThat(username).isEqualTo("JOHNSMITH_ADM")
          assertThat(roleCode).isEqualTo("DPS_CODE_1")
          assertThat(createdTimestamp).isEqualTo(LocalDateTime.parse("2016-08-01T10:55:00"))
          assertThat(createdBy).isEqualTo("KOFEADDY")
        }
        with(roles[1]) {
          assertThat(username).isEqualTo("JOHNSMITH_ADM")
          assertThat(roleCode).isEqualTo("DPS_CODE_2")
          assertThat(createdTimestamp).isEqualTo(LocalDateTime.parse("2016-08-01T10:55:00"))
          assertThat(createdBy).isEqualTo("KOFEADDY")
        }

        assertThat(caseloads.size).isEqualTo(3)
        with(caseloads[0]) {
          assertThat(username).isEqualTo("JOHNSMITH_ADM")
          assertThat(caseloadId).isEqualTo("LEI")
          assertThat(createdTimestamp).isEqualTo(LocalDateTime.parse("2016-08-01T10:55:00"))
          assertThat(createdBy).isEqualTo("KOFEADDY")
        }
        with(caseloads[1]) {
          assertThat(username).isEqualTo("JOHNSMITH_ADM")
          assertThat(caseloadId).isEqualTo("MDI")
          assertThat(createdTimestamp).isEqualTo(LocalDateTime.parse("2016-08-01T10:55:00"))
          assertThat(createdBy).isEqualTo("KOFEADDY")
        }
        with(caseloads[2]) {
          assertThat(username).isEqualTo("JOHNSMITH_ADM")
          assertThat(caseloadId).isEqualTo("NWEB")
          assertThat(createdTimestamp).isEqualTo(LocalDateTime.parse("2016-08-01T10:55:00"))
          assertThat(createdBy).isEqualTo("KOFEADDY")
        }
        assertThat(administrationCaseloads.size).isEqualTo(1)
        with(administrationCaseloads[0]) {
          assertThat(caseloadId).isEqualTo("LEI")
          assertThat(active).isTrue
          assertThat(expiryDate).isEqualTo(LocalDate.parse("2029-08-01"))
          assertThat(createdTimestamp).isEqualTo(LocalDateTime.parse("2016-08-01T10:55:00"))
          assertThat(createdBy).isEqualTo("KOFEADDY")
        }
        assertThat(memberCaseloads.size).isEqualTo(1)
        with(memberCaseloads[0]) {
          assertThat(caseloadId).isEqualTo("MDI")
          assertThat(active).isTrue
          assertThat(startDate).isEqualTo(LocalDate.parse("2022-06-02"))
          assertThat(expiryDate).isEqualTo(LocalDate.parse("2030-12-22"))
          assertThat(createdTimestamp).isEqualTo(LocalDateTime.parse("2016-08-01T10:55:00"))
          assertThat(createdBy).isEqualTo("KOFEADDY")
        }
      }
    }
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

  fun stubCreateStaff(
    nomisStaffId: Long = 1234,
    dpsStaffId: UUID = UUID.randomUUID(),
    response: PrisonUserMigrationResponse = PrisonUserMigrationResponse(
      staffId = nomisStaffId,
      userId = dpsStaffId,
    ),
  ) {
    stubFor(
      post("/migrate/user")
        .willReturn(
          aResponse()
            .withHeader("Content-Type", "application/json")
            .withStatus(201)
            .withBody(jsonMapper.writeValueAsString(response)),

        ),
    )
  }

  fun stubUpdateStaff(
    nomisStaffId: Long = 1234,
    dpsStaffId: UUID = UUID.randomUUID(),
    response: PrisonUserSyncResponse = PrisonUserSyncResponse(
      staffId = nomisStaffId,
      userId = dpsStaffId,
    ),
  ) {
    stubFor(
      put("/sync/user/$nomisStaffId")
        .willReturn(
          aResponse()
            .withHeader("Content-Type", "application/json")
            .withStatus(200)
            .withBody(jsonMapper.writeValueAsString(response)),

        ),
    )
  }

  fun stubDeleteStaff(nomisStaffId: Long = 1234) {
    stubFor(
      delete(urlPathMatching("/sync/user/$nomisStaffId"))
        .willReturn(
          aResponse()
            .withHeader("Content-Type", "application/json")
            .withStatus(204),
        ),
    )
  }
}
