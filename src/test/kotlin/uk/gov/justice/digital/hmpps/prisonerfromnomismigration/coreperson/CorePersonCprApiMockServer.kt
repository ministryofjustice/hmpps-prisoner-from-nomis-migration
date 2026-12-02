package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson

import com.github.tomakehurst.wiremock.WireMockServer
import com.github.tomakehurst.wiremock.client.WireMock.aResponse
import com.github.tomakehurst.wiremock.client.WireMock.delete
import com.github.tomakehurst.wiremock.client.WireMock.get
import com.github.tomakehurst.wiremock.client.WireMock.post
import com.github.tomakehurst.wiremock.client.WireMock.put
import com.github.tomakehurst.wiremock.matching.RequestPatternBuilder
import org.junit.jupiter.api.extension.AfterAllCallback
import org.junit.jupiter.api.extension.BeforeAllCallback
import org.junit.jupiter.api.extension.BeforeEachCallback
import org.junit.jupiter.api.extension.ExtensionContext
import org.springframework.http.HttpStatus
import org.springframework.test.context.junit.jupiter.SpringExtension
import tools.jackson.databind.json.JsonMapper
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.CorePersonCprApiExtension.Companion.jsonMapper
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.PrisonReligionMapping
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.PrisonReligionSaveResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.SysconAddressMapping
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.SysconAddressUsageMapping
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.SysconAddressesAndContactsResponseBody
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.SysconAliasMapping
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.SysconAliasesAndIdentifiersResponseBody
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.SysconContactMapping
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.SysconIdentifierMapping
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.SysconIdentifiersResponseBody
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.SysconPersonMergeResponseBody
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.SysconReligionMapping
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.SysconReligionResponseBody
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.ErrorResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.wiremock.getRequestBodies
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.wiremock.getRequestBody
import java.util.UUID

class CorePersonCprApiExtension :
  BeforeAllCallback,
  AfterAllCallback,
  BeforeEachCallback {
  companion object {
    private var enableResetBeforeEach = true

    @JvmField
    val cprCorePersonServer = CorePersonCprApiMockServer()
    lateinit var jsonMapper: JsonMapper

    @Suppress("unused")
    inline fun <reified T> getRequestBody(pattern: RequestPatternBuilder): T = cprCorePersonServer.getRequestBody(pattern, jsonMapper)
    inline fun <reified T> getRequestBodies(pattern: RequestPatternBuilder): List<T> = cprCorePersonServer.getRequestBodies(pattern, jsonMapper)

    fun resetAndDisableResetBeforeEach() {
      enableResetBeforeEach = false
      cprCorePersonServer.resetAll()
    }
  }

  override fun beforeAll(context: ExtensionContext) {
    cprCorePersonServer.start()
    jsonMapper = (SpringExtension.getApplicationContext(context).getBean("jacksonJsonMapper") as JsonMapper)
  }

  override fun beforeEach(context: ExtensionContext) {
    if (enableResetBeforeEach) cprCorePersonServer.resetAll()
  }

  override fun afterAll(context: ExtensionContext) {
    cprCorePersonServer.stop()
    enableResetBeforeEach = true
  }
}

class CorePersonCprApiMockServer : WireMockServer(WIREMOCK_PORT) {
  companion object {
    private const val WIREMOCK_PORT = 8099

    fun syncCorePersonReligionResponse(prisonNumber: String, nomisId: Long) = PrisonReligionSaveResponse(
      prisonNumber = prisonNumber,
      religionMappings = PrisonReligionMapping(nomisId.toString(), UUID.randomUUID().toString()),
    )

    fun migrateCorePersonReligionResponse(prisonNumber: String, nomisId: Long, cprId: String) = SysconReligionResponseBody(
      prisonNumber = prisonNumber,
      religionMappings = listOf(SysconReligionMapping(nomisId.toString(), cprId)),
    )

    fun syncCorePersonEmailResponse(nomisContactId: Long = 12345L, cprContactId: String = UUID.randomUUID().toString()) = SysconContactMapping(
      nomisContactId = nomisContactId,
      nomisContactType = SysconContactMapping.NomisContactType.EMAIL,
      cprContactId = cprContactId,
    )

    fun syncCorePersonAddressUsageResponse(
      nomisAddressId: Long = 3456,
      addressUsageCode: SysconAddressUsageMapping.NomisAddressUsageCode = SysconAddressUsageMapping.NomisAddressUsageCode.HOME,
      cprAddressUsageId: String = UUID.randomUUID().toString(),
    ) = SysconAddressUsageMapping(
      nomisAddressUsageId = nomisAddressId,
      nomisAddressUsageCode = addressUsageCode,
      cprAddressUsageId = cprAddressUsageId,
    )

    fun syncCorePersonAddressResponse(nomisAddressId: Long, cprAddressId: String) = SysconAddressMapping(
      nomisAddressId = nomisAddressId,
      cprAddressId = cprAddressId,
      addressUsageMappings = emptyList(),
      contactMappings = emptyList(),
    )
  }

