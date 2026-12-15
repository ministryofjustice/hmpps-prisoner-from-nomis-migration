package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson

import com.github.tomakehurst.wiremock.client.WireMock.deleteRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.equalTo
import com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.putRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo
import kotlinx.coroutines.test.runTest
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.annotation.Import
import org.springframework.http.HttpStatus
import org.springframework.http.HttpStatus.BAD_REQUEST
import org.springframework.web.reactive.function.client.WebClientResponseException
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.CorePersonCprApiExtension.Companion.cprCorePersonServer
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.NomisIdentifierId
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.PrisonIdentifier
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.SyncPrisonAddress
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.SyncPrisonAddressUsage
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.SyncPrisonAddressesAndContactsRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.SyncPrisonAlias
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.SyncPrisonAliasesAndIdentifiersRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.SyncPrisonContact
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.SyncPrisonIdentifiersRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.SyncPrisonMerge
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.SyncPrisonReligionHistory
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.SyncPrisonReligionRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.SyncPrisonReligionUpdateRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.SysconAddressUsageMapping
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.SysconAliasMapping
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.SysconIdentifierMapping
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helper.SpringAPIServiceTest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.wiremock.withRequestBodyJsonPath
import java.time.LocalDate
import java.time.LocalDateTime

@ExtendWith(CorePersonCprApiExtension::class)
@SpringAPIServiceTest
@Import(CorePersonCprApiService::class, CorePersonConfiguration::class)
class CorePersonCprApiServiceTest(@Autowired private val apiService: CorePersonCprApiService) {

  @Nested
  inner class MigrateCorePersonAddresses {
    @Test
    fun `will call the sync endpoint`() = runTest {
      cprCorePersonServer.stubMigrateAddressesAndContacts("A1234BC")

      apiService.migrateCorePersonAddressesAndContacts("A1234BC", prisonAddressesRequest())

      cprCorePersonServer.verify(
        postRequestedFor(urlPathEqualTo("/syscon-sync/addresses-contacts/A1234BC"))
          .withRequestBodyJsonPath("addresses[0].nomisAddressId", equalTo("12345")),
      )
    }

    @Test
    fun `should throw if bad request`() = runTest {
      cprCorePersonServer.stubMigrateAddressesAndContacts("A1234BC", status = BAD_REQUEST)

      assertThrows<WebClientResponseException.BadRequest> {
        apiService.migrateCorePersonAddressesAndContacts("A1234BC", prisonAddressesRequest())
      }
    }
  }

  @Nested
  inner class MigrateCorePersonAliasesAndIdentifiers {
    @Test
    fun `will call the sync endpoint`() = runTest {
      cprCorePersonServer.stubMigrateAliasesAndIdentifiers("A1234BC")

      apiService.migrateCorePersonAliasesAndIdentifiers("A1234BC", prisonAliasesRequest())

      cprCorePersonServer.verify(
        postRequestedFor(urlPathEqualTo("/syscon-sync/aliases-identifiers/A1234BC"))
          .withRequestBodyJsonPath("aliases[0].nomisOffenderId", equalTo("12345"))
          .withRequestBodyJsonPath("aliases[0].isPrimary", equalTo("true"))
          .withRequestBodyJsonPath("aliases[0].identifiers[0].nomisIdentifierId.nomisOffenderId", equalTo("12345"))
          .withRequestBodyJsonPath("aliases[0].identifiers[0].nomisIdentifierId.nomisSequence", equalTo("1"))
          .withRequestBodyJsonPath("aliases[0].identifiers[0].type", equalTo("PNC"))
          .withRequestBodyJsonPath("aliases[0].identifiers[0].value", equalTo("20/0071818T")),
      )
    }

    @Test
    fun `will return the mappings`() = runTest {
      cprCorePersonServer.stubMigrateAliasesAndIdentifiers(
        "A1234BC",
        aliasMappings = listOf(
          SysconAliasMapping(
            nomisOffenderId = 12345,
            cprAliasId = "cpr-alias-1",
            identifierMappings = listOf(
              SysconIdentifierMapping(
                nomisIdentifierId = NomisIdentifierId(nomisOffenderId = 12345, nomisSequence = 1),
                cprIdentifierId = "cpr-identifier-1",
              ),
            ),
          ),
        ),
      )

      val response = apiService.migrateCorePersonAliasesAndIdentifiers("A1234BC", prisonAliasesRequest())

      assertThat(response.prisonNumber).isEqualTo("A1234BC")
      assertThat(response.aliasesMappings.single().cprAliasId).isEqualTo("cpr-alias-1")
      assertThat(response.aliasesMappings.single().identifierMappings.single().cprIdentifierId).isEqualTo("cpr-identifier-1")
      assertThat(response.aliasesMappings.single().identifierMappings.single().nomisIdentifierId.nomisSequence).isEqualTo(1)
    }

    @Test
    fun `should throw if bad request`() = runTest {
      cprCorePersonServer.stubMigrateAliasesAndIdentifiers("A1234BC", status = BAD_REQUEST)

      assertThrows<WebClientResponseException.BadRequest> {
        apiService.migrateCorePersonAliasesAndIdentifiers("A1234BC", prisonAliasesRequest())
      }
    }
  }

