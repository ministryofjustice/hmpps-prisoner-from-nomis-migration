package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus

import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Service
import org.springframework.web.reactive.function.client.WebClient
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.awaitBodilessEntityIgnoreNotFound
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.awaitBodyOrLogAndRethrowBadRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus.api.ImprisonmentStatusMigrationResourceApi
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus.api.ImprisonmentStatusSyncResourceApi
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus.model.ImprisonmentStatusResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus.model.SyncCreateImprisonmentStatusRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus.model.SyncMigrationBulkCreateImprisonmentStatusesResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus.model.SyncMigrationCreateImprisonmentStatusesRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus.model.SyncUpdateImprisonmentStatusRequest
import java.util.UUID

@Service
class LegalStatusDpsApiService(@Qualifier("legalStatusDpsApiWebClient") private val webClient: WebClient) {

  private val syncApi = ImprisonmentStatusSyncResourceApi(webClient)
  private val migrationApi = ImprisonmentStatusMigrationResourceApi(webClient)

  suspend fun createImprisonmentStatus(request: SyncCreateImprisonmentStatusRequest): ImprisonmentStatusResponse = syncApi.prepare(syncApi.syncCreateImprisonmentStatusRequestConfig(request))
    .retrieve()
    .awaitBodyOrLogAndRethrowBadRequest()

  suspend fun updateImprisonmentStatus(imprisonmentStatusId: UUID, request: SyncUpdateImprisonmentStatusRequest): ImprisonmentStatusResponse = syncApi.prepare(syncApi.syncUpdateImprisonmentStatusRequestConfig(imprisonmentStatusId, request))
    .retrieve()
    .awaitBodyOrLogAndRethrowBadRequest()

  suspend fun deleteImprisonmentStatus(imprisonmentStatusId: UUID) {
    syncApi.prepare(syncApi.syncDeleteImprisonmentStatusRequestConfig(imprisonmentStatusId))
      .retrieve()
      .awaitBodilessEntityIgnoreNotFound()
  }

  suspend fun migrateImprisonmentStatuses(prisonNumber: String, request: SyncMigrationCreateImprisonmentStatusesRequest): SyncMigrationBulkCreateImprisonmentStatusesResponse = migrationApi.prepare(migrationApi.syncMigrationCreateImprisonmentStatusesRequestConfig(prisonNumber, request))
    .retrieve()
    .awaitBodyOrLogAndRethrowBadRequest()

  // version of the create by prison number that is used by merge, booking move and booking deletion
  suspend fun createImprisonmentStatuses(
    prisonNumber: String,
    request: SyncMigrationCreateImprisonmentStatusesRequest,
  ): SyncMigrationBulkCreateImprisonmentStatusesResponse = migrationApi.prepare(migrationApi.syncMigrationCreateImprisonmentStatusesRequestConfig(prisonNumber, request))
    .retrieve()
    .awaitBodyOrLogAndRethrowBadRequest()
}
