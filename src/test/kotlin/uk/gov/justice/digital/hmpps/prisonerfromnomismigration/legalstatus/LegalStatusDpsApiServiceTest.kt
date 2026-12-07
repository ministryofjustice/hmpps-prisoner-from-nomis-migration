package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus

import com.github.tomakehurst.wiremock.client.WireMock.deleteRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.equalTo
import com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath
import com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.putRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo
import kotlinx.coroutines.test.runTest
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.annotation.Import
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helper.SpringAPIServiceTest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus.LegalStatusDpsApiExtension.Companion.dpsLegalStatusServer
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus.LegalStatusDpsApiMockServer.Companion.imprisonmentStatusResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus.LegalStatusDpsApiMockServer.Companion.syncCreateImprisonmentStatusRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus.LegalStatusDpsApiMockServer.Companion.syncMigrationBulkCreateImprisonmentStatusesResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus.LegalStatusDpsApiMockServer.Companion.syncMigrationCreateImprisonmentStatusesRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus.LegalStatusDpsApiMockServer.Companion.syncUpdateImprisonmentStatusRequest
import java.util.UUID

@ExtendWith(LegalStatusDpsApiExtension::class)
@SpringAPIServiceTest
@Import(LegalStatusDpsApiService::class, LegalStatusConfiguration::class, LegalStatusDpsApiMockServer::class)
class LegalStatusDpsApiServiceTest {
  @Autowired
  private lateinit var apiService: LegalStatusDpsApiService

  @Nested
  inner class CreateImprisonmentStatus {
    @Test
    fun `should send oauth2 token and imprisonment status to DPS`() = runTest {
      val dpsId = UUID.randomUUID()
      dpsLegalStatusServer.stubCreateImprisonmentStatus(imprisonmentStatusResponse(id = dpsId))

      val response = apiService.createImprisonmentStatus(syncCreateImprisonmentStatusRequest(prisonNumber = "A1234BC", status = "SENT"))

      assertThat(response.id).isEqualTo(dpsId)
      dpsLegalStatusServer.verify(
        postRequestedFor(urlPathEqualTo("/sync/imprisonment-status"))
          .withHeader("Authorization", equalTo("Bearer ABCDE"))
          .withRequestBody(matchingJsonPath("prisonNumber", equalTo("A1234BC")))
          .withRequestBody(matchingJsonPath("status", equalTo("SENT"))),
      )
    }
  }

  @Nested
  inner class UpdateImprisonmentStatus {
    @Test
    fun `should send oauth2 token and imprisonment status update to DPS`() = runTest {
      val dpsId = UUID.randomUUID()
      dpsLegalStatusServer.stubUpdateImprisonmentStatus(dpsId)

      apiService.updateImprisonmentStatus(dpsId, syncUpdateImprisonmentStatusRequest(status = "RECEP"))

      dpsLegalStatusServer.verify(
        putRequestedFor(urlPathEqualTo("/sync/imprisonment-status/$dpsId"))
          .withHeader("Authorization", equalTo("Bearer ABCDE"))
          .withRequestBody(matchingJsonPath("status", equalTo("RECEP")))
          .withRequestBody(matchingJsonPath("updatedBy", equalTo("USER2"))),
      )
    }
  }

  @Nested
  inner class DeleteImprisonmentStatus {
    @Test
    fun `should send oauth2 token and delete the imprisonment status`() = runTest {
      val dpsId = UUID.randomUUID()
      dpsLegalStatusServer.stubDeleteImprisonmentStatus(dpsId)

      apiService.deleteImprisonmentStatus(dpsId)

      dpsLegalStatusServer.verify(
        deleteRequestedFor(urlPathEqualTo("/sync/imprisonment-status/$dpsId"))
          .withHeader("Authorization", equalTo("Bearer ABCDE")),
      )
    }

    @Test
    fun `should ignore not found`() = runTest {
      val dpsId = UUID.randomUUID()
      dpsLegalStatusServer.stubDeleteImprisonmentStatus(dpsId, status = 404)

      apiService.deleteImprisonmentStatus(dpsId)
    }
  }

  @Nested
  inner class MigrateImprisonmentStatuses {
    @Test
    fun `should send oauth2 token and imprisonment statuses for the prisoner`() = runTest {
      val dpsId = UUID.randomUUID()
      dpsLegalStatusServer.stubMigrateImprisonmentStatuses(
        "A1234BC",
        syncMigrationBulkCreateImprisonmentStatusesResponse(nomisBookingId = 12345L, nomisSequenceNumber = 2L, dpsId = dpsId),
      )

      val response = apiService.migrateImprisonmentStatuses(
        "A1234BC",
        syncMigrationCreateImprisonmentStatusesRequest(nomisBookingId = 12345L, nomisSequenceNumber = 2L),
      )

      assertThat(response.createdImprisonmentStatusIds).hasSize(1)
      assertThat(response.createdImprisonmentStatusIds[0].dpsId).isEqualTo(dpsId)
      dpsLegalStatusServer.verify(
        postRequestedFor(urlPathEqualTo("/sync/migration/A1234BC"))
          .withHeader("Authorization", equalTo("Bearer ABCDE"))
          .withRequestBody(matchingJsonPath("imprisonmentStatuses[0].nomisBookingId", equalTo("12345")))
          .withRequestBody(matchingJsonPath("imprisonmentStatuses[0].nomisSequenceNumber", equalTo("2"))),
      )
    }
  }
}