  @Nested
  inner class SyncReplaceIdentifiers {
    @Test
    fun `will call the sync endpoint`() = runTest {
      cprCorePersonServer.stubSyncReplaceIdentifiers("A1234BC", "cpr-alias-1")

      apiService.syncReplaceIdentifiers("A1234BC", "cpr-alias-1", prisonIdentifiersRequest())

      cprCorePersonServer.verify(
        putRequestedFor(urlPathEqualTo("/syscon-sync/person/A1234BC/alias/cpr-alias-1/identifiers"))
          .withRequestBodyJsonPath("identifiers[0].nomisIdentifierId.nomisOffenderId", equalTo("12345"))
          .withRequestBodyJsonPath("identifiers[0].nomisIdentifierId.nomisSequence", equalTo("1"))
          .withRequestBodyJsonPath("identifiers[0].cprIdentifierId", equalTo("cpr-identifier-1"))
          .withRequestBodyJsonPath("identifiers[0].type", equalTo("PNC"))
          .withRequestBodyJsonPath("identifiers[0].value", equalTo("20/0071818T")),
      )
    }

    @Test
    fun `will return the mappings`() = runTest {
      cprCorePersonServer.stubSyncReplaceIdentifiers(
        "A1234BC",
        "cpr-alias-1",
        identifierMappings = listOf(
          SysconIdentifierMapping(
            nomisIdentifierId = NomisIdentifierId(nomisOffenderId = 12345, nomisSequence = 1),
            cprIdentifierId = "cpr-identifier-1",
          ),
        ),
      )

      val response = apiService.syncReplaceIdentifiers("A1234BC", "cpr-alias-1", prisonIdentifiersRequest())

      assertThat(response.prisonNumber).isEqualTo("A1234BC")
      assertThat(response.identifiersMappings.single().cprIdentifierId).isEqualTo("cpr-identifier-1")
      assertThat(response.identifiersMappings.single().nomisIdentifierId).isEqualTo(NomisIdentifierId(nomisOffenderId = 12345, nomisSequence = 1))
    }

    @Test
    fun `should throw if bad request`() = runTest {
      cprCorePersonServer.stubSyncReplaceIdentifiers("A1234BC", "cpr-alias-1", status = BAD_REQUEST)

      assertThrows<WebClientResponseException.BadRequest> {
        apiService.syncReplaceIdentifiers("A1234BC", "cpr-alias-1", prisonIdentifiersRequest())
      }
    }
  }

