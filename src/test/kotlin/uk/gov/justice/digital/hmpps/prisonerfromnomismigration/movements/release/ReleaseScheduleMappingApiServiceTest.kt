package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.movements.release

import com.github.tomakehurst.wiremock.client.WireMock.equalTo
import com.github.tomakehurst.wiremock.client.WireMock.equalToJson
import com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath
import com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.putRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo
import kotlinx.coroutines.test.runTest
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.annotation.Import
import org.springframework.core.ParameterizedTypeReference
import org.springframework.http.HttpStatus.NOT_FOUND
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helper.SpringAPIServiceTest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.integration.history.DuplicateErrorResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.DuplicateErrorContentObject
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.DuplicateMappingErrorResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.ReleaseDetailsBookingMappingDto
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.ReleaseDetailsMappingsDto
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.wiremock.MappingApiExtension
import java.util.*

@ExtendWith(MappingApiExtension::class)
@SpringAPIServiceTest
@Import(ReleaseScheduleMappingApiService::class, ReleaseScheduleMappingApiMockServer::class, ReleaseScheduleConfiguration::class)
class ReleaseScheduleMappingApiServiceTest {
  private val errorType = object : ParameterizedTypeReference<DuplicateErrorResponse<ReleaseDetailsMappingsDto>>() {}

  @Autowired
  private lateinit var apiService: ReleaseScheduleMappingApiService

  @Autowired
  private lateinit var mappingApi: ReleaseScheduleMappingApiMockServer

  @Nested
  inner class GetReleaseDetailsMapping {
    @Test
    fun `should return null if not found`() = runTest {
      mappingApi.stubGetReleaseDetailsMapping(nomisBookingId = 12345L, status = NOT_FOUND)

      assertThat(apiService.getReleaseDetailsMappingOrNull(12345L)).isNull()

      mappingApi.verify(getRequestedFor(urlPathEqualTo("/mapping/release-schedule/nomis-id/12345")))
    }
  }

  @Nested
  inner class GetMappings {
    @Test
    fun `should send the booking ids and return the mappings`() = runTest {
      val mappings = listOf(ReleaseDetailsBookingMappingDto(bookingId = 12345L, dpsId = UUID.randomUUID()))
      mappingApi.stubGetReleaseDetailsMappingsByBookingIds(mappings)

      assertThat(apiService.getMappings(listOf(12345L, 12346L))).isEqualTo(mappings)

      mappingApi.verify(
        postRequestedFor(urlPathEqualTo("/mapping/release-schedule/nomis-booking-ids/get-list"))
          .withRequestBody(equalToJson("[12345, 12346]")),
      )
    }
  }

  @Nested
  inner class UpsertReleaseDetailsMapping {
    @Test
    fun `should send the mapping and report success`() = runTest {
      val dpsId = UUID.randomUUID()
      mappingApi.stubUpsertReleaseDetailsMapping()

      val result = apiService.upsertReleaseDetailsMapping(releaseDetailsMapping(nomisBookingId = 12345L, dpsId = dpsId))

      assertThat(result.isError).isFalse
      mappingApi.verify(
        putRequestedFor(urlPathEqualTo("/mapping/release-schedule"))
          .withRequestBody(matchingJsonPath("nomisBookingId", equalTo("12345")))
          .withRequestBody(matchingJsonPath("dpsId", equalTo(dpsId.toString())))
          .withRequestBody(matchingJsonPath("mappingType", equalTo("NOMIS_CREATED"))),
      )
    }

    @Test
    fun `should return the duplicate for 409 conflict`() = runTest {
      val dpsId = UUID.randomUUID()
      mappingApi.stubUpsertReleaseDetailsMappingConflict(
        error = DuplicateMappingErrorResponse(
          moreInfo = DuplicateErrorContentObject(
            existing = releaseDetailsMapping(nomisBookingId = 1L, dpsId = dpsId),
            duplicate = releaseDetailsMapping(nomisBookingId = 2L, dpsId = dpsId),
          ),
          status = DuplicateMappingErrorResponse.Status._409_CONFLICT,
          errorCode = 1409,
          userMessage = "Duplicate mapping",
        ),
      )

      val result = apiService.upsertReleaseDetailsMapping(releaseDetailsMapping(nomisBookingId = 2L, dpsId = dpsId))

      assertThat(result.isError).isTrue
      assertThat(result.errorResponse!!.moreInfo.existing!!.nomisBookingId).isEqualTo(1L)
      assertThat(result.errorResponse.moreInfo.duplicate.nomisBookingId).isEqualTo(2L)
    }
  }

  @Nested
  inner class CreateMapping {
    @Test
    fun `should send the mappings and report success`() = runTest {
      val dpsId = UUID.randomUUID()
      mappingApi.stubCreateReleaseDetailsMigrationMappings()

      val result = apiService.createMapping(
        releaseDetailsMappings(offenderNo = "A1234BC", nomisBookingId = 12345L, dpsId = dpsId, migrationId = "2020-01-01T11:10:00"),
        errorType,
      )

      assertThat(result.isError).isFalse
      mappingApi.verify(
        putRequestedFor(urlPathEqualTo("/mapping/release-schedule/migrate"))
          .withRequestBody(matchingJsonPath("offenderNo", equalTo("A1234BC")))
          .withRequestBody(matchingJsonPath("migrationId", equalTo("2020-01-01T11:10:00")))
          .withRequestBody(matchingJsonPath("bookings[0].bookingId", equalTo("12345")))
          .withRequestBody(matchingJsonPath("bookings[0].dpsId", equalTo(dpsId.toString()))),
      )
    }

    @Test
    fun `should return the duplicate for 409 conflict`() = runTest {
      val dpsId = UUID.randomUUID()
      mappingApi.stubCreateReleaseDetailsMigrationMappingsConflict(
        error = DuplicateMappingErrorResponse(
          moreInfo = DuplicateErrorContentObject(
            existing = releaseDetailsMappings(nomisBookingId = 1L, dpsId = dpsId),
            duplicate = releaseDetailsMappings(nomisBookingId = 2L, dpsId = dpsId),
          ),
          status = DuplicateMappingErrorResponse.Status._409_CONFLICT,
          errorCode = 1409,
          userMessage = "Duplicate mapping",
        ),
      )

      val result = apiService.createMapping(releaseDetailsMappings(nomisBookingId = 2L, dpsId = dpsId), errorType)

      assertThat(result.isError).isTrue
      assertThat(result.errorResponse!!.moreInfo.existing!!.bookings.single().bookingId).isEqualTo(1L)
      assertThat(result.errorResponse.moreInfo.duplicate.bookings.single().bookingId).isEqualTo(2L)
    }
  }
}
