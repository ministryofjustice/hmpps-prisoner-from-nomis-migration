package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.movements.release

import com.github.tomakehurst.wiremock.client.WireMock.aResponse
import com.github.tomakehurst.wiremock.client.WireMock.get
import org.springframework.http.HttpStatus
import org.springframework.http.HttpStatus.OK
import org.springframework.stereotype.Component
import tools.jackson.databind.json.JsonMapper
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.ErrorResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.NomisAudit
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.ReleaseDetailsResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.wiremock.NomisApiExtension.Companion.nomisApi
import java.time.LocalDate
import java.time.LocalDateTime

@Component
class ReleaseScheduleNomisApiMockServer(private val jsonMapper: JsonMapper) {

  fun stubGetReleaseDetails(
    bookingId: Long = 12345L,
    response: ReleaseDetailsResponse = releaseDetailsResponse(bookingId),
  ) {
    nomisApi.stubFor(
      get("/movements/$bookingId/release-details").willReturn(
        aResponse()
          .withHeader("Content-Type", "application/json")
          .withStatus(OK.value())
          .withBody(jsonMapper.writeValueAsString(response)),
      ),
    )
  }

  fun stubGetReleaseDetails(bookingId: Long = 12345L, status: HttpStatus, error: ErrorResponse = ErrorResponse(status = status.value())) {
    nomisApi.stubFor(
      get("/movements/$bookingId/release-details").willReturn(
        aResponse()
          .withHeader("Content-Type", "application/json")
          .withStatus(status.value())
          .withBody(jsonMapper.writeValueAsString(error)),
      ),
    )
  }
}

fun releaseDetailsResponse(bookingId: Long = 12345L, audit: NomisAudit = releaseDetailsAudit()) = ReleaseDetailsResponse(
  bookingId = bookingId,
  releaseDate = LocalDate.parse("2026-12-25"),
  reasonCode = "CR",
  statusCode = "SCH",
  comments = "some release comment",
  verified = true,
  approvedReleaseDate = LocalDate.parse("2026-12-24"),
  autoReleaseDate = LocalDate.parse("2026-12-23"),
  dtoApprovedDate = LocalDate.parse("2026-12-22"),
  dtoMidTermDate = LocalDate.parse("2026-12-21"),
  userActiveCaseloadId = "MDI",
  audit = audit,
)

fun releaseDetailsAudit(
  createDatetime: LocalDateTime = LocalDateTime.parse("2026-11-01T10:00:00"),
  createUsername: String = "CREATE_USER",
  modifyDatetime: LocalDateTime? = null,
  modifyUserId: String? = null,
) = NomisAudit(
  createDatetime = createDatetime,
  createUsername = createUsername,
  modifyDatetime = modifyDatetime,
  modifyUserId = modifyUserId,
)
