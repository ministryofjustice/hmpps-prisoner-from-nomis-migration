package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.movements.release

import com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo
import kotlinx.coroutines.test.runTest
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.annotation.Import
import org.springframework.http.HttpStatus.NOT_FOUND
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helper.SpringAPIServiceTest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.wiremock.NomisApiExtension
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.wiremock.NomisApiExtension.Companion.nomisApi

@ExtendWith(NomisApiExtension::class)
@SpringAPIServiceTest
@Import(ReleaseScheduleNomisApiService::class, ReleaseScheduleNomisApiMockServer::class)
class ReleaseScheduleNomisApiServiceTest {
  @Autowired
  private lateinit var apiService: ReleaseScheduleNomisApiService

  @Autowired
  private lateinit var nomisApiMockServer: ReleaseScheduleNomisApiMockServer

  @Nested
  inner class GetReleaseDetails {
    @Test
    fun `should get the release details for the booking`() = runTest {
      nomisApiMockServer.stubGetReleaseDetails(bookingId = 12345L)

      val releaseDetails = apiService.getReleaseDetails(bookingId = 12345L)

      assertThat(releaseDetails.bookingId).isEqualTo(12345L)
      assertThat(releaseDetails.statusCode).isEqualTo("SCH")
      assertThat(releaseDetails.reasonCode).isEqualTo("CR")
      nomisApi.verify(getRequestedFor(urlPathEqualTo("/movements/12345/release-details")))
    }
  }

  @Nested
  inner class GetOffenderReleaseDetails {
    @Test
    fun `should get the release details for the offender`() = runTest {
      nomisApiMockServer.stubGetOffenderReleaseDetails(offenderNo = "A1234BC")

      val offenderRelease = apiService.getOffenderReleaseDetailsOrNull(offenderNo = "A1234BC")!!

      assertThat(offenderRelease.offenderNo).isEqualTo("A1234BC")
      assertThat(offenderRelease.bookings).hasSize(1)
      nomisApi.verify(getRequestedFor(urlPathEqualTo("/movements/A1234BC/release")))
    }

    @Test
    fun `should return null if the offender is not found`() = runTest {
      nomisApiMockServer.stubGetOffenderReleaseDetails(offenderNo = "A1234BC", status = NOT_FOUND)

      assertThat(apiService.getOffenderReleaseDetailsOrNull(offenderNo = "A1234BC")).isNull()
    }
  }
}
