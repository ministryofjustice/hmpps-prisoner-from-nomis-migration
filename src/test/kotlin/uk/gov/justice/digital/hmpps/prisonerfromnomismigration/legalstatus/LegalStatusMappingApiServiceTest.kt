package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus

import com.github.tomakehurst.wiremock.client.WireMock.deleteRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.equalTo
import com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath
import com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo
import kotlinx.coroutines.test.runTest
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.annotation.Import
import org.springframework.http.HttpStatus.NOT_FOUND
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helper.SpringAPIServiceTest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.DuplicateErrorContentObject
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.DuplicateMappingErrorResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.ImprisonmentStatusMappingDto.MappingType.MIGRATED
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.wiremock.MappingApiExtension
import java.util.UUID

@ExtendWith(MappingApiExtension::class)
@SpringAPIServiceTest
@Import(LegalStatusMappingApiService::class, LegalStatusMappingApiMockServer::class)
class LegalStatusMappingApiServiceTest {
  @Autowired
  private lateinit var apiService: LegalStatusMappingApiService

  @Autowired
  private lateinit var mappingApi: LegalStatusMappingApiMockServer

  private fun duplicateError(existingBookingId: Long, duplicateBookingId: Long, dpsId: UUID) = DuplicateMappingErrorResponse(
    moreInfo = DuplicateErrorContentObject(
      existing = imprisonmentStatusMapping(nomisBookingId = existingBookingId, dpsId = dpsId),
      duplicate = imprisonmentStatusMapping(nomisBookingId = duplicateBookingId, dpsId = dpsId),
    ),
    status = DuplicateMappingErrorResponse.Status._409_CONFLICT,
    errorCode = 1409,
    userMessage = "Duplicate mapping",
  )

  @Nested
  inner class GetByNomisId {
    @Test
    fun `should pass oauth token and return the mapping`() = runTest {
      val dpsId = UUID.randomUUID()
      mappingApi.stubGetByNomisId(nomisBookingId = 12345L, nomisSequenceNumber = 2, mapping = imprisonmentStatusMapping(nomisBookingId = 12345L, nomisSequenceNumber = 2, dpsId = dpsId))

      val mapping = apiService.getByNomisIdOrNull(nomisBookingId = 12345L, nomisSequenceNumber = 2)

      assertThat(mapping!!.dpsId).isEqualTo(dpsId)
      mappingApi.verify(
        getRequestedFor(urlPathEqualTo("/mapping/legal-status/nomis-booking-id/12345/nomis-sequence/2"))
          .withHeader("Authorization", equalTo("Bearer ABCDE")),
      )
    }

    @Test
    fun `should return null if not found`() = runTest {
      mappingApi.stubGetByNomisId(nomisBookingId = 12345L, nomisSequenceNumber = 2, status = NOT_FOUND)

      assertThat(apiService.getByNomisIdOrNull(nomisBookingId = 12345L, nomisSequenceNumber = 2)).isNull()
    }
  }

  @Nested
  inner class GetByDpsId {
    @Test
    fun `should pass oauth token and return the mapping`() = runTest {
      val dpsId = UUID.randomUUID()
      mappingApi.stubGetByDpsId(dpsId, imprisonmentStatusMapping(nomisBookingId = 54321L, dpsId = dpsId))

      val mapping = apiService.getByDpsIdOrNull(dpsId)

      assertThat(mapping!!.nomisBookingId).isEqualTo(54321L)
      mappingApi.verify(
        getRequestedFor(urlPathEqualTo("/mapping/legal-status/dps-id/$dpsId"))
          .withHeader("Authorization", equalTo("Bearer ABCDE")),
      )
    }

    @Test
    fun `should return null if not found`() = runTest {
      val dpsId = UUID.randomUUID()
      mappingApi.stubGetByDpsId(dpsId, status = NOT_FOUND)

      assertThat(apiService.getByDpsIdOrNull(dpsId)).isNull()
    }
  }

