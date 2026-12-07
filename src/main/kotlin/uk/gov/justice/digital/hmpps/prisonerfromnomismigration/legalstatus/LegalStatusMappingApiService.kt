package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus

import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Service
import org.springframework.web.reactive.function.client.WebClient
import org.springframework.web.reactive.function.client.awaitBodilessEntity
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.SuccessOrDuplicate
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.awaitBodyOrNullWhenNotFound
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.awaitSuccessOrDuplicate
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.api.LegalStatusMappingResourceApi
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.ImprisonmentStatusMappingDto
import java.util.UUID

@Service
class LegalStatusMappingApiService(@Qualifier("mappingApiWebClient") webClient: WebClient) {

  private val api = LegalStatusMappingResourceApi(webClient)

  suspend fun getByNomisIdOrNull(nomisBookingId: Long, nomisSequenceNumber: Int): ImprisonmentStatusMappingDto? = api.prepare(api.getLegalStatusMappingByNomisIdRequestConfig(nomisBookingId, nomisSequenceNumber))
    .retrieve()
    .awaitBodyOrNullWhenNotFound()

  suspend fun getByDpsIdOrNull(dpsId: UUID): ImprisonmentStatusMappingDto? = api.prepare(api.getLegalStatusMappingByDpsIdRequestConfig(dpsId))
    .retrieve()
    .awaitBodyOrNullWhenNotFound()

  suspend fun createMapping(mapping: ImprisonmentStatusMappingDto): SuccessOrDuplicate<ImprisonmentStatusMappingDto> = api.prepare(api.createLegalStatusMappingRequestConfig(mapping))
    .retrieve()
    .awaitSuccessOrDuplicate()

  suspend fun createMappings(mappings: List<ImprisonmentStatusMappingDto>): SuccessOrDuplicate<ImprisonmentStatusMappingDto> = api.prepare(api.createLegalStatusMappingsRequestConfig(mappings))
    .retrieve()
    .awaitSuccessOrDuplicate()

  suspend fun deleteByNomisId(nomisBookingId: Long, nomisSequenceNumber: Int) {
    api.prepare(api.deleteLegalStatusMappingByNomisIdRequestConfig(nomisBookingId, nomisSequenceNumber))
      .retrieve()
      .awaitBodilessEntity()
  }

  suspend fun deleteByDpsId(dpsId: UUID) {
    api.prepare(api.deleteLegalStatusMappingByDpsIdRequestConfig(dpsId))
      .retrieve()
      .awaitBodilessEntity()
  }
}
