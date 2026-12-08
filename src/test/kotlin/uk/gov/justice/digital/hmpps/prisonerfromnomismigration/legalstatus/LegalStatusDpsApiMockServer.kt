package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus

import com.github.tomakehurst.wiremock.WireMockServer
import com.github.tomakehurst.wiremock.client.WireMock.aResponse
import com.github.tomakehurst.wiremock.client.WireMock.delete
import com.github.tomakehurst.wiremock.client.WireMock.get
import com.github.tomakehurst.wiremock.client.WireMock.post
import com.github.tomakehurst.wiremock.client.WireMock.put
import com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo
import com.github.tomakehurst.wiremock.matching.RequestPatternBuilder
import org.junit.jupiter.api.extension.AfterAllCallback
import org.junit.jupiter.api.extension.BeforeAllCallback
import org.junit.jupiter.api.extension.BeforeEachCallback
import org.junit.jupiter.api.extension.ExtensionContext
import org.springframework.stereotype.Component
import org.springframework.test.context.junit.jupiter.SpringExtension.getApplicationContext
import tools.jackson.databind.json.JsonMapper
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus.LegalStatusDpsApiExtension.Companion.dpsLegalStatusServer
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus.LegalStatusDpsApiExtension.Companion.jsonMapper
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus.model.ImprisonmentStatusIdMapping
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus.model.ImprisonmentStatusResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus.model.SyncCreateImprisonmentStatusRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus.model.SyncMigrationBulkCreateImprisonmentStatusesResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus.model.SyncMigrationCreateImprisonmentStatusRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus.model.SyncMigrationCreateImprisonmentStatusesRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus.model.SyncUpdateImprisonmentStatusRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.wiremock.getRequestBody
import java.time.LocalDateTime
import java.util.UUID

class LegalStatusDpsApiExtension :
  BeforeAllCallback,
  AfterAllCallback,
  BeforeEachCallback {
  companion object {
    private var enableResetBeforeEach = true

    @JvmField
    val dpsLegalStatusServer = LegalStatusDpsApiMockServer()
    lateinit var jsonMapper: JsonMapper

    fun resetAndDisableResetBeforeEach() {
      enableResetBeforeEach = false
      dpsLegalStatusServer.resetAll()
    }
  }

  override fun beforeAll(context: ExtensionContext) {
    dpsLegalStatusServer.start()
    jsonMapper = (getApplicationContext(context).getBean("jacksonJsonMapper") as JsonMapper)
  }

  override fun beforeEach(context: ExtensionContext) {
    if (enableResetBeforeEach) dpsLegalStatusServer.resetAll()
  }

  override fun afterAll(context: ExtensionContext) {
    dpsLegalStatusServer.stop()
    enableResetBeforeEach = true
  }
}

