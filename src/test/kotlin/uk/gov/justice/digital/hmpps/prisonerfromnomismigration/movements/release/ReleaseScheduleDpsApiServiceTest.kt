package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.movements.release

import com.github.tomakehurst.wiremock.client.WireMock.equalTo
import com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath
import com.github.tomakehurst.wiremock.client.WireMock.putRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.annotation.Import
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helper.SpringAPIServiceTest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.movements.release.ReleaseScheduleDpsApiExtension.Companion.dpsReleaseSchedulerServer
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.movements.release.ReleaseScheduleDpsApiMockServer.Companion.syncReleaseRequest

@ExtendWith(ReleaseScheduleDpsApiExtension::class)
@SpringAPIServiceTest
@Import(ReleaseScheduleDpsApiService::class, ReleaseScheduleConfiguration::class, ReleaseScheduleDpsApiMockServer::class)
class ReleaseScheduleDpsApiServiceTest {
  @Autowired
  private lateinit var apiService: ReleaseScheduleDpsApiService

  @Test
  fun `should send oauth2 token and release for the prisoner`() = runTest {
    dpsReleaseSchedulerServer.stubSyncRelease("A1234BC")

    apiService.syncRelease("A1234BC", syncReleaseRequest(nomisBookingId = 12345L))

    dpsReleaseSchedulerServer.verify(
      putRequestedFor(urlPathEqualTo("/sync/releases/A1234BC"))
        .withHeader("Authorization", equalTo("Bearer ABCDE"))
        .withRequestBody(matchingJsonPath("syncUser.username", equalTo("USER")))
        .withRequestBody(matchingJsonPath("release.legacyBookingId", equalTo("12345")))
        .withRequestBody(matchingJsonPath("release.statusCode", equalTo("SCH"))),
    )
  }
}
