package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus

import com.github.tomakehurst.wiremock.client.WireMock.equalTo
import com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo
import kotlinx.coroutines.test.runTest
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.annotation.Import
import org.springframework.http.HttpStatus.NOT_FOUND
import org.springframework.web.reactive.function.client.WebClientResponseException
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helper.SpringAPIServiceTest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.wiremock.NomisApiExtension
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.wiremock.NomisApiExtension.Companion.nomisApi

@ExtendWith(NomisApiExtension::class)
@SpringAPIServiceTest
@Import(LegalStatusNomisApiService::class, LegalStatusNomisApiMockServer::class)
class LegalStatusNomisApiServiceTest {
  @Autowired
  private lateinit var apiService: LegalStatusNomisApiService

  @Autowired
  private lateinit var nomisApiMockServer: LegalStatusNomisApiMockServer

  @Nested
  inner class GetImprisonmentStatus {
    @Test
    fun `should pass oauth token to the service`() = runTest {
      nomisApiMockServer.stubGetImprisonmentStatus(bookingId = 12345L, sequence = 2L)

      apiService.getImprisonmentStatus(bookingId = 12345L, sequence = 2L)

      nomisApi.verify(
        getRequestedFor(urlPathEqualTo("/prisoners/booking-id/12345/imprisonment-statuses/2"))
          .withHeader("Authorization", equalTo("Bearer ABCDE")),
      )
    }

    @Test
    fun `should return the imprisonment status`() = runTest {
      nomisApiMockServer.stubGetImprisonmentStatus(bookingId = 12345L, sequence = 2L)

      val imprisonmentStatus = apiService.getImprisonmentStatus(bookingId = 12345L, sequence = 2L)

      assertThat(imprisonmentStatus.bookingId).isEqualTo(12345L)
      assertThat(imprisonmentStatus.sequence).isEqualTo(2L)
      assertThat(imprisonmentStatus.status.code).isEqualTo("SENT")
    }

    @Test
    fun `should throw exception when not found`() = runTest {
      nomisApiMockServer.stubGetImprisonmentStatus(bookingId = 12345L, sequence = 2L, status = NOT_FOUND)

      assertThrows<WebClientResponseException.NotFound> {
        apiService.getImprisonmentStatus(bookingId = 12345L, sequence = 2L)
      }
    }
  }

  @Nested
  inner class GetImprisonmentStatuses {
    @Test
    fun `should pass oauth token to the service`() = runTest {
      nomisApiMockServer.stubGetImprisonmentStatuses(offenderNo = "A1234BC")

      apiService.getImprisonmentStatuses(offenderNo = "A1234BC")

      nomisApi.verify(
        getRequestedFor(urlPathEqualTo("/prisoners/A1234BC/imprisonment-statuses"))
          .withHeader("Authorization", equalTo("Bearer ABCDE")),
      )
    }

    @Test
    fun `should return all imprisonment statuses for the prisoner`() = runTest {
      nomisApiMockServer.stubGetImprisonmentStatuses(
        offenderNo = "A1234BC",
        response = listOf(
          imprisonmentStatusResponse(sequence = 1L, offenderNo = "A1234BC"),
          imprisonmentStatusResponse(sequence = 2L, offenderNo = "A1234BC"),
        ),
      )

      val imprisonmentStatuses = apiService.getImprisonmentStatuses(offenderNo = "A1234BC")

      assertThat(imprisonmentStatuses).extracting<Long> { it.sequence }.containsExactly(1L, 2L)
    }
  }
}
