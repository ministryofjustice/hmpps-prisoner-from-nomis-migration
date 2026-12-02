package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.movements.release

import com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo
import kotlinx.coroutines.test.runTest
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.annotation.Import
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
