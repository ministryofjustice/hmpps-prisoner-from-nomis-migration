package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.staff

import com.github.tomakehurst.wiremock.client.WireMock.aResponse
import com.github.tomakehurst.wiremock.client.WireMock.equalTo
import com.github.tomakehurst.wiremock.client.WireMock.get
import com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo
import com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo
import com.github.tomakehurst.wiremock.matching.RequestPatternBuilder
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Component
import tools.jackson.databind.json.JsonMapper
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.AdminCaseload
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.MemberCaseload
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.NomisAudit
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.PageMetadata
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.PagedModelStaffIdResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.Role
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.StaffAccount
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.StaffAccountCaseload
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.StaffEmail
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.StaffIdResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.StaffIdsPage
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.StaffResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.wiremock.NomisApiExtension.Companion.nomisApi
import java.time.LocalDate
import java.time.LocalDateTime

@Component
class StaffNomisApiMockServer(private val jsonMapper: JsonMapper) {
  fun stubGetStaffDetailsById(
    nomisStaffId: Long = 1234,
    staff: StaffResponse? = staffDetails(nomisStaffId),
    dpsRolesOnly: Boolean = true,
  ) {
    staff?.apply {
      nomisApi.stubFor(
        get(urlPathEqualTo("/staff/id/$nomisStaffId"))
          .withQueryParam("dpsRolesOnly", equalTo(dpsRolesOnly.toString()))
          .willReturn(
            aResponse()
              .withHeader("Content-Type", "application/json")
              .withStatus(HttpStatus.OK.value())
              .withBody(jsonMapper.writeValueAsString(staff)),
          ),
      )
    }
      ?: run {
        nomisApi.stubFor(
          get(urlEqualTo("/staff/id/$nomisStaffId")).willReturn(
            aResponse()
              .withHeader("Content-Type", "application/json")
              .withStatus(HttpStatus.NOT_FOUND.value()),
          ),
        )
      }
  }

  fun stubGetStaffDetailsByUsername(
    nomisStaffId: Long = 1234,
    username: String = "JOHNSMITH_ADM",
    staff: StaffResponse? = staffDetails(staffId = nomisStaffId, username = username),
    dpsRolesOnly: Boolean = true,
  ) {
    staff?.apply {
      nomisApi.stubFor(
        get(urlPathEqualTo("/staff/username/$username"))
          .withQueryParam("dpsRolesOnly", equalTo(dpsRolesOnly.toString()))
          .willReturn(
            aResponse()
              .withHeader("Content-Type", "application/json")
              .withStatus(HttpStatus.OK.value())
              .withBody(jsonMapper.writeValueAsString(staff)),
          ),
      )
    }
      ?: run {
        nomisApi.stubFor(
          get(urlEqualTo("/staff/username/$username"))
            .willReturn(
              aResponse()
                .withHeader("Content-Type", "application/json")
                .withStatus(HttpStatus.NOT_FOUND.value()),

            ),
        )
      }
  }

  fun stubGetStaffIds(
    pageNumber: Int = 0,
    pageSize: Int = 1,
    totalElements: Long = content.size.toLong(),
    content: List<StaffIdResponse>,
  ) {
    nomisApi.stubFor(
      get(urlPathEqualTo("/staff/pagedIds"))
        .withQueryParam("page", equalTo(pageNumber.toString()))
        .withQueryParam("size", equalTo(pageSize.toString()))
        .willReturn(
          aResponse()
            .withHeader("Content-Type", "application/json")
            .withStatus(HttpStatus.OK.value())
            .withBody(
              jsonMapper.writeValueAsString(
                pageStaffIdResponse(
                  content = content,
                  pageSize = pageSize,
                  pageNumber = pageNumber,
                  totalElements = totalElements,
                ),
              ),
            ),
        ),
    )
  }

  fun stubGetStaffIdsFromId(
    content: List<StaffIdResponse>,
    staffId: Long = 0,
  ) {
    nomisApi.stubFor(
      get(urlPathEqualTo("/staff/ids/all-from-id"))
        .withQueryParam("staffId", equalTo(staffId.toString()))
        .willReturn(
          aResponse()
            .withHeader("Content-Type", "application/json")
            .withStatus(HttpStatus.OK.value())
            .withBody(jsonMapper.writeValueAsString(StaffIdsPage(content))),
        ),
    )
  }

  fun pageStaffIdResponse(content: List<StaffIdResponse>, totalElements: Long = content.size.toLong(), pageSize: Int = 20, pageNumber: Int = 1): PagedModelStaffIdResponse = PagedModelStaffIdResponse(
    content = content,
    page = PageMetadata(
      propertySize = pageSize.toLong(),
      number = pageNumber.toLong(),
      totalElements = totalElements,
      totalPages = Math.ceilDiv(totalElements, pageSize),
    ),
  )

  fun staffDetails(staffId: Long = 1234, username: String = "JOHNSMITH_ADM") = StaffResponse(
    id = staffId,
    firstName = "JOHN",
    lastName = "SMITH",
    status = "ACTIVE",
    emailAddresses = listOf(
      StaffEmail(emailAddressId = 3456, email = "john.smith@justice.gov.uk", audit = audit()),
    ),
    audit = audit(),
    accounts = listOf(
      StaffAccount(
        username = username,
        sourceCode = "USER",
        status = "OPEN",
        typeCode = "ADMIN",
        activeCaseloadId = "MDI",
        lastLoggedIn = LocalDateTime.parse("2026-03-17T12:30:00"),
        caseloads = listOf(
          StaffAccountCaseload(
            caseloadId = "LEI",
            roles = emptyList(),
            audit = audit(),
          ),
          StaffAccountCaseload(caseloadId = "MDI", roles = emptyList(), audit = audit()),
          StaffAccountCaseload(
            caseloadId = "NWEB",
            roles = listOf(
              Role(code = "DPS_CODE_1", name = "Dps Role 1", audit = audit()),
              Role(code = "DPS_CODE_2", name = "Dps Role 2", audit = audit()),
            ),
            audit = audit(),
          ),
        ),
        adminCaseloads = listOf(
          AdminCaseload(
            caseloadId = "LEI",
            active = true,
            expiryDate = LocalDate.parse("2029-08-01"),
            audit = audit(),
          ),
        ),
        memberCaseloads = listOf(
          MemberCaseload(
            caseloadId = "MDI",
            active = true,
            startDate = LocalDate.parse("2022-06-02"),
            expiryDate = LocalDate.parse("2030-12-22"),
            audit = audit(),
          ),
        ),
        audit = audit(),
      ),
    ),
  )

  fun audit() = NomisAudit(
    createDatetime = LocalDateTime.parse("2016-08-01T10:55:00"),
    createUsername = "KOFEADDY",
    createDisplayName = "KOFE ADDY",
    modifyDatetime = LocalDateTime.parse("2017-08-01T10:55:00"),
    modifyUserId = "KOFE_MOD",
  )

  fun verify(pattern: RequestPatternBuilder) = nomisApi.verify(pattern)
  fun verify(count: Int, pattern: RequestPatternBuilder) = nomisApi.verify(count, pattern)
}