@Component
class LegalStatusDpsApiMockServer : WireMockServer(WIREMOCK_PORT) {
  companion object {
    private const val WIREMOCK_PORT = 8115

    fun syncCreateImprisonmentStatusRequest(
      prisonNumber: String = "A1234BC",
      status: String = "SENT",
    ) = SyncCreateImprisonmentStatusRequest(
      prisonNumber = prisonNumber,
      prisonId = "MDI",
      status = status,
      createdBy = "USER1",
      createdAt = LocalDateTime.parse("2026-01-01T10:00:00"),
      updatedBy = "USER1",
      updatedAt = LocalDateTime.parse("2026-01-01T10:00:00"),
      comment = "some comment",
    )

    fun syncUpdateImprisonmentStatusRequest(
      prisonNumber: String = "A1234BC",
      status: String = "SENT",
    ) = SyncUpdateImprisonmentStatusRequest(
      prisonNumber = prisonNumber,
      prisonId = "MDI",
      status = status,
      createdBy = "USER1",
      createdAt = LocalDateTime.parse("2026-01-01T10:00:00"),
      updatedBy = "USER2",
      updatedAt = LocalDateTime.parse("2026-01-02T10:00:00"),
      comment = "some comment",
    )

    fun syncMigrationCreateImprisonmentStatusesRequest(
      prisonNumber: String = "A1234BC",
      nomisBookingId: Long = 12345L,
      nomisSequenceNumber: Long = 1L,
    ) = SyncMigrationCreateImprisonmentStatusesRequest(
      imprisonmentStatuses = listOf(
        SyncMigrationCreateImprisonmentStatusRequest(
          nomisBookingId = nomisBookingId,
          nomisSequenceNumber = nomisSequenceNumber,
          prisonNumber = prisonNumber,
          prisonId = "MDI",
          status = "SENT",
          createdBy = "USER1",
          createdAt = LocalDateTime.parse("2026-01-01T10:00:00"),
          updatedBy = "USER1",
          updatedAt = LocalDateTime.parse("2026-01-01T10:00:00"),
        ),
      ),
    )

    fun imprisonmentStatusResponse(
      id: UUID = UUID.randomUUID(),
      prisonNumber: String = "A1234BC",
    ) = ImprisonmentStatusResponse(
      id = id,
      prisonNumber = prisonNumber,
      prisonId = "MDI",
      status = "SENT",
      source = ImprisonmentStatusResponse.Source.LEGACY,
      createdBy = "USER1",
      createdAt = LocalDateTime.parse("2026-01-01T10:00:00"),
      updatedBy = "USER1",
      updatedAt = LocalDateTime.parse("2026-01-01T10:00:00"),
    )

    fun syncMigrationBulkCreateImprisonmentStatusesResponse(
      nomisBookingId: Long = 12345L,
      nomisSequenceNumber: Long = 1L,
      dpsId: UUID = UUID.randomUUID(),
    ) = SyncMigrationBulkCreateImprisonmentStatusesResponse(
      createdImprisonmentStatusIds = listOf(
        ImprisonmentStatusIdMapping(nomisBookingId = nomisBookingId, nomisSequenceNumber = nomisSequenceNumber, dpsId = dpsId),
      ),
    )

    inline fun <reified T> getRequestBody(pattern: RequestPatternBuilder): T = dpsLegalStatusServer.getRequestBody(pattern, jsonMapper)
  }

  fun stubCreateImprisonmentStatus(response: ImprisonmentStatusResponse = imprisonmentStatusResponse()) {
    stubFor(
      post(urlPathEqualTo("/sync/imprisonment-status"))
        .willReturn(
          aResponse()
            .withStatus(201)
            .withHeader("Content-Type", "application/json")
            .withBody(jsonMapper.writeValueAsString(response)),
        ),
    )
  }

  fun stubUpdateImprisonmentStatus(imprisonmentStatusId: UUID, response: ImprisonmentStatusResponse = imprisonmentStatusResponse(id = imprisonmentStatusId)) {
    stubFor(
      put(urlPathEqualTo("/sync/imprisonment-status/$imprisonmentStatusId"))
        .willReturn(
          aResponse()
            .withStatus(200)
            .withHeader("Content-Type", "application/json")
            .withBody(jsonMapper.writeValueAsString(response)),
        ),
    )
  }

  fun stubDeleteImprisonmentStatus(imprisonmentStatusId: UUID, status: Int = 204) {
    stubFor(
      delete(urlPathEqualTo("/sync/imprisonment-status/$imprisonmentStatusId"))
        .willReturn(
          aResponse()
            .withStatus(status)
            .withHeader("Content-Type", "application/json"),
        ),
    )
  }

  fun stubMigrateImprisonmentStatuses(prisonNumber: String, response: SyncMigrationBulkCreateImprisonmentStatusesResponse = syncMigrationBulkCreateImprisonmentStatusesResponse()) {
    stubFor(
      post(urlPathEqualTo("/sync/migration/$prisonNumber"))
        .willReturn(
          aResponse()
            .withStatus(201)
            .withHeader("Content-Type", "application/json")
            .withBody(jsonMapper.writeValueAsString(response)),
        ),
    )
  }

  fun stubMigrateImprisonmentStatuses(prisonNumber: String, status: Int) {
    stubFor(
      post(urlPathEqualTo("/sync/migration/$prisonNumber"))
        .willReturn(
          aResponse()
            .withStatus(status)
            .withHeader("Content-Type", "application/json"),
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