  fun stubMigrateAliasesAndIdentifiers(
    nomisPrisonNumber: String = "A1234BC",
    aliasMappings: List<SysconAliasMapping> = emptyList(),
    identifierMappings: List<SysconIdentifierMapping> = emptyList(),
    status: HttpStatus = HttpStatus.CREATED,
    response: SysconAliasesAndIdentifiersResponseBody = SysconAliasesAndIdentifiersResponseBody(
      prisonNumber = nomisPrisonNumber,
      aliasesMappings = aliasMappings,
    ),
    error: ErrorResponse = ErrorResponse(status = status.value()),
  ) {
    stubFor(
      post("/syscon-sync/aliases-identifiers/$nomisPrisonNumber")
        .willReturn(
          aResponse()
            .withStatus(status.value())
            .withHeader("Content-Type", "application/json")
            .withBody(jsonMapper.writeValueAsString(if (status == HttpStatus.CREATED) response else error)),
        ),
    )
  }

  fun stubSyncReplaceIdentifiers(
    prisonNumber: String = "A1234BC",
    cprAliasId: String = "cpr-alias-id",
    identifierMappings: List<SysconIdentifierMapping> = emptyList(),
    status: HttpStatus = HttpStatus.OK,
    response: SysconIdentifiersResponseBody = SysconIdentifiersResponseBody(
      prisonNumber = prisonNumber,
      identifiersMappings = identifierMappings,
    ),
    error: ErrorResponse = ErrorResponse(status = status.value()),
  ) {
    stubFor(
      put("/syscon-sync/person/$prisonNumber/alias/$cprAliasId/identifiers")
        .willReturn(
          aResponse()
            .withStatus(status.value())
            .withHeader("Content-Type", "application/json")
            .withBody(jsonMapper.writeValueAsString(if (status == HttpStatus.OK) response else error)),
        ),
    )
  }

  fun stubSyncCreateAlias(
    prisonNumber: String = "A1234BC",
    nomisOffenderId: Long = 123456,
    cprAliasId: String = "cpr-alias-id",
    status: HttpStatus = HttpStatus.CREATED,
    response: SysconAliasMapping = SysconAliasMapping(
      nomisOffenderId = nomisOffenderId,
      cprAliasId = cprAliasId,
      identifierMappings = emptyList(),
    ),
    error: ErrorResponse = ErrorResponse(status = status.value()),
  ) {
    stubFor(
      post("/syscon-sync/person/$prisonNumber/alias")
        .willReturn(
          aResponse()
            .withStatus(status.value())
            .withHeader("Content-Type", "application/json")
            .withBody(jsonMapper.writeValueAsString(if (status == HttpStatus.CREATED) response else error)),
        ),
    )
  }

  fun stubSyncUpdateAlias(
    prisonNumber: String = "A1234BC",
    cprAliasId: String = "cpr-alias-id",
    status: HttpStatus = HttpStatus.NO_CONTENT,
  ) {
    stubFor(
      put("/syscon-sync/person/$prisonNumber/alias/$cprAliasId")
        .willReturn(aResponse().withStatus(status.value())),
    )
  }