  @Nested
  inner class SyncCreateAlias {
    @Test
    fun `will call the sync endpoint and return the alias mapping`() = runTest {
      cprCorePersonServer.stubSyncCreateAlias("A1234BC", nomisOffenderId = 12345, cprAliasId = "cpr-alias-1")

      val response = apiService.syncCreateAlias("A1234BC", prisonAliasesRequest().aliases.first())

      assertThat(response.nomisOffenderId).isEqualTo(12345)
      assertThat(response.cprAliasId).isEqualTo("cpr-alias-1")
      cprCorePersonServer.verify(
        postRequestedFor(urlPathEqualTo("/syscon-sync/person/A1234BC/alias"))
          .withRequestBodyJsonPath("nomisOffenderId", equalTo("12345"))
          .withRequestBodyJsonPath("firstName", equalTo("JOHN"))
          .withRequestBodyJsonPath("lastName", equalTo("SMITH"))
          .withRequestBodyJsonPath("isPrimary", equalTo("true")),
      )
    }

    @Test
    fun `should throw if bad request`() = runTest {
      cprCorePersonServer.stubSyncCreateAlias("A1234BC", status = BAD_REQUEST)

      assertThrows<WebClientResponseException.BadRequest> {
        apiService.syncCreateAlias("A1234BC", prisonAliasesRequest().aliases.first())
      }
    }
  }

  @Nested
  inner class SyncUpdateAlias {
    @Test
    fun `will call the sync endpoint`() = runTest {
      cprCorePersonServer.stubSyncUpdateAlias("A1234BC", "cpr-alias-1")

      apiService.syncUpdateAlias("A1234BC", "cpr-alias-1", prisonAliasesRequest().aliases.first().copy(cprAliasId = "cpr-alias-1"))

      cprCorePersonServer.verify(
        putRequestedFor(urlPathEqualTo("/syscon-sync/person/A1234BC/alias/cpr-alias-1"))
          .withRequestBodyJsonPath("nomisOffenderId", equalTo("12345"))
          .withRequestBodyJsonPath("cprAliasId", equalTo("cpr-alias-1"))
          .withRequestBodyJsonPath("firstName", equalTo("JOHN")),
      )
    }

    @Test
    fun `should throw if not found`() = runTest {
      cprCorePersonServer.stubSyncUpdateAlias("A1234BC", "cpr-alias-1", status = HttpStatus.NOT_FOUND)

      assertThrows<WebClientResponseException.NotFound> {
        apiService.syncUpdateAlias("A1234BC", "cpr-alias-1", prisonAliasesRequest().aliases.first())
      }
    }
  }

  @Nested
  inner class SyncDeleteAlias {
    @Test
    fun `will call the sync endpoint`() = runTest {
      cprCorePersonServer.stubSyncDeleteAlias("A1234BC", "cpr-alias-1")

      apiService.syncDeleteAlias("A1234BC", "cpr-alias-1")

      cprCorePersonServer.verify(
        deleteRequestedFor(urlPathEqualTo("/syscon-sync/person/A1234BC/alias/cpr-alias-1")),
      )
    }

    @Test
    fun `should throw if server error`() = runTest {
      cprCorePersonServer.stubSyncDeleteAlias("A1234BC", "cpr-alias-1", status = HttpStatus.INTERNAL_SERVER_ERROR)

      assertThrows<WebClientResponseException.InternalServerError> {
        apiService.syncDeleteAlias("A1234BC", "cpr-alias-1")
      }
    }
  }

  @Nested
  inner class SyncDelete {
    @Test
    fun `will call the sync endpoint`() = runTest {
      cprCorePersonServer.stubSyncDelete("A1234BC")

      apiService.syncDelete("A1234BC")

      cprCorePersonServer.verify(
        deleteRequestedFor(urlPathEqualTo("/syscon-sync/person/A1234BC")),
      )
    }

    @Test
    fun `should throw if server error`() = runTest {
      cprCorePersonServer.stubSyncDelete("A1234BC", status = HttpStatus.INTERNAL_SERVER_ERROR)

      assertThrows<WebClientResponseException.InternalServerError> {
        apiService.syncDelete("A1234BC")
      }
    }
  }

