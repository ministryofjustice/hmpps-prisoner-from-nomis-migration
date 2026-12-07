package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.staff

import kotlinx.coroutines.reactor.awaitSingle
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Service
import org.springframework.web.reactive.function.client.WebClient
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.api.StaffResourceApi
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.PagedModelStaffIdResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.StaffIdsPage
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.StaffResponse

@Service
class StaffNomisApiService(@Qualifier("nomisApiWebClient") private val webClient: WebClient) {
  private val api = StaffResourceApi(webClient)

  suspend fun getStaffDetailsById(staffId: Long): StaffResponse = api.getStaffById(staffId, true)
    .awaitSingle()

  suspend fun getStaffDetailsByUsername(username: String): StaffResponse = api.getStaffByUsername(username, true)
    .awaitSingle()

  suspend fun getAllStaffIds(pageNumber: Long, pageSize: Long): PagedModelStaffIdResponse = api.getStaffIds(page = pageNumber.toInt(), size = pageSize.toInt())
    .awaitSingle()

  suspend fun getStaffIdsFromId(lastStaffId: Long = 0, pageSize: Long): StaffIdsPage = api.getStaffIdsFromId(staffId = lastStaffId, size = pageSize.toInt())
    .awaitSingle()
}
