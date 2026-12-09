package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.movements.release

import kotlinx.coroutines.reactive.awaitFirstOrDefault
import kotlinx.coroutines.reactor.awaitSingle
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.core.ParameterizedTypeReference
import org.springframework.stereotype.Service
import org.springframework.web.reactive.function.client.WebClient
import org.springframework.web.reactive.function.client.WebClientResponseException
import org.springframework.web.reactive.function.client.bodyToMono
import reactor.core.publisher.Mono
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.SuccessOrDuplicate
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.awaitBodyOrNullWhenNotFound
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.awaitSuccessOrDuplicate
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.integration.history.CreateMappingResult
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.integration.history.DuplicateErrorResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.integration.history.MigrationMapping
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.api.ReleaseDetailsMappingResourceApi
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.api.ReleaseDetailsMigrationResourceApi
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.ReleaseDetailsBookingMappingDto
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.ReleaseDetailsMappingDto
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.ReleaseDetailsMappingsDto

@Service
class ReleaseScheduleMappingApiService(@Qualifier("releaseScheduleMappingApiWebClient") webClient: WebClient) : MigrationMapping<ReleaseDetailsMappingsDto>(domainUrl = "/mapping/release-schedule", webClient) {

  private val releaseDetailsApi = ReleaseDetailsMappingResourceApi(webClient)
  private val releaseDetailsMigrationApi = ReleaseDetailsMigrationResourceApi(webClient)

  suspend fun getReleaseDetailsMappingOrNull(nomisBookingId: Long): ReleaseDetailsMappingDto? = releaseDetailsApi.prepare(releaseDetailsApi.getReleaseDetailsMappingByNomisBookingIdRequestConfig(nomisBookingId))
    .retrieve()
    .awaitBodyOrNullWhenNotFound()

  suspend fun upsertReleaseDetailsMapping(mapping: ReleaseDetailsMappingDto): SuccessOrDuplicate<ReleaseDetailsMappingDto> = releaseDetailsApi.prepare(releaseDetailsApi.upsertReleaseDetailsMappingRequestConfig(mapping))
    .retrieve()
    .awaitSuccessOrDuplicate()

  suspend fun getMappings(bookingIds: List<Long>): List<ReleaseDetailsBookingMappingDto> = releaseDetailsMigrationApi.getReleaseDetailsMappingsByBookingIds(bookingIds).awaitSingle()

  override suspend fun createMapping(
    mapping: ReleaseDetailsMappingsDto,
    errorJavaClass: ParameterizedTypeReference<DuplicateErrorResponse<ReleaseDetailsMappingsDto>>,
  ): CreateMappingResult<ReleaseDetailsMappingsDto> = releaseDetailsMigrationApi.prepare(releaseDetailsMigrationApi.createReleaseDetailsMigrationMappingsRequestConfig(mapping))
    .retrieve()
    .bodyToMono<Unit>()
    .map { CreateMappingResult<ReleaseDetailsMappingsDto>() }
    .onErrorResume(WebClientResponseException.Conflict::class.java) {
      Mono.just(CreateMappingResult(it.getResponseBodyAs(errorJavaClass)))
    }
    .awaitFirstOrDefault(CreateMappingResult())
}
