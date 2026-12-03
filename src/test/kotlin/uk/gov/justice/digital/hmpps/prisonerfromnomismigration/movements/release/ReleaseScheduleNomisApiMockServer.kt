package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.movements.release

import com.github.tomakehurst.wiremock.client.WireMock.aResponse
import com.github.tomakehurst.wiremock.client.WireMock.get
import org.springframework.http.HttpStatus.OK
import org.springframework.stereotype.Component
import tools.jackson.databind.json.JsonMapper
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
}

fun releaseDetailsResponse(bookingId: Long = 12345L) = ReleaseDetailsResponse(
  bookingId = bookingId,
  releaseDate = LocalDate.parse("2026-12-25"),
  reasonCode = "CR",
  statusCode = "SCH",
  comments = "some release comment",
  verified = true,
  audit = NomisAudit(createDatetime = LocalDateTime.now(), createUsername = "USER"),
)