  @Nested
  inner class MigrateCorePersonReligion {
    @Test
    fun `will call the migrate endpoint`() = runTest {
      cprCorePersonServer.stubMigrateCorePersonReligion("A1234BC")

      apiService.migrateCorePersonReligion("A1234BC", SyncPrisonReligionRequest(religions = listOf(prisonReligionRequest())))

      cprCorePersonServer.verify(
        postRequestedFor(urlPathEqualTo("/syscon-sync/religion/A1234BC"))
          .withRequestBodyJsonPath("religions[0].nomisReligionId", equalTo("1"))
          .withRequestBodyJsonPath("religions[0].religionCode", equalTo("BAPT")),
      )
    }

    @Test
    fun `will return the mappings`() = runTest {
      cprCorePersonServer.stubMigrateCorePersonReligion("A1234BC", nomisId = 1, cprId = "cpr-religion-1")

      val response = apiService.migrateCorePersonReligion("A1234BC", SyncPrisonReligionRequest(religions = listOf(prisonReligionRequest())))

      assertThat(response.prisonNumber).isEqualTo("A1234BC")
      assertThat(response.religionMappings.single().nomisReligionId).isEqualTo("1")
      assertThat(response.religionMappings.single().cprReligionId).isEqualTo("cpr-religion-1")
    }
  }

  @Nested
  inner class SyncCreateOffenderBelief {
    @Test
    fun `will call the sync endpoint`() = runTest {
      cprCorePersonServer.stubSyncCreateOffenderBelief("A1234BC")

      apiService.syncCreateOffenderBelief("A1234BC", prisonReligionRequest())

      cprCorePersonServer.verify(
        postRequestedFor(urlPathEqualTo("/syscon-sync/person/A1234BC/religion"))
          .withRequestBodyJsonPath("nomisReligionId", equalTo("1")),
      )
    }

    @Test
    fun `should throw if bad request`() = runTest {
      cprCorePersonServer.stubSyncCreateOffenderBelief("A1234BC", status = BAD_REQUEST)

      assertThrows<WebClientResponseException.BadRequest> {
        apiService.syncCreateOffenderBelief("A1234BC", prisonReligionRequest())
      }
    }
  }

  @Nested
  inner class SyncUpdateOffenderBelief {
    @Test
    fun `will call the sync endpoint`() = runTest {
      cprCorePersonServer.stubSyncUpdateOffenderBelief("A1234BC")

      apiService.syncUpdateOffenderBelief("A1234BC", "cprId", prisonReligionUpdateRequest())

      cprCorePersonServer.verify(
        putRequestedFor(urlPathEqualTo("/syscon-sync/person/A1234BC/religion/cprId"))
          .withRequestBodyJsonPath("comments", equalTo("This is a comment")),
      )
    }

    @Test
    fun `should throw if bad request`() = runTest {
      cprCorePersonServer.stubSyncUpdateOffenderBelief("A1234BC", status = BAD_REQUEST)

      assertThrows<WebClientResponseException.BadRequest> {
        apiService.syncUpdateOffenderBelief("A1234BC", "cprId", prisonReligionUpdateRequest())
      }
    }
  }