  fun stubSyncDeleteAlias(
    prisonNumber: String = "A1234BC",
    cprAliasId: String = "cpr-alias-id",
    status: HttpStatus = HttpStatus.NO_CONTENT,
  ) {
    stubFor(
      delete("/syscon-sync/person/$prisonNumber/alias/$cprAliasId")
        .willReturn(aResponse().withStatus(status.value())),
    )
  }

  fun stubSyncDelete(
    prisonNumber: String = "A1234BC",
    status: HttpStatus = HttpStatus.NO_CONTENT,
  ) {
    stubFor(
      delete("/syscon-sync/person/$prisonNumber")
        .willReturn(aResponse().withStatus(status.value())),
    )
  }

  fun stubSyncPrimaryName(
    prisonNumber: String = "A1234BC",
    cprAliasId: String = "cpr-alias-id",
    status: HttpStatus = HttpStatus.NO_CONTENT,
  ) {
    stubFor(
      post("/syscon-sync/person/$prisonNumber/primary-name/$cprAliasId")
        .willReturn(aResponse().withStatus(status.value())),
    )
  }

  fun stubMigrateAddressesAndContacts(
    nomisPrisonNumber: String = "A1234BC",
    addressMappings: List<SysconAddressMapping> = emptyList(),
    contactMappings: List<SysconContactMapping> = emptyList(),
    status: HttpStatus = HttpStatus.CREATED,
    response: SysconAddressesAndContactsResponseBody = SysconAddressesAndContactsResponseBody(
      prisonNumber = nomisPrisonNumber,
      addressesMappings = addressMappings,
      contactMappings = contactMappings,
    ),
    error: ErrorResponse = ErrorResponse(status = status.value()),
  ) {
    stubFor(
      post("/syscon-sync/addresses-contacts/$nomisPrisonNumber")
        .willReturn(
          aResponse()
            .withStatus(status.value())
            .withHeader("Content-Type", "application/json")
            .withBody(jsonMapper.writeValueAsString(if (status == HttpStatus.CREATED) response else error)),
        ),
    )
  }

  fun stubMigrateCorePersonReligion(
    nomisPrisonNumber: String = "A1234BC",
    nomisId: Long = 1L,
    cprId: String = UUID.randomUUID().toString(),
    response: SysconReligionResponseBody = migrateCorePersonReligionResponse(nomisPrisonNumber, nomisId, cprId),
  ) {
    stubFor(
      post("/syscon-sync/religion/$nomisPrisonNumber")
        .willReturn(
          aResponse()
            .withStatus(201)
            .withHeader("Content-Type", "application/json")
            .withBody(jsonMapper.writeValueAsString(response)),
        ),
    )
  }

  fun stubSyncCreateOffenderBelief(
    prisonNumber: String = "A1234BC",
    status: HttpStatus = HttpStatus.CREATED,
    response: PrisonReligionSaveResponse = syncCorePersonReligionResponse(prisonNumber, 12345L),
    error: ErrorResponse = ErrorResponse(status = status.value()),
  ) {
    stubFor(
      post("/syscon-sync/person/$prisonNumber/religion")
        .willReturn(
          aResponse()
            .withStatus(status.value())
            .withHeader("Content-Type", "application/json")
            .withBody(jsonMapper.writeValueAsString(if (status == HttpStatus.CREATED) response else error)),
        ),
    )
  }

  fun stubSyncUpdateOffenderBelief(
    prisonNumber: String = "A1234BC",
    cprId: String = "cprId",
    status: HttpStatus = HttpStatus.NO_CONTENT,
  ) {
    stubFor(
      put("/syscon-sync/person/$prisonNumber/religion/$cprId")
        .willReturn(
          aResponse()
            .withStatus(status.value())
            .withHeader("Content-Type", "application/json"),
        ),
    )
  }

  fun stubSyncCreateEmail(
    prisonNumber: String = "A1234BC",
    status: HttpStatus = HttpStatus.CREATED,
    response: SysconContactMapping = syncCorePersonEmailResponse(),
    error: ErrorResponse = ErrorResponse(status = status.value()),
  ) {
    stubFor(
      post("/syscon-sync/person/$prisonNumber/contact")
        .willReturn(
          aResponse()
            .withStatus(status.value())
            .withHeader("Content-Type", "application/json")
            .withBody(jsonMapper.writeValueAsString(if (status == HttpStatus.CREATED) response else error)),
        ),
    )
  }

