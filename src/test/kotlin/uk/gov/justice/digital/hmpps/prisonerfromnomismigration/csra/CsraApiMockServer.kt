package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.csra

import com.github.tomakehurst.wiremock.WireMockServer
import com.github.tomakehurst.wiremock.client.WireMock.aResponse
import com.github.tomakehurst.wiremock.client.WireMock.equalTo
import com.github.tomakehurst.wiremock.client.WireMock.get
import com.github.tomakehurst.wiremock.client.WireMock.jsonResponse
import com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath
import com.github.tomakehurst.wiremock.client.WireMock.ok
import com.github.tomakehurst.wiremock.client.WireMock.post
import com.github.tomakehurst.wiremock.client.WireMock.put
import com.github.tomakehurst.wiremock.client.WireMock.status
import com.github.tomakehurst.wiremock.client.WireMock.urlMatching
import com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED
import org.junit.jupiter.api.extension.AfterAllCallback
import org.junit.jupiter.api.extension.BeforeAllCallback
import org.junit.jupiter.api.extension.BeforeEachCallback
import org.junit.jupiter.api.extension.ExtensionContext
import org.springframework.test.context.junit.jupiter.SpringExtension
import tools.jackson.databind.json.JsonMapper
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.csra.CsraApiExtension.Companion.csraApi
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.csra.model.CsraMigrationResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.csra.model.SyncResult
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.ErrorResponse
import java.util.UUID

class CsraApiExtension :
  BeforeAllCallback,
  AfterAllCallback,
  BeforeEachCallback {
  companion object {
    private var enableResetBeforeEach = true

    @JvmField
    val csraApi = CsraApiMockServer()
    lateinit var jsonMapper: JsonMapper

    fun resetAndDisableResetBeforeEach() {
      enableResetBeforeEach = false
      csraApi.resetAll()
    }
  }

  override fun beforeAll(context: ExtensionContext) {
    csraApi.start()
    jsonMapper = (SpringExtension.getApplicationContext(context).getBean("jacksonJsonMapper") as JsonMapper)
  }

  override fun beforeEach(context: ExtensionContext) {
    if (enableResetBeforeEach) csraApi.resetAll()
  }

  override fun afterAll(context: ExtensionContext) {
    csraApi.stop()
    enableResetBeforeEach = true
  }
}

class CsraApiMockServer : WireMockServer(WIREMOCK_PORT) {
  companion object {
    const val WIREMOCK_PORT = 8105
  }

  fun stubMigrateCsras(offenderNo: String, response: List<CsraMigrationResponse>) {
    stubFor(post("/nomis-sync/migrate/$offenderNo").willReturn(jsonResponse(response, 201)))
  }

  fun stubMigrateCsras(offenderNo: String, status: Int, error: ErrorResponse = ErrorResponse(status = status)) {
    stubFor(post("/nomis-sync/migrate/$offenderNo").willReturn(jsonResponse(error, status)))
  }

  fun stubSyncCsraCreate(offenderId: String, dpsId: String) {
    csraApi.stubFor(
      post("/nomis-sync/sync/$offenderId").willReturn(
        jsonResponse(
          SyncResult(created = true, csraReviewId = UUID.fromString(dpsId)),
          201,
        ),
      ),
    )
  }

  fun stubSyncCsraCreate(offenderId: String, sequence: Int, dpsId: String) {
    csraApi.stubFor(
      post("/nomis-sync/sync/$offenderId")
        .withRequestBody(matchingJsonPath("review.nomisSequence", equalTo(sequence.toString())))
        .willReturn(
          jsonResponse(
            SyncResult(created = true, csraReviewId = UUID.fromString(dpsId)),
            201,
          ),
        ),
    )
  }

  fun stubSyncCsraCreateError(offenderId: String) {
    csraApi.stubFor(
      post("/nomis-sync/sync/$offenderId").willReturn(status(500)),
    )
  }

//   fun stubPost(
//     offenderId: String,
//    sequence: Int,
//    dpsId: String,
//  ) {
//    csraApi.stubFor(
//      post("/nomis-sync/sync/$offenderId")
//        .withRequestBody(matchingJsonPath("review.nomisSequence", equalTo(sequence.toString())))
//        .willReturn(jsonResponse(SyncResult(created = true, csraReviewId = UUID.fromString(dpsId)), 201)),
//    )
//  }

  fun stubSyncCsraUpdate(offenderId: String, dpsId: String) {
    csraApi.stubFor(
      post("/nomis-sync/sync/$offenderId").willReturn(
        jsonResponse(
          SyncResult(created = false, csraReviewId = UUID.fromString(dpsId)),
          200,
        ),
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

  fun stubMove() {
    csraApi.stubFor(
      put(urlMatching("/nomis-sync/move/from/.+/to/.+")).willReturn(ok()),
    )
  }

  fun stubMoveFailsOnce() {
    csraApi.stubFor(
      put(urlMatching("/nomis-sync/move/from/.+/to/.+")).inScenario("CSRA booking move fails once")
        .whenScenarioStateIs(STARTED)
        .willReturn(status(500))
        .willSetStateTo("CSRA booking move succeeds"),
    )
    csraApi.stubFor(
      put(urlMatching("/nomis-sync/move/from/.+/to/.+")).inScenario("CSRA booking move fails once")
        .whenScenarioStateIs("CSRA booking move succeeds")
        .willReturn(ok())
        .willSetStateTo(STARTED),
    )
  }
}