  @Nested
  inner class SyncCreateContact {
    @Test
    fun `will call the sync endpoint and return the contact mapping`() = runTest {
      cprCorePersonServer.stubSyncCreateEmail(
        prisonNumber = "A1234BC",
        response = CorePersonCprApiMockServer.syncCorePersonEmailResponse(nomisContactId = 12345, cprContactId = "cprContactId"),
      )

      val response = apiService.syncCreateContact("A1234BC", prisonPhoneRequest())

      assertThat(response.nomisContactId).isEqualTo(12345)
      assertThat(response.cprContactId).isEqualTo("cprContactId")
      cprCorePersonServer.verify(
        postRequestedFor(urlPathEqualTo("/syscon-sync/person/A1234BC/contact"))
          .withRequestBodyJsonPath("nomisContactId", equalTo("12345"))
          .withRequestBodyJsonPath("type", equalTo("MOBILE")),
      )
    }

    @Test
    fun `should throw if bad request`() = runTest {
      cprCorePersonServer.stubSyncCreateEmail("A1234BC", status = BAD_REQUEST)

      assertThrows<WebClientResponseException.BadRequest> {
        apiService.syncCreateContact("A1234BC", prisonPhoneRequest())
      }
    }
  }

  @Nested
  inner class SyncUpdateContact {
    @Test
    fun `will call the sync endpoint`() = runTest {
      cprCorePersonServer.stubSyncUpdateEmail("A1234BC", "cprContactId")

      apiService.syncUpdateContact("A1234BC", "cprContactId", prisonPhoneRequest())

      cprCorePersonServer.verify(
        putRequestedFor(urlPathEqualTo("/syscon-sync/person/A1234BC/contact/cprContactId"))
          .withRequestBodyJsonPath("nomisContactId", equalTo("12345"))
          .withRequestBodyJsonPath("type", equalTo("MOBILE")),
      )
    }
  }

  @Nested
  inner class SyncDeleteContact {
    @Test
    fun `will call the sync endpoint`() = runTest {
      cprCorePersonServer.stubSyncDeleteEmail("A1234BC", "cprContactId")

      apiService.syncDeleteContact("A1234BC", "cprContactId")

      cprCorePersonServer.verify(
        deleteRequestedFor(urlPathEqualTo("/syscon-sync/person/A1234BC/contact/cprContactId")),
      )
    }
  }

  @Nested
  inner class SyncCreateAddressContact {
    @Test
    fun `will call the sync endpoint and return the contact mapping`() = runTest {
      cprCorePersonServer.stubSyncCreateAddressContact(
        prisonNumber = "A1234BC",
        cprAddressId = "cprAddressId",
        response = CorePersonCprApiMockServer.syncCorePersonEmailResponse(nomisContactId = 12345, cprContactId = "cprContactId"),
      )

      val response = apiService.syncCreateAddressContact("A1234BC", "cprAddressId", prisonPhoneRequest())

      assertThat(response.nomisContactId).isEqualTo(12345)
      assertThat(response.cprContactId).isEqualTo("cprContactId")
      cprCorePersonServer.verify(
        postRequestedFor(urlPathEqualTo("/syscon-sync/person/A1234BC/address/cprAddressId/contact"))
          .withRequestBodyJsonPath("nomisContactId", equalTo("12345"))
          .withRequestBodyJsonPath("type", equalTo("MOBILE")),
      )
    }

    @Test
    fun `should throw if bad request`() = runTest {
      cprCorePersonServer.stubSyncCreateAddressContact(
        prisonNumber = "A1234BC",
        cprAddressId = "cprAddressId",
        status = BAD_REQUEST,
      )

      assertThrows<WebClientResponseException.BadRequest> {
        apiService.syncCreateAddressContact("A1234BC", "cprAddressId", prisonPhoneRequest())
      }
    }
  }

  @Nested
  inner class SyncUpdateAddressContact {
    @Test
    fun `will call the sync endpoint`() = runTest {
      cprCorePersonServer.stubSyncUpdateAddressContact("A1234BC", "cprAddressId", "cprContactId")

      apiService.syncUpdateAddressContact("A1234BC", "cprAddressId", "cprContactId", prisonPhoneRequest())

      cprCorePersonServer.verify(
        putRequestedFor(urlPathEqualTo("/syscon-sync/person/A1234BC/address/cprAddressId/contact/cprContactId"))
          .withRequestBodyJsonPath("nomisContactId", equalTo("12345"))
          .withRequestBodyJsonPath("type", equalTo("MOBILE")),
      )
    }
  }

