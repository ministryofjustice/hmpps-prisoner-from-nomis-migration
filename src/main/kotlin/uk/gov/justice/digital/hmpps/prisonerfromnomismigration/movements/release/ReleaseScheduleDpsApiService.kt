package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.movements.release

import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Service
import org.springframework.web.reactive.function.client.WebClient
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.awaitBodyOrLogAndRethrowBadRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.awaitBodyOrNullWhenNotFound
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.releaseschedule.api.SyncApi
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.releaseschedule.model.ReferenceId
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.releaseschedule.model.ResyncReleasesRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.releaseschedule.model.ResyncResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.releaseschedule.model.SyncReleaseRequest

@Service
class ReleaseScheduleDpsApiService(@Qualifier("releaseScheduleDpsApiWebClient") private val webClient: WebClient) {

  private val syncApi = SyncApi(webClient)

  suspend fun syncRelease(personIdentifier: String, request: SyncReleaseRequest): ReferenceId = syncApi.prepare(syncApi.syncReleaseRequestConfig(personIdentifier, request))
    .retrieve()
    .awaitBodyOrLogAndRethrowBadRequest()

  suspend fun resyncReleases(personIdentifier: String, request: ResyncReleasesRequest): ResyncResponse? = syncApi.prepare(syncApi.resyncRequestConfig(personIdentifier, request))
    .retrieve()
    .awaitBodyOrNullWhenNotFound()
}
