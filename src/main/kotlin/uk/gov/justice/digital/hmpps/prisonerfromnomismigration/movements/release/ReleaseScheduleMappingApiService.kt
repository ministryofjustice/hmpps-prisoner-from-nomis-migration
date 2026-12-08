package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.movements.release

import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Service
import org.springframework.web.reactive.function.client.WebClient
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.SuccessOrDuplicate
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.awaitBodyOrNullWhenNotFound
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.awaitSuccessOrDuplicate
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.api.ReleaseDetailsMappingResourceApi
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.api.ReleaseDetailsMigrationResourceApi
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.ReleaseDetailsMappingDto
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.ReleaseDetailsMappingsDto

@Service
class ReleaseScheduleMappingApiService(@Qualifier("releaseScheduleMappingApiWebClient") webClient: WebClient) {

  private val releaseDetailsApi = ReleaseDetailsMappingResourceApi(webClient)
  private val releaseDetailsMigrationApi = ReleaseDetailsMigrationResourceApi(webClient)

  suspend fun getReleaseDetailsMappingOrNull(nomisBookingId: Long): ReleaseDetailsMappingDto? = releaseDetailsApi.prepare(releaseDetailsApi.getReleaseDetailsMappingByNomisBookingIdRequestConfig(nomisBookingId))
    .retrieve()
    .awaitBodyOrNullWhenNotFound()

  suspend fun upsertReleaseDetailsMapping(mapping: ReleaseDetailsMappingDto): SuccessOrDuplicate<ReleaseDetailsMappingDto> = releaseDetailsApi.prepare(releaseDetailsApi.upsertReleaseDetailsMappingRequestConfig(mapping))
    .retrieve()
    .awaitSuccessOrDuplicate()

  suspend fun createReleaseDetailsMigrationMappings(mappings: ReleaseDetailsMappingsDto): SuccessOrDuplicate<ReleaseDetailsMappingsDto> = releaseDetailsMigrationApi.prepare(releaseDetailsMigrationApi.createReleaseDetailsMigrationMappingsRequestConfig(mappings))
    .retrieve()
    .awaitSuccessOrDuplicate()
}