  fun stubSyncCreateAddressContact(
    prisonNumber: String = "A1234BC",
    cprAddressId: String = "cpr-address-id",
    status: HttpStatus = HttpStatus.CREATED,
    response: SysconContactMapping = syncCorePersonEmailResponse(),
    error: ErrorResponse = ErrorResponse(status = status.value()),
  ) {
    stubFor(
      post("/syscon-sync/person/$prisonNumber/address/$cprAddressId/contact")
        .willReturn(
          aResponse()
            .withStatus(status.value())
            .withHeader("Content-Type", "application/json")
            .withBody(jsonMapper.writeValueAsString(if (status == HttpStatus.CREATED) response else error)),
        ),
    )
  }

  fun stubSyncUpdateEmail(
    prisonNumber: String = "A1234BC",
    cprContactId: String = "cprContactId",
    status: HttpStatus = HttpStatus.NO_CONTENT,
  ) {
    stubFor(
      put("/syscon-sync/person/$prisonNumber/contact/$cprContactId")
        .willReturn(
          aResponse()
            .withStatus(status.value())
            .withHeader("Content-Type", "application/json"),
        ),
    )
  }

  fun stubSyncUpdateAddressContact(
    prisonNumber: String = "A1234BC",
    cprAddressId: String = "cpr-address-id",
    cprContactId: String = "cprContactId",
    status: HttpStatus = HttpStatus.NO_CONTENT,
  ) {
    stubFor(
      put("/syscon-sync/person/$prisonNumber/address/$cprAddressId/contact/$cprContactId")
        .willReturn(
          aResponse()
            .withStatus(status.value())
            .withHeader("Content-Type", "application/json"),
        ),
    )
  }

  fun stubSyncDeleteEmail(
    prisonNumber: String = "A1234BC",
    cprContactId: String = "cprContactId",
    status: HttpStatus = HttpStatus.NO_CONTENT,
  ) {
    stubFor(
      delete("/syscon-sync/person/$prisonNumber/contact/$cprContactId")
        .willReturn(
          aResponse()
            .withStatus(status.value())
            .withHeader("Content-Type", "application/json"),
        ),
    )
  }

  fun stubSyncDeleteAddressContact(
    prisonNumber: String = "A1234BC",
    cprContactId: String = "cprContactId",
    status: HttpStatus = HttpStatus.NO_CONTENT,
  ) {
    stubFor(
      delete("/syscon-sync/person/$prisonNumber/address/contact/$cprContactId")
        .willReturn(
          aResponse()
            .withStatus(status.value())
            .withHeader("Content-Type", "application/json"),
        ),
    )
  }

  fun stubSyncCreateAddressUsage(
    prisonNumber: String = "A1234BC",
    cprAddressId: String = "cpr-address-id",
    status: HttpStatus = HttpStatus.CREATED,
    response: SysconAddressUsageMapping = syncCorePersonAddressUsageResponse(),
    error: ErrorResponse = ErrorResponse(status = status.value()),
  ) {
    stubFor(
      post("/syscon-sync/person/$prisonNumber/address/$cprAddressId/usage")
        .willReturn(
          aResponse()
            .withStatus(status.value())
            .withHeader("Content-Type", "application/json")
            .withBody(jsonMapper.writeValueAsString(if (status == HttpStatus.CREATED) response else error)),
        ),
    )
  }

  fun stubSyncUpdateAddressUsage(
    prisonNumber: String = "A1234BC",
    cprAddressId: String = "cpr-address-id",
    cprAddressUsageId: String = "cpr-address-usage-id",
    status: HttpStatus = HttpStatus.NO_CONTENT,
  ) {
    stubFor(
      put("/syscon-sync/person/$prisonNumber/address/$cprAddressId/usage/$cprAddressUsageId")
        .willReturn(aResponse().withStatus(status.value())),
    )
  }