  @Nested
  inner class CreateMapping {
    @Test
    fun `should send the mapping and report success`() = runTest {
      val dpsId = UUID.randomUUID()
      mappingApi.stubCreateMapping()

      val result = apiService.createMapping(imprisonmentStatusMapping(nomisBookingId = 12345L, nomisSequenceNumber = 2, dpsId = dpsId))

      assertThat(result.isError).isFalse
      mappingApi.verify(
        postRequestedFor(urlPathEqualTo("/mapping/legal-status"))
          .withHeader("Authorization", equalTo("Bearer ABCDE"))
          .withRequestBody(matchingJsonPath("nomisBookingId", equalTo("12345")))
          .withRequestBody(matchingJsonPath("nomisSequenceNumber", equalTo("2")))
          .withRequestBody(matchingJsonPath("dpsId", equalTo(dpsId.toString())))
          .withRequestBody(matchingJsonPath("mappingType", equalTo("NOMIS_CREATED"))),
      )
    }

    @Test
    fun `should return the duplicate for 409 conflict`() = runTest {
      val dpsId = UUID.randomUUID()
      mappingApi.stubCreateMappingConflict(duplicateError(existingBookingId = 1L, duplicateBookingId = 2L, dpsId = dpsId))

      val result = apiService.createMapping(imprisonmentStatusMapping(nomisBookingId = 2L, dpsId = dpsId))

      assertThat(result.isError).isTrue
      assertThat(result.errorResponse!!.moreInfo.existing!!.nomisBookingId).isEqualTo(1L)
      assertThat(result.errorResponse.moreInfo.duplicate.nomisBookingId).isEqualTo(2L)
    }
  }

  @Nested
  inner class CreateMappings {
    @Test
    fun `should send the mappings and report success`() = runTest {
      mappingApi.stubCreateMappings()

      val result = apiService.createMappings(
        listOf(
          imprisonmentStatusMapping(nomisBookingId = 12345L, nomisSequenceNumber = 1, mappingType = MIGRATED),
          imprisonmentStatusMapping(nomisBookingId = 12345L, nomisSequenceNumber = 2, mappingType = MIGRATED),
        ),
      )

      assertThat(result.isError).isFalse
      mappingApi.verify(
        postRequestedFor(urlPathEqualTo("/mapping/legal-status/batch"))
          .withHeader("Authorization", equalTo("Bearer ABCDE"))
          .withRequestBody(matchingJsonPath("$[0].nomisSequenceNumber", equalTo("1")))
          .withRequestBody(matchingJsonPath("$[1].nomisSequenceNumber", equalTo("2")))
          .withRequestBody(matchingJsonPath("$[0].mappingType", equalTo("MIGRATED"))),
      )
    }

    @Test
    fun `should return the duplicate for 409 conflict`() = runTest {
      val dpsId = UUID.randomUUID()
      mappingApi.stubCreateMappingsConflict(duplicateError(existingBookingId = 1L, duplicateBookingId = 2L, dpsId = dpsId))

      val result = apiService.createMappings(listOf(imprisonmentStatusMapping(nomisBookingId = 2L, dpsId = dpsId)))

      assertThat(result.isError).isTrue
      assertThat(result.errorResponse!!.moreInfo.duplicate.nomisBookingId).isEqualTo(2L)
    }
  }

  @Nested
  inner class DeleteByNomisId {
    @Test
    fun `should delete the mapping`() = runTest {
      mappingApi.stubDeleteByNomisId(nomisBookingId = 12345L, nomisSequenceNumber = 2)

      apiService.deleteByNomisId(nomisBookingId = 12345L, nomisSequenceNumber = 2)

      mappingApi.verify(
        deleteRequestedFor(urlPathEqualTo("/mapping/legal-status/nomis-booking-id/12345/nomis-sequence/2"))
          .withHeader("Authorization", equalTo("Bearer ABCDE")),
      )
    }
  }

  @Nested
  inner class DeleteByDpsId {
    @Test
    fun `should delete the mapping`() = runTest {
      val dpsId = UUID.randomUUID()
      mappingApi.stubDeleteByDpsId(dpsId)

      apiService.deleteByDpsId(dpsId)

      mappingApi.verify(
        deleteRequestedFor(urlPathEqualTo("/mapping/legal-status/dps-id/$dpsId"))
          .withHeader("Authorization", equalTo("Bearer ABCDE")),
      )
    }
  }
}
