package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus

import com.github.tomakehurst.wiremock.client.WireMock.aResponse
import com.github.tomakehurst.wiremock.client.WireMock.get
import com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo
import org.springframework.http.HttpStatus
import org.springframework.http.HttpStatus.OK
import org.springframework.stereotype.Component
import tools.jackson.databind.json.JsonMapper
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.CodeDescription
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.ErrorResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.ImprisonmentStatusResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.wiremock.NomisApiExtension.Companion.nomisApi
import java.time.LocalDateTime

@Component
class LegalStatusNomisApiMockServer(private val jsonMapper: JsonMapper) {

  fun stubGetImprisonmentStatus(
    bookingId: Long = 12345L,
    sequence: Long = 1L,
    response: ImprisonmentStatusResponse = imprisonmentStatusResponse(bookingId = bookingId, sequence = sequence),
  ) {
    nomisApi.stubFor(
      get(urlPathEqualTo("/prisoners/booking-id/$bookingId/imprisonment-statuses/$sequence")).willReturn(
        aResponse()
          .withHeader("Content-Type", "application/json")
          .withStatus(OK.value())
          .withBody(jsonMapper.writeValueAsString(response)),
      ),
    )
  }

  fun stubGetImprisonmentStatus(bookingId: Long = 12345L, sequence: Long = 1L, status: HttpStatus, error: ErrorResponse = ErrorResponse(status = status.value())) {
    nomisApi.stubFor(
      get(urlPathEqualTo("/prisoners/booking-id/$bookingId/imprisonment-statuses/$sequence")).willReturn(
        aResponse()
          .withHeader("Content-Type", "application/json")
          .withStatus(status.value())
          .withBody(jsonMapper.writeValueAsString(error)),
      ),
    )
  }

  fun stubGetImprisonmentStatuses(
    offenderNo: String = "A1234BC",
    response: List<ImprisonmentStatusResponse> = listOf(imprisonmentStatusResponse(offenderNo = offenderNo)),
  ) {
    nomisApi.stubFor(
      get(urlPathEqualTo("/prisoners/$offenderNo/imprisonment-statuses")).willReturn(
        aResponse()
          .withHeader("Content-Type", "application/json")
          .withStatus(OK.value())
          .withBody(jsonMapper.writeValueAsString(response)),
      ),
    )
  }
}

fun imprisonmentStatusResponse(
  bookingId: Long = 12345L,
  sequence: Long = 1L,
  offenderNo: String = "A1234BC",
  statusCode: String = "SENT",
  bookingBeginDate: LocalDateTime = LocalDateTime.parse("2025-12-31T09:00:00"),
  bookingEndDate: LocalDateTime? = null,
) = ImprisonmentStatusResponse(
  bookingId = bookingId,
  bookingSequence = 1,
  bookingBeginDate = bookingBeginDate,
  bookingEndDate = bookingEndDate,
  sequence = sequence,
  offenderNo = offenderNo,
  prisonId = "MDI",
  status = CodeDescription(code = statusCode, description = "Adult Imprisonment Without Option"),
  effectiveDateTime = LocalDateTime.parse("2026-01-01T10:00:00"),
  active = true,
  createdBy = "USER1",
  createdAt = LocalDateTime.parse("2026-01-01T10:00:00"),
  comment = "some comment",
)