  fun stubSyncDeleteAddressUsage(
    prisonNumber: String = "A1234BC",
    cprAddressId: String = "cpr-address-id",
    cprAddressUsageId: String = "cpr-address-usage-id",
    status: HttpStatus = HttpStatus.NO_CONTENT,
  ) {
    stubFor(
      delete("/syscon-sync/person/$prisonNumber/address/$cprAddressId/usage/$cprAddressUsageId")
        .willReturn(aResponse().withStatus(status.value())),
    )
  }

  fun stubSyncCreateAddress(
    prisonNumber: String = "A1234BC",
    addressId: Long = 3456,
    cprAddressId: String = "cpr-address-id",
    status: HttpStatus = HttpStatus.CREATED,
  ) {
    stubFor(
      post("/syscon-sync/person/$prisonNumber/address")
        .willReturn(
          aResponse()
            .withStatus(status.value())
            .withHeader("Content-Type", "application/json")
            .withBody(jsonMapper.writeValueAsString(syncCorePersonAddressResponse(addressId, cprAddressId))),
        ),
    )
  }

  fun stubSyncUpdateAddress(
    prisonNumber: String = "A1234BC",
    cprAddressId: String = "cpr-address-id",
    status: HttpStatus = HttpStatus.NO_CONTENT,
  ) {
    stubFor(
      put("/syscon-sync/person/$prisonNumber/address/$cprAddressId")
        .willReturn(aResponse().withStatus(status.value())),
    )
  }

  fun stubSyncDeleteAddress(
    prisonNumber: String = "A1234BC",
    cprAddressId: String = "cpr-address-id",
    status: HttpStatus = HttpStatus.NO_CONTENT,
  ) {
    stubFor(
      delete("/syscon-sync/person/$prisonNumber/address/$cprAddressId")
        .willReturn(aResponse().withStatus(status.value())),
    )
  }

  fun stubProcessPrisonMerge(
    prisonNumber: String = "A1234BC",
    status: HttpStatus = HttpStatus.CREATED,
    response: SysconPersonMergeResponseBody = SysconPersonMergeResponseBody(
      toPrisonNumber = prisonNumber,
      sysconAddressesAndContactsResponseBody = SysconAddressesAndContactsResponseBody(
        prisonNumber = prisonNumber,
        addressesMappings = emptyList(),
        contactMappings = emptyList(),
      ),
    ),
  ) {
    stubFor(
      post("/syscon-sync/person/$prisonNumber/merge")
        .willReturn(
          aResponse()
            .withStatus(status.value())
            .withHeader("Content-Type", "application/json")
            .withBody(jsonMapper.writeValueAsString(response)),
        ),
    )
  }

  fun stubSyncCreateSexualOrientation(prisonNumber: String, status: Int = 201) {
    stubFor(
      post("/syscon-sync/sexual-orientation/$prisonNumber").willReturn(
        aResponse()
          .withStatus(status)
          .withHeader("Content-Type", "application/json")
          .withBody("success"),
      ),
    )
  }

  fun stubSyncCreateDisability(prisonNumber: String, status: Int = 201) {
    stubFor(
      post("/syscon-sync/disability-status/$prisonNumber").willReturn(
        aResponse()
          .withStatus(status)
          .withHeader("Content-Type", "application/json")
          .withBody("success"),
      ),
    )
  }

  fun stubSyncCreateImmigration(prisonNumber: String, status: Int = 201) {
    stubFor(
      post("/syscon-sync/immigration-status/$prisonNumber").willReturn(
        aResponse()
          .withStatus(status)
          .withHeader("Content-Type", "application/json")
          .withBody("success"),
      ),
    )
  }

  fun stubSyncCreateNationality(prisonNumber: String, status: Int = 201) {
    stubFor(
      post("/syscon-sync/nationality/$prisonNumber").willReturn(
        aResponse()
          .withStatus(status)
          .withHeader("Content-Type", "application/json")
          .withBody("success"),
      ),
    )
  }

  fun stubHealthPing(status: Int) {
    stubFor(
      get("/health/ping").willReturn(
        aResponse()
          .withHeader("Content-Type", "application/json")
          .withBody(if (status == 200) "pong" else "some error")
          .withStatus(status),
      ),
    )
  }
}
