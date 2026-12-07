package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus

import com.github.tomakehurst.wiremock.client.WireMock.aResponse
import com.github.tomakehurst.wiremock.client.WireMock.delete
import com.github.tomakehurst.wiremock.client.WireMock.get
import com.github.tomakehurst.wiremock.client.WireMock.post
import com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo
import com.github.tomakehurst.wiremock.matching.RequestPatternBuilder
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Component
import tools.jackson.databind.json.JsonMapper
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.ErrorResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.ImprisonmentStatusMappingDto
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.ImprisonmentStatusMappingDto.MappingType.NOMIS_CREATED
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.wiremock.MappingApiExtension.Companion.mappingApi
import java.util.UUID

@Component
class LegalStatusMappingApiMockServer(private val jsonMapper: JsonMapper) {

  fun stubGetByNomisId(
    nomisBookingId: Long = 12345L,
    nomisSequenceNumber: Int = 1,
    mapping: ImprisonmentStatusMappingDto = imprisonmentStatusMapping(nomisBookingId = nomisBookingId, nomisSequenceNumber = nomisSequenceNumber),
  ) {
    mappingApi.stubFor(
      get(urlPathEqualTo("/mapping/legal-status/nomis-booking-id/$nomisBookingId/nomis-sequence/$nomisSequenceNumber")).willReturn(
        aResponse()
          .withHeader("Content-Type", "application/json")
          .withBody(jsonMapper.writeValueAsString(mapping)),
      ),
    )
  }

  fun stubGetByNomisId(
    nomisBookingId: Long = 12345L,
    nomisSequenceNumber: Int = 1,
    status: HttpStatus,
    error: ErrorResponse = ErrorResponse(status = status.value()),
  ) {
    mappingApi.stubFor(
      get(urlPathEqualTo("/mapping/legal-status/nomis-booking-id/$nomisBookingId/nomis-sequence/$nomisSequenceNumber")).willReturn(
        aResponse()
          .withHeader("Content-Type", "application/json")
          .withStatus(status.value())
          .withBody(jsonMapper.writeValueAsString(error)),
      ),
    )
  }

  fun stubGetByDpsId(
    dpsId: UUID,
    mapping: ImprisonmentStatusMappingDto = imprisonmentStatusMapping(dpsId = dpsId),
  ) {
    mappingApi.stubFor(
      get(urlPathEqualTo("/mapping/legal-status/dps-id/$dpsId")).willReturn(
        aResponse()
          .withHeader("Content-Type", "application/json")
          .withBody(jsonMapper.writeValueAsString(mapping)),
      ),
    )
  }

  fun stubGetByDpsId(
    dpsId: UUID,
    status: HttpStatus,
    error: ErrorResponse = ErrorResponse(status = status.value()),
  ) {
    mappingApi.stubFor(
      get(urlPathEqualTo("/mapping/legal-status/dps-id/$dpsId")).willReturn(
        aResponse()
          .withHeader("Content-Type", "application/json")
          .withStatus(status.value())
          .withBody(jsonMapper.writeValueAsString(error)),
      ),
    )
  }

  fun stubCreateMapping() {
    mappingApi.stubFor(
      post(urlPathEqualTo("/mapping/legal-status")).willReturn(
        aResponse()
          .withHeader("Content-Type", "application/json")
          .withStatus(201),
      ),
    )
  }

  fun stubCreateMappingConflict(error: Any) {
    mappingApi.stubFor(
      post(urlPathEqualTo("/mapping/legal-status")).willReturn(
        aResponse()
          .withHeader("Content-Type", "application/json")
          .withStatus(409)
          .withBody(jsonMapper.writeValueAsString(error)),
      ),
    )
  }

  fun stubCreateMappings() {
    mappingApi.stubFor(
      post(urlPathEqualTo("/mapping/legal-status/batch")).willReturn(
        aResponse()
          .withHeader("Content-Type", "application/json")
          .withStatus(201),
      ),
    )
  }

  fun stubCreateMappingsConflict(error: Any) {
    mappingApi.stubFor(
      post(urlPathEqualTo("/mapping/legal-status/batch")).willReturn(
        aResponse()
          .withHeader("Content-Type", "application/json")
          .withStatus(409)
          .withBody(jsonMapper.writeValueAsString(error)),
      ),
    )
  }

  fun stubDeleteByNomisId(nomisBookingId: Long = 12345L, nomisSequenceNumber: Int = 1) {
    mappingApi.stubFor(
      delete(urlPathEqualTo("/mapping/legal-status/nomis-booking-id/$nomisBookingId/nomis-sequence/$nomisSequenceNumber")).willReturn(
        aResponse()
          .withHeader("Content-Type", "application/json")
          .withStatus(204),
      ),
    )
  }

  fun stubDeleteByDpsId(dpsId: UUID) {
    mappingApi.stubFor(
      delete(urlPathEqualTo("/mapping/legal-status/dps-id/$dpsId")).willReturn(
        aResponse()
          .withHeader("Content-Type", "application/json")
          .withStatus(204),
      ),
    )
  }

  fun verify(pattern: RequestPatternBuilder) = mappingApi.verify(pattern)

  fun verify(count: Int, pattern: RequestPatternBuilder) = mappingApi.verify(count, pattern)
}

fun imprisonmentStatusMapping(
  nomisBookingId: Long = 12345L,
  nomisSequenceNumber: Int = 1,
  dpsId: UUID = UUID.randomUUID(),
  mappingType: ImprisonmentStatusMappingDto.MappingType = NOMIS_CREATED,
) = ImprisonmentStatusMappingDto(
  nomisBookingId = nomisBookingId,
  nomisSequenceNumber = nomisSequenceNumber,
  dpsId = dpsId,
  mappingType = mappingType,
)
