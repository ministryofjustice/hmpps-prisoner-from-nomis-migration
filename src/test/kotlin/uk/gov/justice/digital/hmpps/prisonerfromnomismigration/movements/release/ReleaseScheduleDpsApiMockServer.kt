package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.movements.release

import com.github.tomakehurst.wiremock.WireMockServer
import com.github.tomakehurst.wiremock.client.WireMock.aResponse
import com.github.tomakehurst.wiremock.client.WireMock.get
import com.github.tomakehurst.wiremock.client.WireMock.put
import com.github.tomakehurst.wiremock.matching.RequestPatternBuilder
import org.junit.jupiter.api.extension.AfterAllCallback
import org.junit.jupiter.api.extension.BeforeAllCallback
import org.junit.jupiter.api.extension.BeforeEachCallback
import org.junit.jupiter.api.extension.ExtensionContext
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Component
import org.springframework.test.context.junit.jupiter.SpringExtension.getApplicationContext
import tools.jackson.databind.json.JsonMapper
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.movements.release.ReleaseScheduleDpsApiExtension.Companion.dpsReleaseSchedulerServer
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.movements.release.ReleaseScheduleDpsApiExtension.Companion.jsonMapper
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.releaseschedule.model.AtAndBy
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.releaseschedule.model.ReferenceId
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.releaseschedule.model.ReleaseMapping
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.releaseschedule.model.ResyncRelease
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.releaseschedule.model.ResyncReleasesRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.releaseschedule.model.ResyncResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.releaseschedule.model.SyncRelease
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.releaseschedule.model.SyncReleaseRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.releaseschedule.model.SyncUser
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.wiremock.getRequestBody
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.*

class ReleaseScheduleDpsApiExtension :
  BeforeAllCallback,
  AfterAllCallback,
  BeforeEachCallback {
  companion object {
    private var enableResetBeforeEach = true

    @JvmField
    val dpsReleaseSchedulerServer = ReleaseScheduleDpsApiMockServer()
    lateinit var jsonMapper: JsonMapper

    fun resetAndDisableResetBeforeEach() {
      enableResetBeforeEach = false
      dpsReleaseSchedulerServer.resetAll()
    }
  }

  override fun beforeAll(context: ExtensionContext) {
    dpsReleaseSchedulerServer.start()
    jsonMapper = (getApplicationContext(context).getBean("jacksonJsonMapper") as JsonMapper)
  }

  override fun beforeEach(context: ExtensionContext) {
    if (enableResetBeforeEach) dpsReleaseSchedulerServer.resetAll()
  }

  override fun afterAll(context: ExtensionContext) {
    dpsReleaseSchedulerServer.stop()
    enableResetBeforeEach = true
  }
}

@Component
class ReleaseScheduleDpsApiMockServer : WireMockServer(WIREMOCK_PORT) {
  companion object {
    private const val WIREMOCK_PORT = 8114

    fun syncReleaseRequest(
      dpsId: UUID? = null,
      nomisBookingId: Long = 12345L,
    ) = SyncReleaseRequest(
      occurredAt = LocalDateTime.now(),
      syncUser = SyncUser(username = "USER", activeCaseloadId = "MDI"),
      release = SyncRelease(
        dpsId = dpsId,
        legacyBookingId = nomisBookingId,
        legacySequenceNumber = 1,
        releaseDate = LocalDate.parse("2026-12-25"),
        reasonCode = "CR",
        statusCode = "SCH",
        verified = true,
        comments = "some release comment",
      ),
    )

    fun resyncReleasesRequest(nomisBookingId: Long = 12345L) = ResyncReleasesRequest(
      releases = listOf(
        ResyncRelease(
          release = syncReleaseRequest(nomisBookingId = nomisBookingId).release,
          created = AtAndBy(at = LocalDateTime.parse("2026-11-01T10:00:00"), by = "CREATE_USER"),
        ),
      ),
    )

    fun resyncResponse(nomisBookingId: Long = 12345L, dpsId: UUID = UUID.randomUUID()) = ResyncResponse(
      releases = listOf(ReleaseMapping(dpsId = dpsId, legacyBookingId = nomisBookingId, legacySequenceNumber = 1)),
    )

    inline fun <reified T> getRequestBody(pattern: RequestPatternBuilder): T = dpsReleaseSchedulerServer.getRequestBody(pattern, jsonMapper)

    fun referenceId(id: UUID = UUID.randomUUID()) = ReferenceId(id)
  }

  fun stubSyncRelease(personIdentifier: String, response: ReferenceId = referenceId()) {
    dpsReleaseSchedulerServer.stubFor(
      put("/sync/releases/$personIdentifier")
        .willReturn(
          aResponse()
            .withStatus(200)
            .withHeader("Content-Type", "application/json")
            .withBody(jsonMapper.writeValueAsString(response)),
        ),
    )
  }

  fun stubResyncReleases(
    personIdentifier: String,
    response: ResyncResponse = resyncResponse(),
    status: HttpStatus = HttpStatus.OK,
  ) {
    dpsReleaseSchedulerServer.stubFor(
      put("/resync/releases/$personIdentifier")
        .willReturn(
          aResponse()
            .withStatus(status.value())
            .withHeader("Content-Type", "application/json")
            .withBody(jsonMapper.writeValueAsString(if (status == HttpStatus.OK) response else mapOf("status" to status.value()))),
        ),
    )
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
}
