package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus

import kotlinx.coroutines.reactive.awaitSingle
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Service
import org.springframework.web.reactive.function.client.WebClient
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.api.LegalStatusResourceApi
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.ImprisonmentStatusResponse

@Service
class LegalStatusNomisApiService(@Qualifier("nomisApiWebClient") private val webClient: WebClient) {

  private val legalStatusApi = LegalStatusResourceApi(webClient)

  suspend fun getImprisonmentStatus(bookingId: Long, sequence: Long): ImprisonmentStatusResponse = legalStatusApi.getImprisonmentStatus(bookingId, sequence)
    .awaitSingle()

  suspend fun getImprisonmentStatuses(offenderNo: String): List<ImprisonmentStatusResponse> = legalStatusApi.getImprisonmentStatuses(offenderNo)
    .awaitSingle()
}
