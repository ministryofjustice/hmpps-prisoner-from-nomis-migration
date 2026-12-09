package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.movements.release

import com.github.tomakehurst.wiremock.client.WireMock
import com.github.tomakehurst.wiremock.client.WireMock.aResponse
import com.github.tomakehurst.wiremock.client.WireMock.get
import com.github.tomakehurst.wiremock.client.WireMock.post
import com.github.tomakehurst.wiremock.client.WireMock.put
import com.github.tomakehurst.wiremock.matching.RequestPatternBuilder
import com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Component
import tools.jackson.databind.json.JsonMapper
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.ErrorResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.ReleaseDetailsBookingMappingDto
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.ReleaseDetailsMappingDto
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.ReleaseDetailsMappingDto.MappingType.NOMIS_CREATED
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.ReleaseDetailsMappingsDto
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.wiremock.MappingApiExtension
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.wiremock.MappingApiExtension.Companion.mappingApi
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.wiremock.getRequestBodies
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.wiremock.getRequestBody
import java.util.*

@Component
class ReleaseScheduleMappingApiMockServer(private val jsonMapper: JsonMapper) {
  companion object {
    inline fun <reified T> getRequestBody(pattern: RequestPatternBuilder): T = mappingApi.getRequestBody(pattern, jsonMapper = MappingApiExtension.jsonMapper)

    inline fun <reified T> getRequestBodies(pattern: RequestPatternBuilder): List<T> = mappingApi.getRequestBodies(pattern, jsonMapper = MappingApiExtension.jsonMapper)
  }

  fun stubGetReleaseDetailsMapping(
    nomisBookingId: Long = 12345L,
    dpsId: UUID = UUID.randomUUID(),
  ) {
    mappingApi.stubFor(
      get("/mapping/release-schedule/nomis-id/$nomisBookingId").willReturn(
        aResponse()
          .withHeader("Content-Type", "application/json")
          .withBody(jsonMapper.writeValueAsString(releaseDetailsMapping(nomisBookingId, dpsId))),
      ),
    )
  }

  fun stubGetReleaseDetailsMapping(
    nomisBookingId: Long = 12345L,
    status: HttpStatus,
    error: ErrorResponse = ErrorResponse(status = status.value()),
  ) {
    mappingApi.stubFor(
      get("/mapping/release-schedule/nomis-id/$nomisBookingId").willReturn(
        aResponse()
          .withHeader("Content-Type", "application/json")
          .withStatus(status.value())
          .withBody(jsonMapper.writeValueAsString(error)),
      ),
    )
  }

  fun stubUpsertReleaseDetailsMapping() {
    mappingApi.stubFor(
      put("/mapping/release-schedule").willReturn(
        aResponse()
          .withHeader("Content-Type", "application/json")
          .withStatus(200),
      ),
    )
  }

  fun stubUpsertReleaseDetailsMappingFailureFollowedBySuccess() = mappingApi.stubMappingCreateFailureFollowedBySuccess("/mapping/release-schedule", WireMock::put)

  fun stubUpsertReleaseDetailsMappingConflict(error: Any) {
    mappingApi.stubFor(
      put("/mapping/release-schedule").willReturn(
        aResponse()
          .withHeader("Content-Type", "application/json")
          .withStatus(409)
          .withBody(jsonMapper.writeValueAsString(error)),
      ),
    )
  }

  fun stubUpsertReleaseDetailsMappingFailureFollowedByConflict(error: Any) {
    mappingApi.stubFor(
      put("/mapping/release-schedule")
        .inScenario("Failure then conflict")
        .whenScenarioStateIs(STARTED)
        .willReturn(aResponse().withStatus(500).withHeader("Content-Type", "application/json"))
        .willSetStateTo("Conflict"),
    )
    mappingApi.stubFor(
      put("/mapping/release-schedule")
        .inScenario("Failure then conflict")
        .whenScenarioStateIs("Conflict")
        .willReturn(
          aResponse()
            .withHeader("Content-Type", "application/json")
            .withStatus(409)
            .withBody(jsonMapper.writeValueAsString(error)),
        ),
    )
  }

  fun stubCreateReleaseDetailsMigrationMappings() {
    mappingApi.stubFor(
      put("/mapping/release-schedule/migrate").willReturn(
        aResponse()
          .withHeader("Content-Type", "application/json")
          .withStatus(201),
      ),
    )
  }

  fun stubCreateReleaseDetailsMigrationMappingsFailureFollowedBySuccess() = mappingApi.stubMappingCreateFailureFollowedBySuccess("/mapping/release-schedule/migrate", WireMock::put)

  fun stubCreateReleaseDetailsMigrationMappingsConflict(error: Any) {
    mappingApi.stubFor(
      put("/mapping/release-schedule/migrate").willReturn(
        aResponse()
          .withHeader("Content-Type", "application/json")
          .withStatus(409)
          .withBody(jsonMapper.writeValueAsString(error)),
      ),
    )
  }

  fun stubGetReleaseDetailsMappingsByBookingIds(response: List<ReleaseDetailsBookingMappingDto> = emptyList()) {
    mappingApi.stubFor(
      post("/mapping/release-schedule/nomis-booking-ids/get-list").willReturn(
        aResponse()
          .withHeader("Content-Type", "application/json")
          .withBody(jsonMapper.writeValueAsString(response)),
      ),
    )
  }

  fun stubGetReleaseDetailsMappingsByBookingIds(status: HttpStatus) {
    mappingApi.stubFor(
      post("/mapping/release-schedule/nomis-booking-ids/get-list").willReturn(
        aResponse()
          .withHeader("Content-Type", "application/json")
          .withStatus(status.value())
          .withBody(jsonMapper.writeValueAsString(ErrorResponse(status = status.value()))),
      ),
    )
  }

  fun verify(pattern: RequestPatternBuilder) = mappingApi.verify(pattern)

  fun verify(count: Int, pattern: RequestPatternBuilder) = mappingApi.verify(count, pattern)
}

fun releaseDetailsMapping(
  nomisBookingId: Long = 12345L,
  dpsId: UUID = UUID.randomUUID(),
) = ReleaseDetailsMappingDto(
  nomisBookingId = nomisBookingId,
  dpsId = dpsId,
  mappingType = NOMIS_CREATED,
)

fun releaseDetailsMappings(
  offenderNo: String = "A1234BC",
  nomisBookingId: Long = 12345L,
  dpsId: UUID = UUID.randomUUID(),
  migrationId: String = "2020-01-01T11:10:00",
) = ReleaseDetailsMappingsDto(
  offenderNo = offenderNo,
  migrationId = migrationId,
  bookings = listOf(ReleaseDetailsBookingMappingDto(bookingId = nomisBookingId, dpsId = dpsId)),
)