  @Nested
  inner class SyncDeleteAddressContact {
    @Test
    fun `will call the sync endpoint`() = runTest {
      cprCorePersonServer.stubSyncDeleteAddressContact("A1234BC", "cprContactId")

      apiService.syncDeleteAddressContact("A1234BC", "cprContactId")

      cprCorePersonServer.verify(
        deleteRequestedFor(urlPathEqualTo("/syscon-sync/person/A1234BC/address/contact/cprContactId")),
      )
    }
  }

  @Nested
  inner class SyncCreateAddress {
    @Test
    fun `will call the sync endpoint and return the address mapping`() = runTest {
      cprCorePersonServer.stubSyncCreateAddress("A1234BC", addressId = 12345, cprAddressId = "cprAddressId")

      val response = apiService.syncCreateAddress("A1234BC", prisonAddress())

      assertThat(response.nomisAddressId).isEqualTo(12345)
      assertThat(response.cprAddressId).isEqualTo("cprAddressId")
      cprCorePersonServer.verify(
        postRequestedFor(urlPathEqualTo("/syscon-sync/person/A1234BC/address"))
          .withRequestBodyJsonPath("nomisAddressId", equalTo("12345")),
      )
    }

    @Test
    fun `should throw if bad request`() = runTest {
      cprCorePersonServer.stubSyncCreateAddress("A1234BC", status = BAD_REQUEST)

      assertThrows<WebClientResponseException.BadRequest> {
        apiService.syncCreateAddress("A1234BC", prisonAddress())
      }
    }
  }

  @Nested
  inner class SyncUpdateAddress {
    @Test
    fun `will call the sync endpoint`() = runTest {
      cprCorePersonServer.stubSyncUpdateAddress("A1234BC", "cprAddressId")

      apiService.syncUpdateAddress("A1234BC", "cprAddressId", prisonAddress())

      cprCorePersonServer.verify(
        putRequestedFor(urlPathEqualTo("/syscon-sync/person/A1234BC/address/cprAddressId"))
          .withRequestBodyJsonPath("nomisAddressId", equalTo("12345")),
      )
    }
  }

  @Nested
  inner class SyncDeleteAddress {
    @Test
    fun `will call the sync endpoint`() = runTest {
      cprCorePersonServer.stubSyncDeleteAddress("A1234BC", "cprAddressId")

      apiService.syncDeleteAddress("A1234BC", "cprAddressId")

      cprCorePersonServer.verify(
        deleteRequestedFor(urlPathEqualTo("/syscon-sync/person/A1234BC/address/cprAddressId")),
      )
    }
  }

  @Nested
  inner class SyncCreateAddressUsage {
    @Test
    fun `will call the sync endpoint and return the address usage mapping`() = runTest {
      cprCorePersonServer.stubSyncCreateAddressUsage(
        prisonNumber = "A1234BC",
        cprAddressId = "cprAddressId",
        response = CorePersonCprApiMockServer.syncCorePersonAddressUsageResponse(
          nomisAddressId = 12345,
          addressUsageCode = SysconAddressUsageMapping.NomisAddressUsageCode.CURFEW,
          cprAddressUsageId = "cprAddressUsageId",
        ),
      )

      val response = apiService.syncCreateAddressUsage("A1234BC", "cprAddressId", prisonAddressUsage())

      assertThat(response.nomisAddressUsageId).isEqualTo(12345)
      assertThat(response.nomisAddressUsageCode).isEqualTo(SysconAddressUsageMapping.NomisAddressUsageCode.CURFEW)
      assertThat(response.cprAddressUsageId).isEqualTo("cprAddressUsageId")
      cprCorePersonServer.verify(
        postRequestedFor(urlPathEqualTo("/syscon-sync/person/A1234BC/address/cprAddressId/usage"))
          .withRequestBodyJsonPath("nomisAddressUsageId", equalTo("12345"))
          .withRequestBodyJsonPath("addressUsageCode", equalTo("CURFEW")),
      )
    }

    @Test
    fun `should throw if bad request`() = runTest {
      cprCorePersonServer.stubSyncCreateAddressUsage("A1234BC", "cprAddressId", status = BAD_REQUEST)

      assertThrows<WebClientResponseException.BadRequest> {
        apiService.syncCreateAddressUsage("A1234BC", "cprAddressId", prisonAddressUsage())
      }
    }
  }

