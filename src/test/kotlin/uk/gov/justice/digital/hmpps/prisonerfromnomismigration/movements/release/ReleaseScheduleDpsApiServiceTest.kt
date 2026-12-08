package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.movements.release

import com.github.tomakehurst.wiremock.client.WireMock.equalTo
import com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath
import com.github.tomakehurst.wiremock.client.WireMock.putRequestedFor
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
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.movements.release.ReleaseScheduleDpsApiExtension.Companion.dpsReleaseSchedulerServer
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.movements.release.ReleaseScheduleDpsApiMockServer.Companion.resyncReleasesRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.movements.release.ReleaseScheduleDpsApiMockServer.Companion.resyncResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.movements.release.ReleaseScheduleDpsApiMockServer.Companion.syncReleaseRequest

@ExtendWith(ReleaseScheduleDpsApiExtension::class)
@SpringAPIServiceTest
@Import(ReleaseScheduleDpsApiService::class, ReleaseScheduleConfiguration::class, ReleaseScheduleDpsApiMockServer::class)
class ReleaseScheduleDpsApiServiceTest {
  @Autowired
  private lateinit var apiService: ReleaseScheduleDpsApiService

  @Nested
  inner class SyncRelease {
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

  @Nested
  inner class ResyncReleases {
    @Test
    fun `should send the releases for the prisoner to resync`() = runTest {
      val response = resyncResponse(nomisBookingId = 12345L)
      dpsReleaseSchedulerServer.stubResyncReleases("A1234BC", response)

      val result = apiService.resyncReleases("A1234BC", resyncReleasesRequest(nomisBookingId = 12345L))

      assertThat(result).isEqualTo(response)
      dpsReleaseSchedulerServer.verify(
        putRequestedFor(urlPathEqualTo("/resync/releases/A1234BC"))
          .withRequestBody(matchingJsonPath("releases[0].release.legacyBookingId", equalTo("12345")))
          .withRequestBody(matchingJsonPath("releases[0].created.by", equalTo("CREATE_USER"))),
      )
    }

    @Test
    fun `should return null if the prisoner is not found`() = runTest {
      dpsReleaseSchedulerServer.stubResyncReleases("A1234BC", status = NOT_FOUND)

      assertThat(apiService.resyncReleases("A1234BC", resyncReleasesRequest())).isNull()
    }
  }
}
