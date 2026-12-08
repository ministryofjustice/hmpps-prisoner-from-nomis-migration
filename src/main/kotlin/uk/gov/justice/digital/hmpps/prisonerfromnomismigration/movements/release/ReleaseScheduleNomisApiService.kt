package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.movements.release

import kotlinx.coroutines.reactive.awaitSingle
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Service
import org.springframework.web.reactive.function.client.WebClient
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.awaitBodyOrNullWhenNotFound
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.api.ReleaseDetailsResourceApi
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.OffenderReleaseResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.ReleaseDetailsResponse

@Service
class ReleaseScheduleNomisApiService(@Qualifier("nomisApiWebClient") private val webClient: WebClient) {

  private val releaseDetailsApi = ReleaseDetailsResourceApi(webClient)

  suspend fun getReleaseDetails(bookingId: Long): ReleaseDetailsResponse = releaseDetailsApi.getReleaseDetails(bookingId)
    .awaitSingle()

  suspend fun getOffenderReleaseDetailsOrNull(offenderNo: String): OffenderReleaseResponse? = releaseDetailsApi.prepare(releaseDetailsApi.getOffenderReleaseRequestConfig(offenderNo))
    .retrieve()
    .awaitBodyOrNullWhenNotFound()
}