  @Nested
  inner class SyncUpdateAddressUsage {
    @Test
    fun `will call the sync endpoint`() = runTest {
      cprCorePersonServer.stubSyncUpdateAddressUsage("A1234BC", "cprAddressId", "cprAddressUsageId")

      apiService.syncUpdateAddressUsage("A1234BC", "cprAddressId", "cprAddressUsageId", prisonAddressUsage())

      cprCorePersonServer.verify(
        putRequestedFor(urlPathEqualTo("/syscon-sync/person/A1234BC/address/cprAddressId/usage/cprAddressUsageId"))
          .withRequestBodyJsonPath("nomisAddressUsageId", equalTo("12345"))
          .withRequestBodyJsonPath("addressUsageCode", equalTo("CURFEW")),
      )
    }
  }

  @Nested
  inner class SyncDeleteAddressUsage {
    @Test
    fun `will call the sync endpoint`() = runTest {
      cprCorePersonServer.stubSyncDeleteAddressUsage("A1234BC", "cprAddressId", "cprAddressUsageId")

      apiService.syncDeleteAddressUsage("A1234BC", "cprAddressId", "cprAddressUsageId")

      cprCorePersonServer.verify(
        deleteRequestedFor(urlPathEqualTo("/syscon-sync/person/A1234BC/address/cprAddressId/usage/cprAddressUsageId")),
      )
    }
  }

  @Nested
  inner class ProcessPrisonMerge {
    @Test
    fun `will call the sync endpoint`() = runTest {
      cprCorePersonServer.stubProcessPrisonMerge("A1234BC")

      val response = apiService.processPrisonMerge("A1234BC", SyncPrisonMerge(fromPrisonNumber = "B2345CD", toPrisonAddressesAndContactsRequest = SyncPrisonAddressesAndContactsRequest(addresses = emptyList(), contacts = emptyList()), toPrisonAliasesAndIdentifiersRequest = SyncPrisonAliasesAndIdentifiersRequest(aliases = emptyList())))

      cprCorePersonServer.verify(
        postRequestedFor(urlPathEqualTo("/syscon-sync/person/A1234BC/merge"))
          .withRequestBodyJsonPath("fromPrisonNumber", equalTo("B2345CD")),
      )
      assertThat(response.toPrisonNumber).isEqualTo("A1234BC")
      assertThat(response.sysconAddressesAndContactsResponseBody).isNotNull()
      assertThat(response.sysconAddressesAndContactsResponseBody.addressesMappings).isEmpty()
      assertThat(response.sysconAddressesAndContactsResponseBody.contactMappings).isEmpty()
    }
  }

  @Nested
  inner class SyncPrimaryName {
    @Test
    fun `will call the sync endpoint`() = runTest {
      cprCorePersonServer.stubSyncPrimaryName("A1234BC", "cpr-alias-1")

      apiService.syncPrimaryName("A1234BC", "cpr-alias-1")

      cprCorePersonServer.verify(
        postRequestedFor(urlPathEqualTo("/syscon-sync/person/A1234BC/primary-name/cpr-alias-1")),
      )
    }

    @Test
    fun `should throw if not found`() = runTest {
      cprCorePersonServer.stubSyncPrimaryName("A1234BC", "cpr-alias-1", status = HttpStatus.NOT_FOUND)

      assertThrows<WebClientResponseException.NotFound> {
        apiService.syncPrimaryName("A1234BC", "cpr-alias-1")
      }
    }
  }

