package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.staff

import kotlinx.coroutines.reactor.awaitSingle
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Service
import org.springframework.web.reactive.function.client.WebClient
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.awaitOrLogAndRethrowBadRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.staff.api.MigrateResourceApi
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.staff.api.SyncResourceApi
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.staff.model.PrisonUserMigrationRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.staff.model.PrisonUserMigrationResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.staff.model.PrisonUserSyncRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.staff.model.PrisonUserSyncResponse

@Service
class StaffDpsApiService(
  @Qualifier("staffApiWebClient") private val webClient: WebClient,
) {
  private val syncApi = SyncResourceApi(webClient)
  private val migrateApi = MigrateResourceApi(webClient)

  suspend fun syncCreateStaff(userMigrateRequest: PrisonUserMigrationRequest): PrisonUserMigrationResponse = migrateApi.migratePrisonUser(userMigrateRequest)
    .awaitOrLogAndRethrowBadRequest()

  suspend fun syncUpdateStaff(nomisStaffId: Long, userSyncRequest: PrisonUserSyncRequest): PrisonUserSyncResponse = syncApi.putPrisonUserForSync(nomisStaffId, userSyncRequest)
    .awaitOrLogAndRethrowBadRequest()

  suspend fun deleteStaff(nomisStaffId: Long) {
    syncApi.deletePrisonUserForSync(nomisStaffId)
      .awaitSingle()
  }
}