  fun prisonReligionRequest() = SyncPrisonReligionHistory(
    nomisReligionId = "1",
    religionCode = SyncPrisonReligionHistory.ReligionCode.BAPT,
    current = true,
    changeReasonKnown = true,
    comments = "This is a comment",
    startDate = LocalDate.parse("2020-11-01"),
    endDate = LocalDate.parse("2022-07-19"),
    createDateTime = LocalDateTime.parse("2019-11-01T04:05:00"),
    createUserId = "FRED_GEN",
    modifyDateTime = LocalDateTime.parse("2020-11-01T04:05:00"),
    modifyUserId = "FRED_ADM",
  )

  fun prisonAliasesRequest() = SyncPrisonAliasesAndIdentifiersRequest(
    aliases = listOf(
      SyncPrisonAlias(
        nomisOffenderId = 12345,
        isPrimary = true,
        firstName = "JOHN",
        lastName = "SMITH",
        dateOfBirth = LocalDate.parse("1980-01-01"),
        createDateTime = LocalDateTime.parse("2020-01-01T10:00:00"),
        createUserId = "JANE_ADM",
        identifiers = listOf(
          PrisonIdentifier(
            nomisIdentifierId = NomisIdentifierId(nomisOffenderId = 12345, nomisSequence = 1),
            type = PrisonIdentifier.Type.PNC,
            `value` = "20/0071818T",
            verified = true,
            createDateTime = LocalDateTime.parse("2020-01-01T10:00:00"),
            createUserId = "JANE_ADM",
          ),
        ),
      ),
    ),
  )

  fun prisonIdentifiersRequest() = SyncPrisonIdentifiersRequest(
    identifiers = listOf(
      PrisonIdentifier(
        nomisIdentifierId = NomisIdentifierId(nomisOffenderId = 12345, nomisSequence = 1),
        cprIdentifierId = "cpr-identifier-1",
        type = PrisonIdentifier.Type.PNC,
        `value` = "20/0071818T",
        verified = true,
        createDateTime = LocalDateTime.parse("2020-01-01T10:00:00"),
        createUserId = "JANE_ADM",
      ),
    ),
  )

  fun prisonAddressesRequest() = SyncPrisonAddressesAndContactsRequest(
    addresses = listOf(
      prisonAddress(),
    ),
    contacts = emptyList(),
  )

  fun prisonAddress() = SyncPrisonAddress(
    nomisAddressId = 12345,
    isPrimary = true,
    addressUsage = emptyList(),
    contacts = emptyList(),
    postcode = "MK15 2ST",
    createDateTime = LocalDateTime.parse("2019-11-01T04:05:00"),
    createUserId = "joebiggs",
  )

  fun prisonReligionUpdateRequest() = SyncPrisonReligionUpdateRequest(
    comments = "This is a comment",
    modifyDateTime = LocalDateTime.parse("2020-11-01T04:05:00"),
    modifyUserId = "FRED_ADM",
  )

  fun prisonPhoneRequest() = SyncPrisonContact(
    nomisContactId = 12345,
    type = SyncPrisonContact.Type.MOBILE,
    value = "07700 900123",
    extension = "123",
    createDateTime = LocalDateTime.parse("2019-11-01T04:05:00"),
    createUserId = "FRED_GEN",
    modifyDateTime = LocalDateTime.parse("2020-11-01T04:05:00"),
    modifyUserId = "FRED_ADM",
  )
}

private fun prisonAddressUsage() = SyncPrisonAddressUsage(
  nomisAddressUsageId = 12345,
  addressUsageCode = SyncPrisonAddressUsage.AddressUsageCode.CURFEW,
  isActive = true,
  createDateTime = LocalDateTime.parse("2024-01-01T10:00:00"),
  createUserId = "SYSTEM",
)
