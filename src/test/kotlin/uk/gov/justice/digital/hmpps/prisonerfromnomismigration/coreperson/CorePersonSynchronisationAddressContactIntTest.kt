package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson

import com.github.tomakehurst.wiremock.client.WireMock.deleteRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.putRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo
import org.assertj.core.api.Assertions.assertThat
import org.awaitility.kotlin.await
import org.awaitility.kotlin.untilAsserted
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers
import org.mockito.kotlin.check
import org.mockito.kotlin.eq
import org.mockito.kotlin.isNull
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.springframework.beans.factory.annotation.Autowired
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.CorePersonCprApiExtension.Companion.getRequestBody
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.CorePersonCprApiMockServer.Companion.syncCorePersonAddressUsageResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.CorePersonCprApiMockServer.Companion.syncCorePersonEmailResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.SyncPrisonAddress
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.SyncPrisonAddressUsage
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.SyncPrisonContact
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.SysconAddressUsageMapping
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.integration.countAllMessagesOnDLQQueue
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.integration.sendMessage
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.CorePersonAddressMappingDto
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.CorePersonAddressUsageMappingDto
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.CorePersonContactMappingDto
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.CorePersonContactMappingDto.NomisContactType.EMAIL
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.CorePersonContactMappingDto.NomisContactType.PHONE
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.DuplicateErrorContentObject
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.DuplicateMappingErrorResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.OffenderAddress
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.wiremock.MappingApiExtension.Companion.mappingApi
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.wiremock.NomisApiExtension.Companion.nomisApi
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.wiremock.withRequestBodyJsonPath
import java.time.LocalDateTime

class CorePersonSynchronisationAddressContactIntTest(
  @Autowired private val nomisApiMock: CorePersonNomisApiMockServer,
  @Autowired private val mappingApiMock: CorePersonAddressContactMappingApiMockServer,
) : CorePersonIntegrationTestBase() {

  @Nested
  @DisplayName("ADDRESSES_OFFENDER-INSERTED")
  inner class OffenderAddressAdded {
    private val ownerId = 1234L
    private val addressId = 3456L
    private val cprAddressId = "cpr-address-id"
    private val prisonNumber = "A1234BC"

    @Nested
    inner class WhenCreatedInCpr {
      @BeforeEach
      fun setUp() {
        sendAddressEvent("ADDRESSES_OFFENDER-INSERTED", auditModuleName = "DPS_SYNCHRONISATION_CORE_PERSON")
          .also { waitForAnyProcessingToComplete("coreperson-address-synchronisation-created-skipped") }
      }

      @Test
      fun `will not create the address in CPR`() {
        corePersonCprApiMockServer.verify(0, postRequestedFor(urlPathEqualTo("/syscon-sync/person/$prisonNumber/address")))
      }

      @Test
      fun `will track telemetry`() {
        verify(telemetryClient).trackEvent(
          eq("coreperson-address-synchronisation-created-skipped"),
          check {
            assertThat(it["prisonNumber"]).isEqualTo(prisonNumber)
            assertThat(it["nomisOffenderId"]).isEqualTo(ownerId.toString())
            assertThat(it["nomisAddressId"]).isEqualTo(addressId.toString())
          },
          isNull(),
        )
      }
    }

    @Nested
    inner class WhenCreatedInNomis {
      @BeforeEach
      fun setUp() {
        mappingApiMock.stubGetByNomisAddressIdOrNull(addressId, null)
        nomisApiMock.stubGetOffenderAddress(ownerId, addressId)
        corePersonCprApiMockServer.stubSyncCreateAddress(
          prisonNumber = prisonNumber,
          addressId = addressId,
          cprAddressId = cprAddressId,
        )
        mappingApiMock.stubCreateAddressMapping()
        sendAddressEvent("ADDRESSES_OFFENDER-INSERTED")
          .also { waitForAnyProcessingToComplete("coreperson-address-synchronisation-created-success") }
      }

      @Test
      fun `will check if mapping already exists`() {
        mappingApi.verify(getRequestedFor(urlPathEqualTo("/mapping/core-person/address/nomis-address-id/$addressId")))
      }

      @Test
      fun `will retrieve the address from NOMIS`() {
        nomisApi.verify(getRequestedFor(urlPathEqualTo("/core-person/$ownerId/address/$addressId")))
      }

      @Test
      fun `will create the address in CPR`() {
        val addressRequestPattern = postRequestedFor(urlPathEqualTo("/syscon-sync/person/$prisonNumber/address"))
        corePersonCprApiMockServer.verify(addressRequestPattern)
        val request: SyncPrisonAddress = getRequestBody(addressRequestPattern)
        assertThat(request.nomisAddressId).isEqualTo(addressId)
      }

      @Test
      fun `will create the address mapping`() {
        mappingApi.verify(
          postRequestedFor(urlPathEqualTo("/mapping/core-person/address"))
            .withRequestBodyJsonPath("mappingType", "NOMIS_CREATED")
            .withRequestBodyJsonPath("cprId", cprAddressId)
            .withRequestBodyJsonPath("nomisId", "$addressId")
            .withRequestBodyJsonPath("nomisPrisonNumber", prisonNumber),
        )
      }

      @Test
      fun `will track telemetry`() {
        verify(telemetryClient).trackEvent(
          eq("coreperson-address-synchronisation-created-success"),
          check {
            assertThat(it["prisonNumber"]).isEqualTo(prisonNumber)
            assertThat(it["nomisOffenderId"]).isEqualTo(ownerId.toString())
            assertThat(it["nomisAddressId"]).isEqualTo(addressId.toString())
            assertThat(it["cprAddressId"]).isEqualTo(cprAddressId)
          },
          isNull(),
        )
      }
    }

    @Nested
    inner class WhenAlreadyCreated {
      @BeforeEach
      fun setUp() {
        mappingApiMock.stubGetByNomisAddressIdOrNull(
          addressId,
          CorePersonAddressMappingDto(
            cprId = cprAddressId,
            nomisId = addressId,
            nomisPrisonNumber = prisonNumber,
            mappingType = CorePersonAddressMappingDto.MappingType.NOMIS_CREATED,
          ),
        )
        sendAddressEvent("ADDRESSES_OFFENDER-INSERTED")
          .also { waitForAnyProcessingToComplete("coreperson-address-synchronisation-created-ignored") }
      }

      @Test
      fun `will not create the address in CPR`() {
        corePersonCprApiMockServer.verify(0, postRequestedFor(urlPathEqualTo("/syscon-sync/person/$prisonNumber/address")))
      }

      @Test
      fun `will track telemetry`() {
        verify(telemetryClient).trackEvent(
          eq("coreperson-address-synchronisation-created-ignored"),
          check {
            assertThat(it["prisonNumber"]).isEqualTo(prisonNumber)
            assertThat(it["nomisOffenderId"]).isEqualTo(ownerId.toString())
            assertThat(it["nomisAddressId"]).isEqualTo(addressId.toString())
            assertThat(it["cprAddressId"]).isEqualTo(cprAddressId)
          },
          isNull(),
        )
      }
    }

    @Nested
    inner class WhenDuplicateMapping {
      @BeforeEach
      fun setUp() {
        mappingApiMock.stubGetByNomisAddressIdOrNull(addressId, null)
        nomisApiMock.stubGetOffenderAddress(ownerId, addressId)
        corePersonCprApiMockServer.stubSyncCreateAddress(
          prisonNumber = prisonNumber,
          addressId = addressId,
          cprAddressId = cprAddressId,
        )
        mappingApiMock.stubCreateAddressMapping(
          error = DuplicateMappingErrorResponse(
            moreInfo = DuplicateErrorContentObject(
              duplicate = CorePersonAddressMappingDto(
                cprId = cprAddressId,
                nomisId = addressId,
                nomisPrisonNumber = prisonNumber,
                mappingType = CorePersonAddressMappingDto.MappingType.NOMIS_CREATED,
              ),
              existing = CorePersonAddressMappingDto(
                cprId = "existing-cpr-address-id",
                nomisId = addressId,
                nomisPrisonNumber = prisonNumber,
                mappingType = CorePersonAddressMappingDto.MappingType.NOMIS_CREATED,
              ),
            ),
            errorCode = 1409,
            status = DuplicateMappingErrorResponse.Status._409_CONFLICT,
            userMessage = "Duplicate mapping",
          ),
        )
        sendAddressEvent("ADDRESSES_OFFENDER-INSERTED")
          .also { waitForAnyProcessingToComplete("coreperson-address-mapping-synchronisation-duplicate") }
      }

      @Test
      fun `will create the address in CPR once`() {
        corePersonCprApiMockServer.verify(1, postRequestedFor(urlPathEqualTo("/syscon-sync/person/$prisonNumber/address")))
      }

      @Test
      fun `will attempt to create the mapping once`() {
        mappingApi.verify(
          1,
          postRequestedFor(urlPathEqualTo("/mapping/core-person/address"))
            .withRequestBodyJsonPath("mappingType", "NOMIS_CREATED")
            .withRequestBodyJsonPath("cprId", cprAddressId)
            .withRequestBodyJsonPath("nomisId", "$addressId"),
        )
      }

      @Test
      fun `will track telemetry for both overall success and duplicate mapping`() {
        verify(telemetryClient).trackEvent(
          eq("coreperson-address-synchronisation-created-success"),
          check {
            assertThat(it["prisonNumber"]).isEqualTo(prisonNumber)
            assertThat(it["nomisOffenderId"]).isEqualTo(ownerId.toString())
            assertThat(it["nomisAddressId"]).isEqualTo(addressId.toString())
            assertThat(it["cprAddressId"]).isEqualTo(cprAddressId)
          },
          isNull(),
        )
        verify(telemetryClient).trackEvent(
          eq("coreperson-address-mapping-synchronisation-duplicate"),
          check {
            assertThat(it["nomisPrisonNumber"]).isEqualTo(prisonNumber)
            assertThat(it["existingNomisAddressId"]).isEqualTo(addressId.toString())
            assertThat(it["existingCprAddressId"]).isEqualTo("existing-cpr-address-id")
            assertThat(it["duplicateNomisAddressId"]).isEqualTo(addressId.toString())
            assertThat(it["duplicateCprAddressId"]).isEqualTo(cprAddressId)
            assertThat(it["type"]).isEqualTo("ADDRESS")
          },
          isNull(),
        )
      }
    }

    @Nested
    inner class MappingCreateFails {
      @BeforeEach
      fun setUp() {
        mappingApiMock.stubGetByNomisAddressIdOrNull(addressId, null)
        nomisApiMock.stubGetOffenderAddress(ownerId, addressId)
        corePersonCprApiMockServer.stubSyncCreateAddress(
          prisonNumber = prisonNumber,
          addressId = addressId,
          cprAddressId = cprAddressId,
        )
        mappingApiMock.stubCreateAddressMappingFollowedBySuccess()
        sendAddressEvent("ADDRESSES_OFFENDER-INSERTED")
          .also { waitForAnyProcessingToComplete("coreperson-address-mapping-synchronisation-created") }
      }

      @Test
      fun `will create the address in CPR once`() {
        corePersonCprApiMockServer.verify(1, postRequestedFor(urlPathEqualTo("/syscon-sync/person/$prisonNumber/address")))
      }

      @Test
      fun `will create the mapping between the CPR and NOMIS records twice`() {
        mappingApi.verify(
          2,
          postRequestedFor(urlPathEqualTo("/mapping/core-person/address"))
            .withRequestBodyJsonPath("mappingType", "NOMIS_CREATED")
            .withRequestBodyJsonPath("cprId", cprAddressId)
            .withRequestBodyJsonPath("nomisId", "$addressId"),
        )
      }

      @Test
      fun `will track telemetry`() {
        verify(telemetryClient).trackEvent(
          eq("coreperson-address-mapping-synchronisation-created"),
          check {
            assertThat(it["prisonNumber"]).isEqualTo(prisonNumber)
            assertThat(it["nomisOffenderId"]).isEqualTo(ownerId.toString())
            assertThat(it["nomisAddressId"]).isEqualTo(addressId.toString())
            assertThat(it["cprAddressId"]).isEqualTo(cprAddressId)
          },
          isNull(),
        )
      }
    }
  }

  @Nested
  @DisplayName("ADDRESSES_OFFENDER-UPDATED")
  inner class OffenderAddressUpdated {
    private val ownerId = 1234L
    private val addressId = 3456L
    private val prisonNumber = "A1234BC"
    private val cprAddressId = "cpr-address-id"

    @Nested
    inner class WhenUpdatedInCpr {
      @BeforeEach
      fun setUp() {
        sendAddressEvent("ADDRESSES_OFFENDER-UPDATED", ownerId, addressId, auditModuleName = "DPS_SYNCHRONISATION_CORE_PERSON")
          .also { waitForAnyProcessingToComplete("coreperson-address-synchronisation-updated-skipped") }
      }

      @Test
      fun `will not update the address in CPR`() {
        corePersonCprApiMockServer.verify(
          0,
          putRequestedFor(urlPathEqualTo("/syscon-sync/person/$prisonNumber/address/$cprAddressId")),
        )
      }

      @Test
      fun `will track telemetry`() {
        verify(telemetryClient).trackEvent(
          eq("coreperson-address-synchronisation-updated-skipped"),
          check {
            assertThat(it["prisonNumber"]).isEqualTo(prisonNumber)
            assertThat(it["nomisOffenderId"]).isEqualTo(ownerId.toString())
            assertThat(it["nomisAddressId"]).isEqualTo(addressId.toString())
          },
          isNull(),
        )
      }
    }

    @Nested
    inner class WhenUpdatedInNomis {
      @BeforeEach
      fun setUp() {
        mappingApiMock.stubGetByNomisAddressIdOrNull(
          addressId,
          CorePersonAddressMappingDto(
            cprId = cprAddressId,
            nomisId = addressId,
            nomisPrisonNumber = prisonNumber,
            mappingType = CorePersonAddressMappingDto.MappingType.NOMIS_CREATED,
          ),
        )
        nomisApiMock.stubGetOffenderAddress(
          offenderId = ownerId,
          addressId = addressId,
          address = nomisAddress(addressId).copy(
            lastUpdatedByUsername = "T.SWIFT",
            lastUpdatedDateTime = LocalDateTime.parse("2024-10-01T13:31"),
          ),
        )
        corePersonCprApiMockServer.stubSyncUpdateAddress(prisonNumber, cprAddressId)
        sendAddressEvent("ADDRESSES_OFFENDER-UPDATED", ownerId, addressId)
          .also { waitForAnyProcessingToComplete("coreperson-address-synchronisation-updated-success") }
      }

      @Test
      fun `will retrieve the address from NOMIS and update CPR`() {
        nomisApi.verify(getRequestedFor(urlPathEqualTo("/core-person/$ownerId/address/$addressId")))
        val updateRequestPattern = putRequestedFor(urlPathEqualTo("/syscon-sync/person/$prisonNumber/address/$cprAddressId"))
        corePersonCprApiMockServer.verify(updateRequestPattern)
        val request: SyncPrisonAddress = getRequestBody(updateRequestPattern)
        assertThat(request.nomisAddressId).isEqualTo(addressId)
        assertThat(request.modifyUserId).isEqualTo("T.SWIFT")
        assertThat(request.modifyDateTime).isEqualTo(LocalDateTime.parse("2024-10-01T13:31"))
      }

      @Test
      fun `will track telemetry`() {
        verify(telemetryClient).trackEvent(
          eq("coreperson-address-synchronisation-updated-success"),
          check {
            assertThat(it["prisonNumber"]).isEqualTo(prisonNumber)
            assertThat(it["nomisOffenderId"]).isEqualTo(ownerId.toString())
            assertThat(it["nomisAddressId"]).isEqualTo(addressId.toString())
            assertThat(it["cprAddressId"]).isEqualTo(cprAddressId)
          },
          isNull(),
        )
      }
    }
  }

  @Nested
  @DisplayName("ADDRESSES_OFFENDER-DELETED")
  inner class OffenderAddressDeleted {
    private val ownerId = 1234L
    private val addressId = 3456L
    private val prisonNumber = "A1234BC"
    private val cprAddressId = "cpr-address-id"

    @Nested
    inner class WhenDeletedInCpr {
      @BeforeEach
      fun setUp() {
        sendAddressEvent("ADDRESSES_OFFENDER-DELETED", ownerId, addressId, auditModuleName = "DPS_SYNCHRONISATION_CORE_PERSON")
          .also { waitForAnyProcessingToComplete("coreperson-address-synchronisation-deleted-skipped") }
      }

      @Test
      fun `will not delete the address in CPR`() {
        corePersonCprApiMockServer.verify(
          0,
          deleteRequestedFor(urlPathEqualTo("/syscon-sync/person/$prisonNumber/address/$cprAddressId")),
        )
      }

      @Test
      fun `will not delete the address mapping`() {
        mappingApi.verify(
          0,
          deleteRequestedFor(urlPathEqualTo("/mapping/core-person/address/nomis-address-id/$addressId")),
        )
      }

      @Test
      fun `will track telemetry`() {
        verify(telemetryClient).trackEvent(
          eq("coreperson-address-synchronisation-deleted-skipped"),
          check {
            assertThat(it["prisonNumber"]).isEqualTo(prisonNumber)
            assertThat(it["nomisOffenderId"]).isEqualTo(ownerId.toString())
            assertThat(it["nomisAddressId"]).isEqualTo(addressId.toString())
          },
          isNull(),
        )
      }
    }

    @Nested
    inner class WhenMappingExists {
      @BeforeEach
      fun setUp() {
        mappingApiMock.stubGetByNomisAddressIdOrNull(
          addressId,
          CorePersonAddressMappingDto(
            cprId = cprAddressId,
            nomisId = addressId,
            nomisPrisonNumber = prisonNumber,
            mappingType = CorePersonAddressMappingDto.MappingType.NOMIS_CREATED,
          ),
        )
        mappingApiMock.stubDeleteByNomisAddressId(addressId)
        corePersonCprApiMockServer.stubSyncDeleteAddress(prisonNumber, cprAddressId)
        sendAddressEvent("ADDRESSES_OFFENDER-DELETED", ownerId, addressId)
          .also { waitForAnyProcessingToComplete("coreperson-address-synchronisation-deleted-success") }
      }

      @Test
      fun `will delete the address in CPR`() {
        corePersonCprApiMockServer.verify(
          deleteRequestedFor(urlPathEqualTo("/syscon-sync/person/$prisonNumber/address/$cprAddressId")),
        )
      }

      @Test
      fun `will delete the address mapping`() {
        mappingApi.verify(
          deleteRequestedFor(urlPathEqualTo("/mapping/core-person/address/nomis-address-id/$addressId")),
        )
      }

      @Test
      fun `will track telemetry`() {
        verify(telemetryClient).trackEvent(
          eq("coreperson-address-synchronisation-deleted-success"),
          check {
            assertThat(it["prisonNumber"]).isEqualTo(prisonNumber)
            assertThat(it["nomisOffenderId"]).isEqualTo(ownerId.toString())
            assertThat(it["nomisAddressId"]).isEqualTo(addressId.toString())
            assertThat(it["cprAddressId"]).isEqualTo(cprAddressId)
          },
          isNull(),
        )
      }
    }

    @Nested
    inner class WhenMappingDoesNotExist {
      @BeforeEach
      fun setUp() {
        mappingApiMock.stubGetByNomisAddressIdOrNull(addressId, null)
        sendAddressEvent("ADDRESSES_OFFENDER-DELETED", ownerId, addressId)
          .also { waitForAnyProcessingToComplete("coreperson-address-synchronisation-deleted-ignored") }
      }

      @Test
      fun `will not delete the address in CPR`() {
        corePersonCprApiMockServer.verify(
          0,
          deleteRequestedFor(urlPathEqualTo("/syscon-sync/person/$prisonNumber/address/$cprAddressId")),
        )
      }

      @Test
      fun `will track telemetry`() {
        verify(telemetryClient).trackEvent(
          eq("coreperson-address-synchronisation-deleted-ignored"),
          check {
            assertThat(it["prisonNumber"]).isEqualTo(prisonNumber)
            assertThat(it["nomisOffenderId"]).isEqualTo(ownerId.toString())
            assertThat(it["nomisAddressId"]).isEqualTo(addressId.toString())
          },
          isNull(),
        )
      }
    }
  }

  @Nested
  @DisplayName("OFFENDER_EMAIL-INSERTED")
  inner class PersonEmailAdded {
    private val nomisInternetAddressId = 3456L
    private val nomisOffenderId = 123456L
    private val cprContactEmailId = "cpr-email-id"

    @Nested
    inner class WhenCreatedInCpr {
      @BeforeEach
      fun setUp() {
        sendEmailEvent("OFFENDER_EMAIL-INSERTED", auditModuleName = "DPS_SYNCHRONISATION")
          .also { waitForAnyProcessingToComplete("coreperson-email-synchronisation-created-skipped") }
      }

      @Test
      fun `will not create email in CPR`() {
        corePersonCprApiMockServer.verify(0, postRequestedFor(urlPathEqualTo("/syscon-sync/person/A1234BC/contact")))
      }

      @Test
      fun `will track telemetry`() {
        verify(telemetryClient).trackEvent(
          eq("coreperson-email-synchronisation-created-skipped"),
          check {
            assertThat(it["nomisOffenderId"]).isEqualTo(nomisOffenderId.toString())
            assertThat(it["cprContactId"]).isEqualTo(nomisOffenderId.toString())
            assertThat(it["nomisInternetAddressId"]).isEqualTo(nomisInternetAddressId.toString())
          },
          isNull(),
        )
      }
    }

    @Nested
    inner class WhenCreatedInNomis {
      @BeforeEach
      fun setUp() {
        mappingApiMock.stubGetByNomisContactIdOrNull(nomisInternetAddressId, EMAIL, null)
        nomisApiMock.stubGetOffenderEmail(nomisOffenderId, nomisInternetAddressId)
        corePersonCprApiMockServer.stubSyncCreateEmail(
          response = syncCorePersonEmailResponse(nomisInternetAddressId, cprContactEmailId),
        )
        mappingApiMock.stubCreateContactMapping()
        sendEmailEvent("OFFENDER_EMAIL-INSERTED")
          .also { waitForAnyProcessingToComplete("coreperson-email-synchronisation-created-success") }
      }

      @Test
      fun `will check if mapping already exists`() {
        mappingApi.verify(getRequestedFor(urlPathEqualTo("/mapping/core-person/contact/nomis-contact-id/$nomisInternetAddressId/type/EMAIL")))
      }

      @Test
      fun `will retrieve the email from NOMIS`() {
        nomisApi.verify(getRequestedFor(urlPathEqualTo("/core-person/$nomisOffenderId/email/$nomisInternetAddressId")))
      }

      @Test
      fun `will create the email in CPR`() {
        corePersonCprApiMockServer.verify(postRequestedFor(urlPathEqualTo("/syscon-sync/person/A1234BC/contact")))
        val request: SyncPrisonContact = getRequestBody(postRequestedFor(urlPathEqualTo("/syscon-sync/person/A1234BC/contact")))
        with(request) {
          assertThat(nomisContactId).isEqualTo(nomisInternetAddressId)
          assertThat(type).isEqualTo(SyncPrisonContact.Type.EMAIL)
          assertThat(value).isEqualTo("test@example.com")
          assertThat(createUserId).isEqualTo("SYSTEM")
          assertThat(createDateTime).isEqualTo(LocalDateTime.parse("2001-03-03T00:00"))
        }
      }

      @Test
      fun `will create the email mapping`() {
        mappingApi.verify(
          postRequestedFor(urlPathEqualTo("/mapping/core-person/contact"))
            .withRequestBodyJsonPath("nomisContactType", "EMAIL")
            .withRequestBodyJsonPath("mappingType", "NOMIS_CREATED")
            .withRequestBodyJsonPath("cprId", cprContactEmailId)
            .withRequestBodyJsonPath("nomisId", "$nomisInternetAddressId"),
        )
      }

      @Test
      fun `will track telemetry`() {
        verify(telemetryClient).trackEvent(
          eq("coreperson-email-synchronisation-created-success"),
          check {
            assertThat(it["nomisOffenderId"]).isEqualTo(nomisOffenderId.toString())
            assertThat(it["cprContactId"]).isEqualTo(nomisOffenderId.toString())
            assertThat(it["cprContactEmailId"]).isEqualTo(cprContactEmailId)
          },
          isNull(),
        )
      }
    }

    @Nested
    inner class WhenAlreadyCreated {
      @BeforeEach
      fun setUp() {
        mappingApiMock.stubGetByNomisContactIdOrNull(
          nomisInternetAddressId,
          EMAIL,
          CorePersonContactMappingDto(
            nomisContactType = EMAIL,
            cprId = cprContactEmailId,
            nomisId = nomisInternetAddressId,
            nomisPrisonNumber = "A1234BC",
            mappingType = CorePersonContactMappingDto.MappingType.NOMIS_CREATED,
          ),
        )
        sendEmailEvent("OFFENDER_EMAIL-INSERTED")
          .also { waitForAnyProcessingToComplete("coreperson-email-synchronisation-created-ignored") }
      }

      @Test
      fun `will not create email in CPR`() {
        corePersonCprApiMockServer.verify(0, postRequestedFor(urlPathEqualTo("/syscon-sync/person/A1234BC/contact")))
      }

      @Test
      fun `will track telemetry`() {
        verify(telemetryClient).trackEvent(
          ArgumentMatchers.eq("coreperson-email-synchronisation-created-ignored"),
          check {
            assertThat(it["nomisOffenderId"]).isEqualTo(nomisOffenderId.toString())
            assertThat(it["cprContactId"]).isEqualTo(nomisOffenderId.toString())
            assertThat(it["nomisInternetAddressId"]).isEqualTo(nomisInternetAddressId.toString())
            assertThat(it["cprContactEmailId"]).isEqualTo(cprContactEmailId)
          },
          isNull(),
        )
      }
    }

    @Nested
    inner class WhenDuplicateMapping {
      @BeforeEach
      fun setUp() {
        mappingApiMock.stubGetByNomisContactIdOrNull(nomisInternetAddressId, EMAIL, null)
        nomisApiMock.stubGetOffenderEmail(nomisOffenderId, nomisInternetAddressId)
        corePersonCprApiMockServer.stubSyncCreateEmail(
          response = syncCorePersonEmailResponse(nomisInternetAddressId, cprContactEmailId),
        )
        mappingApiMock.stubCreateContactMapping(
          error = DuplicateMappingErrorResponse(
            moreInfo = DuplicateErrorContentObject(
              duplicate = CorePersonContactMappingDto(
                nomisContactType = EMAIL,
                cprId = cprContactEmailId,
                nomisId = nomisInternetAddressId,
                nomisPrisonNumber = "A1234BC",
                mappingType = CorePersonContactMappingDto.MappingType.NOMIS_CREATED,
              ),
              existing = CorePersonContactMappingDto(
                nomisContactType = EMAIL,
                cprId = "existing-cpr-email-id",
                nomisId = nomisInternetAddressId,
                nomisPrisonNumber = "A1234BC",
                mappingType = CorePersonContactMappingDto.MappingType.NOMIS_CREATED,
              ),
            ),
            errorCode = 1409,
            status = DuplicateMappingErrorResponse.Status._409_CONFLICT,
            userMessage = "Duplicate mapping",
          ),
        )
        sendEmailEvent("OFFENDER_EMAIL-INSERTED")
          .also { waitForAnyProcessingToComplete("coreperson-email-mapping-synchronisation-duplicate") }
      }

      @Test
      fun `will create the email in CPR once`() {
        corePersonCprApiMockServer.verify(1, postRequestedFor(urlPathEqualTo("/syscon-sync/person/A1234BC/contact")))
      }

      @Test
      fun `will attempt to create the mapping once`() {
        mappingApi.verify(
          1,
          postRequestedFor(urlPathEqualTo("/mapping/core-person/contact"))
            .withRequestBodyJsonPath("nomisContactType", "EMAIL")
            .withRequestBodyJsonPath("mappingType", "NOMIS_CREATED")
            .withRequestBodyJsonPath("cprId", cprContactEmailId)
            .withRequestBodyJsonPath("nomisId", "$nomisInternetAddressId"),
        )
      }

      @Test
      fun `will track telemetry for both overall success and duplicate mapping`() {
        verify(telemetryClient).trackEvent(
          eq("coreperson-email-synchronisation-created-success"),
          check {
            assertThat(it["nomisOffenderId"]).isEqualTo(nomisOffenderId.toString())
            assertThat(it["cprContactId"]).isEqualTo(nomisOffenderId.toString())
            assertThat(it["nomisInternetAddressId"]).isEqualTo(nomisInternetAddressId.toString())
            assertThat(it["cprContactEmailId"]).isEqualTo(cprContactEmailId)
          },
          isNull(),
        )
        verify(telemetryClient).trackEvent(
          eq("coreperson-email-mapping-synchronisation-duplicate"),
          check {
            assertThat(it["nomisPrisonNumber"]).isEqualTo("A1234BC")
            assertThat(it["existingNomisInternetAddressId"]).isEqualTo(nomisInternetAddressId.toString())
            assertThat(it["existingCprContactId"]).isEqualTo("existing-cpr-email-id")
            assertThat(it["duplicateNomisInternetAddressId"]).isEqualTo(nomisInternetAddressId.toString())
            assertThat(it["duplicateCprContactId"]).isEqualTo(cprContactEmailId)
            assertThat(it["type"]).isEqualTo("EMAIL")
          },
          isNull(),
        )
      }
    }

    @Nested
    inner class MappingCreateFails {
      @BeforeEach
      fun setUp() {
        mappingApiMock.stubGetByNomisContactIdOrNull(nomisInternetAddressId, EMAIL, null)
        nomisApiMock.stubGetOffenderEmail(nomisOffenderId, nomisInternetAddressId)
        corePersonCprApiMockServer.stubSyncCreateEmail(
          response = syncCorePersonEmailResponse(nomisInternetAddressId, cprContactEmailId),
        )
        mappingApiMock.stubCreateContactMappingFollowedBySuccess()
        sendEmailEvent("OFFENDER_EMAIL-INSERTED")
          .also { waitForAnyProcessingToComplete("coreperson-email-mapping-synchronisation-created") }
      }

      @Test
      fun `will create the email in CPR once`() {
        corePersonCprApiMockServer.verify(1, postRequestedFor(urlPathEqualTo("/syscon-sync/person/A1234BC/contact")))
      }

      @Test
      fun `will create the mapping between the CPR and NOMIS records twice`() {
        mappingApi.verify(
          2,
          postRequestedFor(urlPathEqualTo("/mapping/core-person/contact"))
            .withRequestBodyJsonPath("nomisContactType", "EMAIL")
            .withRequestBodyJsonPath("mappingType", "NOMIS_CREATED")
            .withRequestBodyJsonPath("cprId", cprContactEmailId)
            .withRequestBodyJsonPath("nomisId", "$nomisInternetAddressId"),
        )
      }

      @Test
      fun `will track telemetry`() {
        verify(telemetryClient).trackEvent(
          eq("coreperson-email-mapping-synchronisation-created"),
          check {
            assertThat(it["nomisOffenderId"]).isEqualTo(nomisOffenderId.toString())
            assertThat(it["cprContactId"]).isEqualTo(nomisOffenderId.toString())
            assertThat(it["nomisInternetAddressId"]).isEqualTo(nomisInternetAddressId.toString())
            assertThat(it["cprContactEmailId"]).isEqualTo(cprContactEmailId)
          },
          isNull(),
        )
      }
    }

    private fun sendEmailEvent(eventType: String, auditModuleName: String = "NOMIS") = awsSqsCorePersonOffenderEventsClient.sendMessage(
      corePersonQueueOffenderEventsUrl,
      offenderEmailEvent(eventType, nomisOffenderId, nomisInternetAddressId, auditModuleName),
    )
  }

  @Nested
  @DisplayName("OFFENDER_EMAIL-UPDATED")
  inner class PersonEmailUpdated {
    private val nomisInternetAddressId = 3456L
    private val nomisOffenderId = 123456L
    private val cprContactEmailId = "cpr-email-id"

    @Nested
    inner class WhenUpdatedInCpr {
      @BeforeEach
      fun setUp() {
        sendEmailEvent("OFFENDER_EMAIL-UPDATED", auditModuleName = "DPS_SYNCHRONISATION")
          .also { waitForAnyProcessingToComplete("coreperson-email-synchronisation-updated-skipped") }
      }

      @Test
      fun `will not update email in CPR`() {
        corePersonCprApiMockServer.verify(0, putRequestedFor(urlPathEqualTo("/syscon-sync/person/A1234BC/contact/$cprContactEmailId")))
      }

      @Test
      fun `will track telemetry`() {
        verify(telemetryClient).trackEvent(
          eq("coreperson-email-synchronisation-updated-skipped"),
          check {
            assertThat(it["nomisOffenderId"]).isEqualTo(nomisOffenderId.toString())
            assertThat(it["cprContactId"]).isEqualTo(nomisOffenderId.toString())
            assertThat(it["nomisInternetAddressId"]).isEqualTo(nomisInternetAddressId.toString())
          },
          isNull(),
        )
      }
    }

    @Nested
    inner class WhenUpdatedInNomis {
      @BeforeEach
      fun setUp() {
        mappingApiMock.stubGetByNomisContactIdOrNull(
          nomisInternetAddressId,
          EMAIL,
          CorePersonContactMappingDto(
            nomisContactType = EMAIL,
            cprId = cprContactEmailId,
            nomisId = nomisInternetAddressId,
            nomisPrisonNumber = "A1234BC",
            mappingType = CorePersonContactMappingDto.MappingType.NOMIS_CREATED,
          ),
        )
        nomisApiMock.stubGetOffenderEmail(
          offenderId = nomisOffenderId,
          emailAddressId = nomisInternetAddressId,
          emailAddress = offenderEmailAddress(nomisInternetAddressId).copy(
            lastUpdatedByUsername = "T.SWIFT",
            lastUpdatedDateTime = LocalDateTime.parse("2024-10-01T13:31"),
          ),
        )
        corePersonCprApiMockServer.stubSyncUpdateEmail("A1234BC", cprContactEmailId)
        sendEmailEvent("OFFENDER_EMAIL-UPDATED")
          .also { waitForAnyProcessingToComplete("coreperson-email-synchronisation-updated-success") }
      }

      @Test
      fun `will update the email in CPR`() {
        corePersonCprApiMockServer.verify(putRequestedFor(urlPathEqualTo("/syscon-sync/person/A1234BC/contact/$cprContactEmailId")))
        val request: SyncPrisonContact = getRequestBody(putRequestedFor(urlPathEqualTo("/syscon-sync/person/A1234BC/contact/$cprContactEmailId")))
        with(request) {
          assertThat(nomisContactId).isEqualTo(nomisInternetAddressId)
          assertThat(type).isEqualTo(SyncPrisonContact.Type.EMAIL)
          assertThat(value).isEqualTo("test@example.com")
          assertThat(modifyUserId).isEqualTo("T.SWIFT")
          assertThat(modifyDateTime).isEqualTo(LocalDateTime.parse("2024-10-01T13:31"))
        }
      }

      @Test
      fun `will track telemetry`() {
        verify(telemetryClient).trackEvent(
          eq("coreperson-email-synchronisation-updated-success"),
          check {
            assertThat(it["nomisOffenderId"]).isEqualTo(nomisOffenderId.toString())
            assertThat(it["cprContactId"]).isEqualTo(nomisOffenderId.toString())
            assertThat(it["nomisInternetAddressId"]).isEqualTo(nomisInternetAddressId.toString())
            assertThat(it["cprContactEmailId"]).isEqualTo(cprContactEmailId)
          },
          isNull(),
        )
      }
    }

    private fun sendEmailEvent(eventType: String, auditModuleName: String = "NOMIS") = awsSqsCorePersonOffenderEventsClient.sendMessage(
      corePersonQueueOffenderEventsUrl,
      offenderEmailEvent(eventType, nomisOffenderId, nomisInternetAddressId, auditModuleName),
    )
  }

  @Nested
  @DisplayName("OFFENDER_EMAIL-DELETED")
  inner class PersonEmailDeleted {
    private val nomisInternetAddressId = 3456L
    private val nomisOffenderId = 123456L
    private val cprContactEmailId = "cpr-email-id"

    @Nested
    inner class WhenDeletedInCpr {
      @BeforeEach
      fun setUp() {
        sendEmailEvent("OFFENDER_EMAIL-DELETED", auditModuleName = "DPS_SYNCHRONISATION")
          .also { waitForAnyProcessingToComplete("coreperson-email-synchronisation-deleted-skipped") }
      }

      @Test
      fun `will not delete email in CPR`() {
        corePersonCprApiMockServer.verify(0, deleteRequestedFor(urlPathEqualTo("/syscon-sync/person/A1234BC/contact/$cprContactEmailId")))
      }

      @Test
      fun `will not delete the email mapping`() {
        mappingApi.verify(0, deleteRequestedFor(urlPathEqualTo("/mapping/core-person/contact/nomis-contact-id/$nomisInternetAddressId/type/EMAIL")))
      }

      @Test
      fun `will track telemetry`() {
        verify(telemetryClient).trackEvent(
          eq("coreperson-email-synchronisation-deleted-skipped"),
          check {
            assertThat(it["nomisOffenderId"]).isEqualTo(nomisOffenderId.toString())
            assertThat(it["cprContactId"]).isEqualTo(nomisOffenderId.toString())
            assertThat(it["nomisInternetAddressId"]).isEqualTo(nomisInternetAddressId.toString())
          },
          isNull(),
        )
      }
    }

    @Nested
    inner class WhenMappingExists {
      @BeforeEach
      fun setUp() {
        mappingApiMock.stubGetByNomisContactIdOrNull(
          nomisInternetAddressId,
          EMAIL,
          CorePersonContactMappingDto(
            nomisContactType = EMAIL,
            cprId = cprContactEmailId,
            nomisId = nomisInternetAddressId,
            nomisPrisonNumber = "A1234BC",
            mappingType = CorePersonContactMappingDto.MappingType.NOMIS_CREATED,
          ),
        )
        corePersonCprApiMockServer.stubSyncDeleteEmail("A1234BC", cprContactEmailId)
        mappingApiMock.stubDeleteByNomisContactId(nomisInternetAddressId, EMAIL)
        sendEmailEvent("OFFENDER_EMAIL-DELETED")
          .also { waitForAnyProcessingToComplete("coreperson-email-synchronisation-deleted-success") }
      }

      @Test
      fun `will delete the email in CPR`() {
        corePersonCprApiMockServer.verify(deleteRequestedFor(urlPathEqualTo("/syscon-sync/person/A1234BC/contact/$cprContactEmailId")))
      }

      @Test
      fun `will delete the email mapping`() {
        mappingApi.verify(deleteRequestedFor(urlPathEqualTo("/mapping/core-person/contact/nomis-contact-id/$nomisInternetAddressId/type/EMAIL")))
      }

      @Test
      fun `will track telemetry`() {
        verify(telemetryClient).trackEvent(
          eq("coreperson-email-synchronisation-deleted-success"),
          check {
            assertThat(it["nomisOffenderId"]).isEqualTo(nomisOffenderId.toString())
            assertThat(it["cprContactId"]).isEqualTo(nomisOffenderId.toString())
            assertThat(it["nomisInternetAddressId"]).isEqualTo(nomisInternetAddressId.toString())
            assertThat(it["cprContactEmailId"]).isEqualTo(cprContactEmailId)
          },
          isNull(),
        )
      }
    }

    @Nested
    inner class WhenMappingDoesNotExist {
      @BeforeEach
      fun setUp() {
        mappingApiMock.stubGetByNomisContactIdOrNull(nomisInternetAddressId, EMAIL, null)
        sendEmailEvent("OFFENDER_EMAIL-DELETED")
          .also { waitForAnyProcessingToComplete("coreperson-email-synchronisation-deleted-ignored") }
      }

      @Test
      fun `will not delete an email in CPR`() {
        corePersonCprApiMockServer.verify(0, deleteRequestedFor(urlPathEqualTo("/syscon-sync/person/A1234BC/contact/$cprContactEmailId")))
      }

      @Test
      fun `will track telemetry`() {
        verify(telemetryClient).trackEvent(
          eq("coreperson-email-synchronisation-deleted-ignored"),
          check {
            assertThat(it["nomisOffenderId"]).isEqualTo(nomisOffenderId.toString())
            assertThat(it["cprContactId"]).isEqualTo(nomisOffenderId.toString())
            assertThat(it["nomisInternetAddressId"]).isEqualTo(nomisInternetAddressId.toString())
          },
          isNull(),
        )
      }
    }

    private fun sendEmailEvent(eventType: String, auditModuleName: String = "NOMIS") = awsSqsCorePersonOffenderEventsClient.sendMessage(
      corePersonQueueOffenderEventsUrl,
      offenderEmailEvent(eventType, nomisOffenderId, nomisInternetAddressId, auditModuleName),
    )
  }

  @Nested
  @DisplayName("OFFENDER_PHONE")
  inner class OffenderPhone {
    private val offenderId = 123456L
    private val phoneId = 7890L
    private val prisonNumber = "A1234BC"
    private val cprPhoneId = "cpr-phone-id"

    @Nested
    @DisplayName("OFFENDER_PHONE-INSERTED")
    inner class OffenderPhoneAdded {
      @Nested
      inner class WhenCreatedInDps {
        @BeforeEach
        fun setUp() {
          sendPhoneEvent("OFFENDER_PHONE-INSERTED", auditModuleName = "DPS_SYNCHRONISATION")
            .also { waitForAnyProcessingToComplete("coreperson-phone-synchronisation-created-skipped") }
        }

        @Test
        fun `will not create a contact in CPR`() {
          corePersonCprApiMockServer.verify(0, postRequestedFor(urlPathEqualTo("/syscon-sync/person/$prisonNumber/contact")))
        }

        @Test
        fun `will track telemetry`() {
          verifyPhoneTelemetry("coreperson-phone-synchronisation-created-skipped")
        }
      }

      @Nested
      inner class WhenCreatedInNomis {
        @BeforeEach
        fun setUp() {
          mappingApiMock.stubGetByNomisContactIdOrNull(phoneId, PHONE, null)
          nomisApiMock.stubGetOffenderPhone(offenderId, phoneId)
          corePersonCprApiMockServer.stubSyncCreateEmail(
            prisonNumber = prisonNumber,
            response = syncCorePersonEmailResponse(phoneId, cprPhoneId),
          )
          mappingApiMock.stubCreateContactMapping()
          sendPhoneEvent("OFFENDER_PHONE-INSERTED")
            .also { waitForAnyProcessingToComplete("coreperson-phone-synchronisation-created-success") }
        }

        @Test
        fun `will check if the phone mapping already exists`() {
          mappingApi.verify(getRequestedFor(urlPathEqualTo("/mapping/core-person/contact/nomis-contact-id/$phoneId/type/PHONE")))
        }

        @Test
        fun `will retrieve the phone from NOMIS and create a CPR contact`() {
          nomisApi.verify(getRequestedFor(urlPathEqualTo("/core-person/$offenderId/phone/$phoneId")))
          val requestPattern = postRequestedFor(urlPathEqualTo("/syscon-sync/person/$prisonNumber/contact"))
          corePersonCprApiMockServer.verify(requestPattern)
          val request: SyncPrisonContact = getRequestBody(requestPattern)
          assertThat(request.nomisContactId).isEqualTo(phoneId)
          assertThat(request.type).isEqualTo(SyncPrisonContact.Type.HOME)
          assertThat(request.value).isEqualTo("0114 123 4567")
          assertThat(request.extension).isEqualTo("123")
          assertThat(request.createUserId).isEqualTo("SYSTEM")
          assertThat(request.createDateTime).isEqualTo(LocalDateTime.parse("2001-03-03T00:00"))
        }

        @Test
        fun `will create the phone mapping`() {
          mappingApi.verify(
            postRequestedFor(urlPathEqualTo("/mapping/core-person/contact"))
              .withRequestBodyJsonPath("nomisContactType", "PHONE")
              .withRequestBodyJsonPath("mappingType", "NOMIS_CREATED")
              .withRequestBodyJsonPath("cprId", cprPhoneId)
              .withRequestBodyJsonPath("nomisId", "$phoneId")
              .withRequestBodyJsonPath("nomisPrisonNumber", prisonNumber),
          )
        }

        @Test
        fun `will track telemetry`() {
          verify(telemetryClient).trackEvent(
            eq("coreperson-phone-synchronisation-created-success"),
            check {
              assertThat(it["prisonNumber"]).isEqualTo(prisonNumber)
              assertThat(it["nomisOffenderId"]).isEqualTo(offenderId.toString())
              assertThat(it["nomisPhoneId"]).isEqualTo(phoneId.toString())
              assertThat(it["cprPhoneId"]).isEqualTo(cprPhoneId)
            },
            isNull(),
          )
        }
      }

      @Nested
      inner class WhenAlreadyCreated {
        @BeforeEach
        fun setUp() {
          mappingApiMock.stubGetByNomisContactIdOrNull(phoneId, PHONE, phoneMapping())
          sendPhoneEvent("OFFENDER_PHONE-INSERTED")
            .also { waitForAnyProcessingToComplete("coreperson-phone-synchronisation-created-ignored") }
        }

        @Test
        fun `will not create a contact in CPR`() {
          corePersonCprApiMockServer.verify(0, postRequestedFor(urlPathEqualTo("/syscon-sync/person/$prisonNumber/contact")))
        }

        @Test
        fun `will track telemetry`() {
          verify(telemetryClient).trackEvent(
            eq("coreperson-phone-synchronisation-created-ignored"),
            check {
              assertThat(it["prisonNumber"]).isEqualTo(prisonNumber)
              assertThat(it["nomisOffenderId"]).isEqualTo(offenderId.toString())
              assertThat(it["nomisPhoneId"]).isEqualTo(phoneId.toString())
              assertThat(it["cprPhoneId"]).isEqualTo(cprPhoneId)
            },
            isNull(),
          )
        }
      }

      @Nested
      inner class WhenDuplicateMapping {
        @BeforeEach
        fun setUp() {
          mappingApiMock.stubGetByNomisContactIdOrNull(phoneId, PHONE, null)
          nomisApiMock.stubGetOffenderPhone(offenderId, phoneId)
          corePersonCprApiMockServer.stubSyncCreateEmail(
            prisonNumber = prisonNumber,
            response = syncCorePersonEmailResponse(phoneId, cprPhoneId),
          )
          mappingApiMock.stubCreateContactMapping(
            error = DuplicateMappingErrorResponse(
              moreInfo = DuplicateErrorContentObject(
                duplicate = phoneMapping(cprId = cprPhoneId),
                existing = phoneMapping(cprId = "existing-cpr-phone-id"),
              ),
              errorCode = 1409,
              status = DuplicateMappingErrorResponse.Status._409_CONFLICT,
              userMessage = "Duplicate mapping",
            ),
          )
          sendPhoneEvent("OFFENDER_PHONE-INSERTED")
            .also { waitForAnyProcessingToComplete("coreperson-phone-mapping-synchronisation-duplicate") }
        }

        @Test
        fun `will create the contact and attempt to create the mapping once`() {
          corePersonCprApiMockServer.verify(1, postRequestedFor(urlPathEqualTo("/syscon-sync/person/$prisonNumber/contact")))
          mappingApi.verify(1, postRequestedFor(urlPathEqualTo("/mapping/core-person/contact")))
        }

        @Test
        fun `will track overall success and duplicate mapping`() {
          verifyPhoneTelemetry("coreperson-phone-synchronisation-created-success", cprPhoneId)
          verify(telemetryClient).trackEvent(
            eq("coreperson-phone-mapping-synchronisation-duplicate"),
            check {
              assertThat(it["nomisPrisonNumber"]).isEqualTo(prisonNumber)
              assertThat(it["existingNomisPhoneId"]).isEqualTo(phoneId.toString())
              assertThat(it["existingCprPhoneId"]).isEqualTo("existing-cpr-phone-id")
              assertThat(it["duplicateNomisPhoneId"]).isEqualTo(phoneId.toString())
              assertThat(it["duplicateCprPhoneId"]).isEqualTo(cprPhoneId)
              assertThat(it["type"]).isEqualTo("PHONE")
            },
            isNull(),
          )
        }
      }

      @Nested
      inner class MappingCreateFails {
        @BeforeEach
        fun setUp() {
          mappingApiMock.stubGetByNomisContactIdOrNull(phoneId, PHONE, null)
          nomisApiMock.stubGetOffenderPhone(offenderId, phoneId)
          corePersonCprApiMockServer.stubSyncCreateEmail(
            prisonNumber = prisonNumber,
            response = syncCorePersonEmailResponse(phoneId, cprPhoneId),
          )
          mappingApiMock.stubCreateContactMappingFollowedBySuccess()
          sendPhoneEvent("OFFENDER_PHONE-INSERTED")
            .also { waitForAnyProcessingToComplete("coreperson-phone-mapping-synchronisation-created") }
        }

        @Test
        fun `will create the contact once and retry creating the phone mapping`() {
          corePersonCprApiMockServer.verify(1, postRequestedFor(urlPathEqualTo("/syscon-sync/person/$prisonNumber/contact")))
          mappingApi.verify(2, postRequestedFor(urlPathEqualTo("/mapping/core-person/contact")))
        }

        @Test
        fun `will track successful mapping retry`() {
          verifyPhoneTelemetry("coreperson-phone-mapping-synchronisation-created", cprPhoneId)
        }
      }
    }

    @Nested
    @DisplayName("OFFENDER_PHONE-UPDATED")
    inner class OffenderPhoneUpdated {
      @Nested
      inner class WhenUpdatedInDps {
        @BeforeEach
        fun setUp() {
          sendPhoneEvent("OFFENDER_PHONE-UPDATED", auditModuleName = "DPS_SYNCHRONISATION")
            .also { waitForAnyProcessingToComplete("coreperson-phone-synchronisation-updated-skipped") }
        }

        @Test
        fun `will not update the contact in CPR`() {
          corePersonCprApiMockServer.verify(0, putRequestedFor(urlPathEqualTo("/syscon-sync/person/$prisonNumber/contact/$cprPhoneId")))
        }

        @Test
        fun `will track telemetry`() {
          verifyPhoneTelemetry("coreperson-phone-synchronisation-updated-skipped")
        }
      }

      @Nested
      inner class WhenUpdatedInNomis {
        @BeforeEach
        fun setUp() {
          mappingApiMock.stubGetByNomisContactIdOrNull(phoneId, PHONE, phoneMapping())
          nomisApiMock.stubGetOffenderPhone(
            offenderId,
            phoneId,
            phone = offenderPhoneNumber(phoneId).copy(
              number = "07700 900123",
              lastUpdatedByUsername = "T.SMITH",
              lastUpdatedDateTime = LocalDateTime.parse("2024-10-01T13:31"),
            ),
          )
          corePersonCprApiMockServer.stubSyncUpdateEmail(prisonNumber, cprPhoneId)
          sendPhoneEvent("OFFENDER_PHONE-UPDATED")
            .also { waitForAnyProcessingToComplete("coreperson-phone-synchronisation-updated-success") }
        }

        @Test
        fun `will retrieve the phone from NOMIS and update the CPR contact`() {
          nomisApi.verify(getRequestedFor(urlPathEqualTo("/core-person/$offenderId/phone/$phoneId")))
          val requestPattern = putRequestedFor(urlPathEqualTo("/syscon-sync/person/$prisonNumber/contact/$cprPhoneId"))
          corePersonCprApiMockServer.verify(requestPattern)
          val request: SyncPrisonContact = getRequestBody(requestPattern)
          assertThat(request.nomisContactId).isEqualTo(phoneId)
          assertThat(request.type).isEqualTo(SyncPrisonContact.Type.HOME)
          assertThat(request.value).isEqualTo("07700 900123")
          assertThat(request.modifyUserId).isEqualTo("T.SMITH")
          assertThat(request.modifyDateTime).isEqualTo(LocalDateTime.parse("2024-10-01T13:31"))
        }

        @Test
        fun `will track telemetry`() {
          verifyPhoneTelemetry("coreperson-phone-synchronisation-updated-success", cprPhoneId)
        }
      }
    }

    @Nested
    @DisplayName("OFFENDER_PHONE-DELETED")
    inner class OffenderPhoneDeleted {
      @Nested
      inner class WhenDeletedInDps {
        @BeforeEach
        fun setUp() {
          sendPhoneEvent("OFFENDER_PHONE-DELETED", auditModuleName = "DPS_SYNCHRONISATION")
            .also { waitForAnyProcessingToComplete("coreperson-phone-synchronisation-deleted-skipped") }
        }

        @Test
        fun `will not delete the contact in CPR or the phone mapping`() {
          corePersonCprApiMockServer.verify(0, deleteRequestedFor(urlPathEqualTo("/syscon-sync/person/$prisonNumber/contact/$cprPhoneId")))
          mappingApi.verify(0, deleteRequestedFor(urlPathEqualTo("/mapping/core-person/contact/nomis-contact-id/$phoneId/type/PHONE")))
        }

        @Test
        fun `will track telemetry`() {
          verifyPhoneTelemetry("coreperson-phone-synchronisation-deleted-skipped")
        }
      }

      @Nested
      inner class WhenMappingExists {
        @BeforeEach
        fun setUp() {
          mappingApiMock.stubGetByNomisContactIdOrNull(
            phoneId,
            PHONE,
            CorePersonContactMappingDto(
              nomisContactType = PHONE,
              cprId = cprPhoneId,
              nomisId = phoneId,
              nomisPrisonNumber = prisonNumber,
              mappingType = CorePersonContactMappingDto.MappingType.NOMIS_CREATED,
            ),
          )
          corePersonCprApiMockServer.stubSyncDeleteEmail(prisonNumber, cprPhoneId)
          mappingApiMock.stubDeleteByNomisContactId(phoneId, PHONE)
          sendPhoneEvent("OFFENDER_PHONE-DELETED")
            .also { waitForAnyProcessingToComplete("coreperson-phone-synchronisation-deleted-success") }
        }

        @Test
        fun `will delete the CPR contact and phone mapping`() {
          corePersonCprApiMockServer.verify(deleteRequestedFor(urlPathEqualTo("/syscon-sync/person/$prisonNumber/contact/$cprPhoneId")))
          mappingApi.verify(deleteRequestedFor(urlPathEqualTo("/mapping/core-person/contact/nomis-contact-id/$phoneId/type/PHONE")))
        }

        @Test
        fun `will track telemetry`() {
          verifyPhoneTelemetry("coreperson-phone-synchronisation-deleted-success", cprPhoneId)
        }
      }

      @Nested
      inner class WhenMappingDoesNotExist {
        @BeforeEach
        fun setUp() {
          mappingApiMock.stubGetByNomisContactIdOrNull(phoneId, PHONE, null)
          sendPhoneEvent("OFFENDER_PHONE-DELETED")
            .also { waitForAnyProcessingToComplete("coreperson-phone-synchronisation-deleted-ignored") }
        }

        @Test
        fun `will not delete a contact in CPR`() {
          corePersonCprApiMockServer.verify(0, deleteRequestedFor(urlPathEqualTo("/syscon-sync/person/$prisonNumber/contact/$cprPhoneId")))
        }

        @Test
        fun `will track telemetry`() {
          verifyPhoneTelemetry("coreperson-phone-synchronisation-deleted-ignored")
        }
      }
    }

    private fun phoneMapping(cprId: String = cprPhoneId) = CorePersonContactMappingDto(
      nomisContactType = PHONE,
      cprId = cprId,
      nomisId = phoneId,
      nomisPrisonNumber = prisonNumber,
      mappingType = CorePersonContactMappingDto.MappingType.NOMIS_CREATED,
    )

    private fun verifyPhoneTelemetry(eventName: String, mappedPhoneId: String? = null) {
      verify(telemetryClient).trackEvent(
        eq(eventName),
        check {
          assertThat(it["prisonNumber"]).isEqualTo(prisonNumber)
          assertThat(it["nomisOffenderId"]).isEqualTo(offenderId.toString())
          assertThat(it["nomisPhoneId"]).isEqualTo(phoneId.toString())
          mappedPhoneId?.let { cprId -> assertThat(it["cprPhoneId"]).isEqualTo(cprId) }
        },
        isNull(),
      )
    }

    private fun sendPhoneEvent(eventType: String, auditModuleName: String = "NOMIS") = awsSqsCorePersonOffenderEventsClient.sendMessage(
      corePersonQueueOffenderEventsUrl,
      offenderPhoneEvent(eventType, offenderId, phoneId, null, auditModuleName),
    )
  }

  @Nested
  @DisplayName("OFFENDER_ADDRESS_PHONE")
  inner class OffenderAddressPhone {
    private val offenderId = 123456L
    private val phoneId = 7890L
    private val addressId = 3456L
    private val prisonNumber = "A1234BC"
    private val cprPhoneId = "cpr-phone-id"

    @Nested
    @DisplayName("OFFENDER_ADDRESS_PHONE-INSERTED")
    inner class OffenderAddressPhoneAdded {
      @Nested
      inner class WhenCreatedInDps {
        @BeforeEach
        fun setUp() {
          sendPhoneEvent("OFFENDER_ADDRESS_PHONE-INSERTED", auditModuleName = "DPS_SYNCHRONISATION")
            .also { waitForAnyProcessingToComplete("coreperson-phone-synchronisation-created-skipped") }
        }

        @Test
        fun `will not create a contact in CPR`() {
          corePersonCprApiMockServer.verify(0, postRequestedFor(urlPathEqualTo("/syscon-sync/person/$prisonNumber/address/cpr-address-id/contact")))
        }

        @Test
        fun `will track telemetry including address id`() {
          verifyAddressPhoneTelemetry("coreperson-phone-synchronisation-created-skipped")
        }
      }

      @Nested
      inner class WhenCreatedInNomis {
        @BeforeEach
        fun setUp() {
          mappingApiMock.stubGetByNomisContactIdOrNull(phoneId, PHONE, null)
          mappingApiMock.stubGetByNomisAddressIdOrNull(addressId, addressMapping())
          nomisApiMock.stubGetOffenderAddressPhone(offenderId, addressId, phoneId)
          corePersonCprApiMockServer.stubSyncCreateAddressContact(
            prisonNumber = prisonNumber,
            cprAddressId = "cpr-address-id",
            response = syncCorePersonEmailResponse(phoneId, cprPhoneId),
          )
          mappingApiMock.stubCreateContactMapping()
          sendPhoneEvent("OFFENDER_ADDRESS_PHONE-INSERTED")
            .also { waitForAnyProcessingToComplete("coreperson-phone-synchronisation-created-success") }
        }

        @Test
        fun `will check if mapping exists and retrieve the address phone from NOMIS`() {
          mappingApi.verify(getRequestedFor(urlPathEqualTo("/mapping/core-person/contact/nomis-contact-id/$phoneId/type/PHONE")))
          mappingApi.verify(getRequestedFor(urlPathEqualTo("/mapping/core-person/address/nomis-address-id/$addressId")))
          nomisApi.verify(getRequestedFor(urlPathEqualTo("/core-person/$offenderId/address/$addressId/phone/$phoneId")))
        }

        @Test
        fun `will create the CPR contact and phone mapping`() {
          val requestPattern = postRequestedFor(urlPathEqualTo("/syscon-sync/person/$prisonNumber/address/cpr-address-id/contact"))
          corePersonCprApiMockServer.verify(requestPattern)
          val request: SyncPrisonContact = getRequestBody(requestPattern)
          assertThat(request.nomisContactId).isEqualTo(phoneId)
          assertThat(request.type).isEqualTo(SyncPrisonContact.Type.HOME)
          assertThat(request.value).isEqualTo("0114 123 4567")
          mappingApi.verify(
            postRequestedFor(urlPathEqualTo("/mapping/core-person/contact"))
              .withRequestBodyJsonPath("nomisContactType", "PHONE")
              .withRequestBodyJsonPath("mappingType", "NOMIS_CREATED")
              .withRequestBodyJsonPath("cprId", cprPhoneId)
              .withRequestBodyJsonPath("nomisId", "$phoneId")
              .withRequestBodyJsonPath("nomisPrisonNumber", prisonNumber),
          )
        }

        @Test
        fun `will track telemetry including address id`() {
          verifyAddressPhoneTelemetry("coreperson-phone-synchronisation-created-success", cprPhoneId)
        }
      }

      @Nested
      inner class WhenAlreadyCreated {
        @BeforeEach
        fun setUp() {
          mappingApiMock.stubGetByNomisContactIdOrNull(phoneId, PHONE, phoneMapping())
          sendPhoneEvent("OFFENDER_ADDRESS_PHONE-INSERTED")
            .also { waitForAnyProcessingToComplete("coreperson-phone-synchronisation-created-ignored") }
        }

        @Test
        fun `will not create a contact in CPR`() {
          corePersonCprApiMockServer.verify(0, postRequestedFor(urlPathEqualTo("/syscon-sync/person/$prisonNumber/address/cpr-address-id/contact")))
        }

        @Test
        fun `will track telemetry including address id`() {
          verifyAddressPhoneTelemetry("coreperson-phone-synchronisation-created-ignored", cprPhoneId)
        }
      }

      @Nested
      inner class WhenDuplicateMapping {
        @BeforeEach
        fun setUp() {
          mappingApiMock.stubGetByNomisContactIdOrNull(phoneId, PHONE, null)
          mappingApiMock.stubGetByNomisAddressIdOrNull(addressId, addressMapping())
          nomisApiMock.stubGetOffenderAddressPhone(offenderId, addressId, phoneId)
          corePersonCprApiMockServer.stubSyncCreateAddressContact(
            prisonNumber = prisonNumber,
            cprAddressId = "cpr-address-id",
            response = syncCorePersonEmailResponse(phoneId, cprPhoneId),
          )
          mappingApiMock.stubCreateContactMapping(
            error = DuplicateMappingErrorResponse(
              moreInfo = DuplicateErrorContentObject(
                duplicate = phoneMapping(cprId = cprPhoneId),
                existing = phoneMapping(cprId = "existing-cpr-phone-id"),
              ),
              errorCode = 1409,
              status = DuplicateMappingErrorResponse.Status._409_CONFLICT,
              userMessage = "Duplicate mapping",
            ),
          )
          sendPhoneEvent("OFFENDER_ADDRESS_PHONE-INSERTED")
            .also { waitForAnyProcessingToComplete("coreperson-phone-mapping-synchronisation-duplicate") }
        }

        @Test
        fun `will create the CPR contact and attempt the mapping once`() {
          corePersonCprApiMockServer.verify(1, postRequestedFor(urlPathEqualTo("/syscon-sync/person/$prisonNumber/address/cpr-address-id/contact")))
          mappingApi.verify(1, postRequestedFor(urlPathEqualTo("/mapping/core-person/contact")))
        }

        @Test
        fun `will track duplicate mapping and successful contact creation`() {
          verifyAddressPhoneTelemetry("coreperson-phone-synchronisation-created-success", cprPhoneId)
          verify(telemetryClient).trackEvent(
            eq("coreperson-phone-mapping-synchronisation-duplicate"),
            check {
              assertThat(it["nomisPrisonNumber"]).isEqualTo(prisonNumber)
              assertThat(it["existingNomisPhoneId"]).isEqualTo(phoneId.toString())
              assertThat(it["existingCprPhoneId"]).isEqualTo("existing-cpr-phone-id")
              assertThat(it["duplicateNomisPhoneId"]).isEqualTo(phoneId.toString())
              assertThat(it["duplicateCprPhoneId"]).isEqualTo(cprPhoneId)
              assertThat(it["type"]).isEqualTo("PHONE")
            },
            isNull(),
          )
        }
      }

      @Nested
      inner class MappingCreateFails {
        @BeforeEach
        fun setUp() {
          mappingApiMock.stubGetByNomisContactIdOrNull(phoneId, PHONE, null)
          mappingApiMock.stubGetByNomisAddressIdOrNull(addressId, addressMapping())
          nomisApiMock.stubGetOffenderAddressPhone(offenderId, addressId, phoneId)
          corePersonCprApiMockServer.stubSyncCreateAddressContact(
            prisonNumber = prisonNumber,
            cprAddressId = "cpr-address-id",
            response = syncCorePersonEmailResponse(phoneId, cprPhoneId),
          )
          mappingApiMock.stubCreateContactMappingFollowedBySuccess()
          sendPhoneEvent("OFFENDER_ADDRESS_PHONE-INSERTED")
            .also { waitForAnyProcessingToComplete("coreperson-phone-mapping-synchronisation-created") }
        }

        @Test
        fun `will create the CPR contact once and retry the phone mapping`() {
          corePersonCprApiMockServer.verify(1, postRequestedFor(urlPathEqualTo("/syscon-sync/person/$prisonNumber/address/cpr-address-id/contact")))
          mappingApi.verify(2, postRequestedFor(urlPathEqualTo("/mapping/core-person/contact")))
        }

        @Test
        fun `will track the successful mapping retry including address id`() {
          verifyAddressPhoneTelemetry("coreperson-phone-mapping-synchronisation-created", cprPhoneId)
        }
      }

      @Nested
      inner class WhenAddressMappingDoesNotExist {
        @BeforeEach
        fun setUp() {
          mappingApiMock.stubGetByNomisContactIdOrNull(phoneId, PHONE, null)
          mappingApiMock.stubGetByNomisAddressIdOrNull(addressId, null)
          sendPhoneEvent("OFFENDER_ADDRESS_PHONE-INSERTED")
            .also { waitForAnyProcessingToComplete("coreperson-phone-synchronisation-created-error", times = 2) }
        }

        @Test
        fun `will retry and send the event to the DLQ without creating a contact`() {
          mappingApi.verify(2, getRequestedFor(urlPathEqualTo("/mapping/core-person/address/nomis-address-id/$addressId")))
          nomisApi.verify(0, getRequestedFor(urlPathEqualTo("/core-person/$offenderId/address/$addressId/phone/$phoneId")))
          corePersonCprApiMockServer.verify(
            0,
            postRequestedFor(urlPathEqualTo("/syscon-sync/person/$prisonNumber/address/cpr-address-id/contact")),
          )
          await untilAsserted {
            assertThat(corePersonOffenderEventsQueue.countAllMessagesOnDLQQueue()).isEqualTo(1)
          }
        }

        @Test
        fun `will track the missing address mapping error for each attempt`() {
          verifyAddressPhoneRetryTelemetry(
            "coreperson-phone-synchronisation-created-error",
            "Received OFFENDER_ADDRESS_PHONE-INSERTED for address $addressId that has never been created",
          )
        }
      }
    }

    @Nested
    @DisplayName("OFFENDER_ADDRESS_PHONE-UPDATED")
    inner class OffenderAddressPhoneUpdated {
      @Nested
      inner class WhenUpdatedInDps {
        @BeforeEach
        fun setUp() {
          sendPhoneEvent("OFFENDER_ADDRESS_PHONE-UPDATED", auditModuleName = "DPS_SYNCHRONISATION")
            .also { waitForAnyProcessingToComplete("coreperson-phone-synchronisation-updated-skipped") }
        }

        @Test
        fun `will not update the contact in CPR`() {
          corePersonCprApiMockServer.verify(0, putRequestedFor(urlPathEqualTo("/syscon-sync/person/$prisonNumber/address/cpr-address-id/contact/$cprPhoneId")))
        }

        @Test
        fun `will track telemetry including address id`() {
          verifyAddressPhoneTelemetry("coreperson-phone-synchronisation-updated-skipped")
        }
      }

      @Nested
      inner class WhenUpdatedInNomis {
        @BeforeEach
        fun setUp() {
          mappingApiMock.stubGetByNomisContactIdOrNull(phoneId, PHONE, phoneMapping())
          mappingApiMock.stubGetByNomisAddressIdOrNull(addressId, addressMapping())
          nomisApiMock.stubGetOffenderAddressPhone(
            offenderId,
            addressId,
            phoneId,
            phone = offenderPhoneNumber(phoneId).copy(
              number = "07700 900123",
              lastUpdatedByUsername = "T.SMITH",
              lastUpdatedDateTime = LocalDateTime.parse("2024-10-01T13:31"),
            ),
          )
          corePersonCprApiMockServer.stubSyncUpdateAddressContact(prisonNumber, "cpr-address-id", cprPhoneId)
          sendPhoneEvent("OFFENDER_ADDRESS_PHONE-UPDATED")
            .also { waitForAnyProcessingToComplete("coreperson-phone-synchronisation-updated-success") }
        }

        @Test
        fun `will retrieve the address phone from NOMIS and update the CPR contact`() {
          mappingApi.verify(getRequestedFor(urlPathEqualTo("/mapping/core-person/contact/nomis-contact-id/$phoneId/type/PHONE")))
          mappingApi.verify(getRequestedFor(urlPathEqualTo("/mapping/core-person/address/nomis-address-id/$addressId")))
          nomisApi.verify(getRequestedFor(urlPathEqualTo("/core-person/$offenderId/address/$addressId/phone/$phoneId")))
          val requestPattern = putRequestedFor(urlPathEqualTo("/syscon-sync/person/$prisonNumber/address/cpr-address-id/contact/$cprPhoneId"))
          corePersonCprApiMockServer.verify(requestPattern)
          val request: SyncPrisonContact = getRequestBody(requestPattern)
          assertThat(request.nomisContactId).isEqualTo(phoneId)
          assertThat(request.type).isEqualTo(SyncPrisonContact.Type.HOME)
          assertThat(request.value).isEqualTo("07700 900123")
          assertThat(request.modifyUserId).isEqualTo("T.SMITH")
          assertThat(request.modifyDateTime).isEqualTo(LocalDateTime.parse("2024-10-01T13:31"))
        }

        @Test
        fun `will track telemetry including address id`() {
          verifyAddressPhoneTelemetry("coreperson-phone-synchronisation-updated-success", cprPhoneId)
        }
      }

      @Nested
      inner class WhenAddressMappingDoesNotExist {
        @BeforeEach
        fun setUp() {
          mappingApiMock.stubGetByNomisContactIdOrNull(phoneId, PHONE, phoneMapping())
          mappingApiMock.stubGetByNomisAddressIdOrNull(addressId, null)
          sendPhoneEvent("OFFENDER_ADDRESS_PHONE-UPDATED")
            .also { waitForAnyProcessingToComplete("coreperson-phone-synchronisation-updated-error", times = 2) }
        }

        @Test
        fun `will retry and send the event to the DLQ without updating the contact`() {
          mappingApi.verify(2, getRequestedFor(urlPathEqualTo("/mapping/core-person/address/nomis-address-id/$addressId")))
          nomisApi.verify(0, getRequestedFor(urlPathEqualTo("/core-person/$offenderId/address/$addressId/phone/$phoneId")))
          corePersonCprApiMockServer.verify(
            0,
            putRequestedFor(urlPathEqualTo("/syscon-sync/person/$prisonNumber/address/cpr-address-id/contact/$cprPhoneId")),
          )
          await untilAsserted {
            assertThat(corePersonOffenderEventsQueue.countAllMessagesOnDLQQueue()).isEqualTo(1)
          }
        }

        @Test
        fun `will track the missing address mapping error for each attempt`() {
          verifyAddressPhoneRetryTelemetry(
            "coreperson-phone-synchronisation-updated-error",
            "Received OFFENDER_ADDRESS_PHONE-UPDATED for address $addressId that has never been created",
          )
        }
      }
    }

    @Nested
    @DisplayName("OFFENDER_ADDRESS_PHONE-DELETED")
    inner class OffenderAddressPhoneDeleted {
      @Nested
      inner class WhenDeletedInDps {
        @BeforeEach
        fun setUp() {
          sendPhoneEvent("OFFENDER_ADDRESS_PHONE-DELETED", auditModuleName = "DPS_SYNCHRONISATION")
            .also { waitForAnyProcessingToComplete("coreperson-phone-synchronisation-deleted-skipped") }
        }

        @Test
        fun `will not delete the contact in CPR or the phone mapping`() {
          corePersonCprApiMockServer.verify(0, deleteRequestedFor(urlPathEqualTo("/syscon-sync/person/$prisonNumber/address/contact/$cprPhoneId")))
          mappingApi.verify(0, deleteRequestedFor(urlPathEqualTo("/mapping/core-person/contact/nomis-contact-id/$phoneId/type/PHONE")))
        }

        @Test
        fun `will track telemetry including address id`() {
          verifyAddressPhoneTelemetry("coreperson-phone-synchronisation-deleted-skipped")
        }
      }

      @Nested
      inner class WhenMappingExists {
        @BeforeEach
        fun setUp() {
          mappingApiMock.stubGetByNomisContactIdOrNull(phoneId, PHONE, phoneMapping())
          mappingApiMock.stubGetByNomisAddressIdOrNull(addressId, addressMapping())
          corePersonCprApiMockServer.stubSyncDeleteAddressContact(prisonNumber, cprPhoneId)
          mappingApiMock.stubDeleteByNomisContactId(phoneId, PHONE)
          sendPhoneEvent("OFFENDER_ADDRESS_PHONE-DELETED")
            .also { waitForAnyProcessingToComplete("coreperson-phone-synchronisation-deleted-success") }
        }

        @Test
        fun `will delete the CPR contact and phone mapping`() {
          mappingApi.verify(getRequestedFor(urlPathEqualTo("/mapping/core-person/address/nomis-address-id/$addressId")))
          corePersonCprApiMockServer.verify(deleteRequestedFor(urlPathEqualTo("/syscon-sync/person/$prisonNumber/address/contact/$cprPhoneId")))
          mappingApi.verify(deleteRequestedFor(urlPathEqualTo("/mapping/core-person/contact/nomis-contact-id/$phoneId/type/PHONE")))
        }

        @Test
        fun `will track telemetry including address id`() {
          verifyAddressPhoneTelemetry("coreperson-phone-synchronisation-deleted-success", cprPhoneId)
        }
      }

      @Nested
      inner class WhenMappingDoesNotExist {
        @BeforeEach
        fun setUp() {
          mappingApiMock.stubGetByNomisContactIdOrNull(phoneId, PHONE, null)
          sendPhoneEvent("OFFENDER_ADDRESS_PHONE-DELETED")
            .also { waitForAnyProcessingToComplete("coreperson-phone-synchronisation-deleted-ignored") }
        }

        @Test
        fun `will not delete a contact in CPR`() {
          corePersonCprApiMockServer.verify(0, deleteRequestedFor(urlPathEqualTo("/syscon-sync/person/$prisonNumber/address/cpr-address-id/contact/$cprPhoneId")))
        }

        @Test
        fun `will track telemetry including address id`() {
          verifyAddressPhoneTelemetry("coreperson-phone-synchronisation-deleted-ignored")
        }
      }

      @Nested
      inner class WhenAddressMappingDoesNotExist {
        @BeforeEach
        fun setUp() {
          mappingApiMock.stubGetByNomisContactIdOrNull(phoneId, PHONE, phoneMapping())
          mappingApiMock.stubGetByNomisAddressIdOrNull(addressId, null)
          sendPhoneEvent("OFFENDER_ADDRESS_PHONE-DELETED")
            .also { waitForAnyProcessingToComplete("coreperson-phone-synchronisation-deleted-error", times = 2) }
        }

        @Test
        fun `will retry and send the event to the DLQ without deleting the contact or mapping`() {
          mappingApi.verify(2, getRequestedFor(urlPathEqualTo("/mapping/core-person/address/nomis-address-id/$addressId")))
          corePersonCprApiMockServer.verify(
            0,
            deleteRequestedFor(urlPathEqualTo("/syscon-sync/person/$prisonNumber/address/cpr-address-id/contact/$cprPhoneId")),
          )
          mappingApi.verify(0, deleteRequestedFor(urlPathEqualTo("/mapping/core-person/contact/nomis-contact-id/$phoneId/type/PHONE")))
          await untilAsserted {
            assertThat(corePersonOffenderEventsQueue.countAllMessagesOnDLQQueue()).isEqualTo(1)
          }
        }

        @Test
        fun `will track the missing address mapping error for each attempt`() {
          verifyAddressPhoneRetryTelemetry(
            "coreperson-phone-synchronisation-deleted-error",
            "Received OFFENDER_ADDRESS_PHONE-DELETED for address $addressId that has never been created",
          )
        }
      }
    }

    private fun phoneMapping(cprId: String = cprPhoneId) = CorePersonContactMappingDto(
      nomisContactType = PHONE,
      cprId = cprId,
      nomisId = phoneId,
      nomisPrisonNumber = prisonNumber,
      mappingType = CorePersonContactMappingDto.MappingType.NOMIS_CREATED,
    )

    private fun addressMapping() = CorePersonAddressMappingDto(
      cprId = "cpr-address-id",
      nomisId = addressId,
      nomisPrisonNumber = prisonNumber,
      mappingType = CorePersonAddressMappingDto.MappingType.NOMIS_CREATED,
    )

    private fun verifyAddressPhoneTelemetry(eventName: String, mappedPhoneId: String? = null) {
      verify(telemetryClient).trackEvent(
        eq(eventName),
        check {
          assertThat(it["prisonNumber"]).isEqualTo(prisonNumber)
          assertThat(it["nomisOffenderId"]).isEqualTo(offenderId.toString())
          assertThat(it["nomisPhoneId"]).isEqualTo(phoneId.toString())
          assertThat(it["nomisAddressId"]).isEqualTo(addressId.toString())
          mappedPhoneId?.let { cprId -> assertThat(it["cprPhoneId"]).isEqualTo(cprId) }
        },
        isNull(),
      )
    }

    private fun verifyAddressPhoneRetryTelemetry(eventName: String, error: String) {
      verify(telemetryClient, times(2)).trackEvent(
        eq(eventName),
        check {
          assertThat(it["prisonNumber"]).isEqualTo(prisonNumber)
          assertThat(it["nomisOffenderId"]).isEqualTo(offenderId.toString())
          assertThat(it["nomisPhoneId"]).isEqualTo(phoneId.toString())
          assertThat(it["nomisAddressId"]).isEqualTo(addressId.toString())
          assertThat(it["error"]).isEqualTo(error)
        },
        isNull(),
      )
    }

    private fun sendPhoneEvent(eventType: String, auditModuleName: String = "NOMIS") = awsSqsCorePersonOffenderEventsClient.sendMessage(
      corePersonQueueOffenderEventsUrl,
      offenderPhoneEvent(eventType, offenderId, phoneId, addressId, auditModuleName),
    )
  }

  @Nested
  @DisplayName("OFFENDER_ADDRESS_USAGE")
  inner class AddressesUsage {
    private val offenderId = 123456L
    private val addressId = 3456L
    private val usageCode = "CURFEW"
    private val prisonNumber = "A1234BC"
    private val cprAddressId = "cpr-address-id"
    private val cprAddressUsageId = "cpr-address-usage-id"
    private val createPath = "/syscon-sync/person/$prisonNumber/address/$cprAddressId/usage"
    private val usagePath = "/syscon-sync/person/$prisonNumber/address/$cprAddressId/usage/$cprAddressUsageId"
    private val usageMappingPath = "/mapping/core-person/address-usage/nomis-address-id/$addressId/usage-code/$usageCode"
    private val nomisUsagePath = "/core-person/$offenderId/address/$addressId/usage/$usageCode"

    @Nested
    @DisplayName("OFFENDER_ADDRESS_USAGES-INSERTED")
    inner class OffenderAddressUsageAdded {
      @Nested
      inner class WhenCreatedInDps {
        @BeforeEach
        fun setUp() {
          sendAddressUsageEvent("OFFENDER_ADDRESS_USAGES-INSERTED", auditModuleName = "DPS_SYNCHRONISATION_CORE_PERSON")
            .also { waitForAnyProcessingToComplete("coreperson-address-usage-synchronisation-created-skipped") }
        }

        @Test
        fun `will not create an address usage in CPR`() {
          corePersonCprApiMockServer.verify(0, postRequestedFor(urlPathEqualTo(createPath)))
        }

        @Test
        fun `will track telemetry`() {
          verifyAddressUsageTelemetry("coreperson-address-usage-synchronisation-created-skipped")
        }
      }

      @Nested
      inner class WhenCreatedInNomis {
        @BeforeEach
        fun setUp() {
          mappingApiMock.stubGetByNomisAddressUsageIdOrNull(addressId, usageCode, null)
          mappingApiMock.stubGetByNomisAddressIdOrNull(addressId, addressMapping())
          nomisApiMock.stubGetOffenderAddressUsage(offenderId, addressId, usageCode)
          corePersonCprApiMockServer.stubSyncCreateAddressUsage(prisonNumber, cprAddressId, response = addressUsageResponse())
          mappingApiMock.stubCreateAddressUsageMapping()
          sendAddressUsageEvent("OFFENDER_ADDRESS_USAGES-INSERTED")
            .also { waitForAnyProcessingToComplete("coreperson-address-usage-synchronisation-created-success") }
        }

        @Test
        fun `will check the usage and parent address mappings`() {
          mappingApi.verify(getRequestedFor(urlPathEqualTo(usageMappingPath)))
          mappingApi.verify(getRequestedFor(urlPathEqualTo("/mapping/core-person/address/nomis-address-id/$addressId")))
        }

        @Test
        fun `will retrieve the address usage from NOMIS`() {
          nomisApi.verify(getRequestedFor(urlPathEqualTo(nomisUsagePath)))
        }

        @Test
        fun `will create the address usage in CPR`() {
          val requestPattern = postRequestedFor(urlPathEqualTo(createPath))
          corePersonCprApiMockServer.verify(requestPattern)
          val request: SyncPrisonAddressUsage = getRequestBody(requestPattern)
          assertThat(request.nomisAddressUsageId).isEqualTo(addressId)
          assertThat(request.addressUsageCode).isEqualTo(SyncPrisonAddressUsage.AddressUsageCode.CURFEW)
          assertThat(request.isActive).isTrue()
        }

        @Test
        fun `will create the address usage mapping`() {
          mappingApi.verify(
            postRequestedFor(urlPathEqualTo("/mapping/core-person/address-usage"))
              .withRequestBodyJsonPath("mappingType", "NOMIS_CREATED")
              .withRequestBodyJsonPath("cprId", cprAddressUsageId)
              .withRequestBodyJsonPath("nomisId", "$addressId")
              .withRequestBodyJsonPath("addressUsageCode", usageCode)
              .withRequestBodyJsonPath("nomisPrisonNumber", prisonNumber),
          )
        }

        @Test
        fun `will track telemetry`() {
          verifyAddressUsageTelemetry("coreperson-address-usage-synchronisation-created-success", mapped = true)
        }
      }

      @Nested
      inner class WhenAlreadyCreated {
        @BeforeEach
        fun setUp() {
          mappingApiMock.stubGetByNomisAddressUsageIdOrNull(addressId, usageCode, addressUsageMapping())
          sendAddressUsageEvent("OFFENDER_ADDRESS_USAGES-INSERTED")
            .also { waitForAnyProcessingToComplete("coreperson-address-usage-synchronisation-created-ignored") }
        }

        @Test
        fun `will not create an address usage in CPR`() {
          corePersonCprApiMockServer.verify(0, postRequestedFor(urlPathEqualTo(createPath)))
        }

        @Test
        fun `will track telemetry`() {
          verify(telemetryClient).trackEvent(
            eq("coreperson-address-usage-synchronisation-created-ignored"),
            check {
              assertThat(it["nomisAddressId"]).isEqualTo(addressId.toString())
              assertThat(it["nomisAddressUsageCode"]).isEqualTo(usageCode)
              assertThat(it["cprAddressUsageId"]).isEqualTo(cprAddressUsageId)
            },
            isNull(),
          )
        }
      }

      @Nested
      inner class WhenDuplicateMapping {
        @BeforeEach
        fun setUp() {
          mappingApiMock.stubGetByNomisAddressUsageIdOrNull(addressId, usageCode, null)
          mappingApiMock.stubGetByNomisAddressIdOrNull(addressId, addressMapping())
          nomisApiMock.stubGetOffenderAddressUsage(offenderId, addressId, usageCode)
          corePersonCprApiMockServer.stubSyncCreateAddressUsage(prisonNumber, cprAddressId, response = addressUsageResponse())
          mappingApiMock.stubCreateAddressUsageMapping(
            error = DuplicateMappingErrorResponse(
              moreInfo = DuplicateErrorContentObject(
                duplicate = addressUsageMapping(),
                existing = addressUsageMapping(cprId = "existing-cpr-address-usage-id"),
              ),
              errorCode = 1409,
              status = DuplicateMappingErrorResponse.Status._409_CONFLICT,
              userMessage = "Duplicate mapping",
            ),
          )
          sendAddressUsageEvent("OFFENDER_ADDRESS_USAGES-INSERTED")
            .also { waitForAnyProcessingToComplete("coreperson-address-usage-mapping-synchronisation-duplicate") }
        }

        @Test
        fun `will create the address usage in CPR once`() {
          corePersonCprApiMockServer.verify(1, postRequestedFor(urlPathEqualTo(createPath)))
        }

        @Test
        fun `will attempt to create the mapping once`() {
          mappingApi.verify(1, postRequestedFor(urlPathEqualTo("/mapping/core-person/address-usage")))
        }

        @Test
        fun `will track telemetry for both overall success and duplicate mapping`() {
          verifyAddressUsageTelemetry("coreperson-address-usage-synchronisation-created-success", mapped = true)
          verify(telemetryClient).trackEvent(
            eq("coreperson-address-usage-mapping-synchronisation-duplicate"),
            check {
              assertThat(it["nomisPrisonNumber"]).isEqualTo(prisonNumber)
              assertThat(it["existingNomisAddressId"]).isEqualTo(addressId.toString())
              assertThat(it["existingNomisAddressUsageCode"]).isEqualTo(usageCode)
              assertThat(it["existingCprAddressUsageId"]).isEqualTo("existing-cpr-address-usage-id")
              assertThat(it["duplicateNomisAddressId"]).isEqualTo(addressId.toString())
              assertThat(it["duplicateNomisAddressUsageCode"]).isEqualTo(usageCode)
              assertThat(it["duplicateCprAddressUsageId"]).isEqualTo(cprAddressUsageId)
              assertThat(it["type"]).isEqualTo("ADDRESS_USAGE")
            },
            isNull(),
          )
        }
      }

      @Nested
      inner class MappingCreateFails {
        @BeforeEach
        fun setUp() {
          mappingApiMock.stubGetByNomisAddressUsageIdOrNull(addressId, usageCode, null)
          mappingApiMock.stubGetByNomisAddressIdOrNull(addressId, addressMapping())
          nomisApiMock.stubGetOffenderAddressUsage(offenderId, addressId, usageCode)
          corePersonCprApiMockServer.stubSyncCreateAddressUsage(prisonNumber, cprAddressId, response = addressUsageResponse())
          mappingApiMock.stubCreateAddressUsageMappingFollowedBySuccess()
          sendAddressUsageEvent("OFFENDER_ADDRESS_USAGES-INSERTED")
            .also { waitForAnyProcessingToComplete("coreperson-address-usage-mapping-synchronisation-created") }
        }

        @Test
        fun `will create the address usage in CPR once`() {
          corePersonCprApiMockServer.verify(1, postRequestedFor(urlPathEqualTo(createPath)))
        }

        @Test
        fun `will create the mapping between the CPR and NOMIS records twice`() {
          mappingApi.verify(
            2,
            postRequestedFor(urlPathEqualTo("/mapping/core-person/address-usage"))
              .withRequestBodyJsonPath("cprId", cprAddressUsageId)
              .withRequestBodyJsonPath("nomisId", "$addressId")
              .withRequestBodyJsonPath("addressUsageCode", usageCode),
          )
        }

        @Test
        fun `will track telemetry`() {
          verifyAddressUsageTelemetry("coreperson-address-usage-mapping-synchronisation-created", mapped = true)
        }
      }

      @Nested
      inner class WhenAddressMappingDoesNotExist {
        @BeforeEach
        fun setUp() {
          mappingApiMock.stubGetByNomisAddressUsageIdOrNull(addressId, usageCode, null)
          mappingApiMock.stubGetByNomisAddressIdOrNull(addressId, null)
          sendAddressUsageEvent("OFFENDER_ADDRESS_USAGES-INSERTED")
            .also { waitForAnyProcessingToComplete("coreperson-address-usage-synchronisation-created-error", times = 2) }
        }

        @Test
        fun `will retry and send the event to the DLQ without creating an address usage`() {
          mappingApi.verify(2, getRequestedFor(urlPathEqualTo("/mapping/core-person/address/nomis-address-id/$addressId")))
          nomisApi.verify(0, getRequestedFor(urlPathEqualTo(nomisUsagePath)))
          corePersonCprApiMockServer.verify(0, postRequestedFor(urlPathEqualTo(createPath)))
          await untilAsserted {
            assertThat(corePersonOffenderEventsQueue.countAllMessagesOnDLQQueue()).isEqualTo(1)
          }
        }

        @Test
        fun `will track the missing address mapping error for each attempt`() {
          verifyAddressUsageRetryTelemetry(
            "coreperson-address-usage-synchronisation-created-error",
            "Received OFFENDER_ADDRESS_USAGES-INSERTED for address $addressId that has never been created",
          )
        }
      }
    }

    @Nested
    @DisplayName("OFFENDER_ADDRESS_USAGES-UPDATED")
    inner class OffenderAddressUsageUpdated {
      @Nested
      inner class WhenUpdatedInDps {
        @BeforeEach
        fun setUp() {
          sendAddressUsageEvent("OFFENDER_ADDRESS_USAGES-UPDATED", auditModuleName = "DPS_SYNCHRONISATION_CORE_PERSON")
            .also { waitForAnyProcessingToComplete("coreperson-address-usage-synchronisation-updated-skipped") }
        }

        @Test
        fun `will not update the address usage in CPR`() {
          corePersonCprApiMockServer.verify(0, putRequestedFor(urlPathEqualTo(usagePath)))
        }

        @Test
        fun `will track telemetry`() {
          verifyAddressUsageTelemetry("coreperson-address-usage-synchronisation-updated-skipped")
        }
      }

      @Nested
      inner class WhenUpdatedInNomis {
        @BeforeEach
        fun setUp() {
          mappingApiMock.stubGetByNomisAddressUsageIdOrNull(addressId, usageCode, addressUsageMapping())
          mappingApiMock.stubGetByNomisAddressIdOrNull(addressId, addressMapping())
          nomisApiMock.stubGetOffenderAddressUsage(
            offenderId,
            addressId,
            usageCode,
            addressUsage = offenderAddressUsage(addressId, usageCode).copy(
              active = false,
              lastUpdatedByUsername = "T.SMITH",
              lastUpdatedDateTime = LocalDateTime.parse("2024-10-01T13:31"),
            ),
          )
          corePersonCprApiMockServer.stubSyncUpdateAddressUsage(prisonNumber, cprAddressId, cprAddressUsageId)
          sendAddressUsageEvent("OFFENDER_ADDRESS_USAGES-UPDATED")
            .also { waitForAnyProcessingToComplete("coreperson-address-usage-synchronisation-updated-success") }
        }

        @Test
        fun `will retrieve the address usage from NOMIS and update CPR`() {
          nomisApi.verify(getRequestedFor(urlPathEqualTo(nomisUsagePath)))
          val requestPattern = putRequestedFor(urlPathEqualTo(usagePath))
          corePersonCprApiMockServer.verify(requestPattern)
          val request: SyncPrisonAddressUsage = getRequestBody(requestPattern)
          assertThat(request.nomisAddressUsageId).isEqualTo(addressId)
          assertThat(request.addressUsageCode).isEqualTo(SyncPrisonAddressUsage.AddressUsageCode.CURFEW)
          assertThat(request.isActive).isFalse()
          assertThat(request.modifyUserId).isEqualTo("T.SMITH")
          assertThat(request.modifyDateTime).isEqualTo(LocalDateTime.parse("2024-10-01T13:31"))
        }

        @Test
        fun `will track telemetry`() {
          verifyAddressUsageTelemetry("coreperson-address-usage-synchronisation-updated-success", mapped = true)
        }
      }

      @Nested
      inner class WhenAddressMappingDoesNotExist {
        @BeforeEach
        fun setUp() {
          mappingApiMock.stubGetByNomisAddressUsageIdOrNull(addressId, usageCode, addressUsageMapping())
          mappingApiMock.stubGetByNomisAddressIdOrNull(addressId, null)
          sendAddressUsageEvent("OFFENDER_ADDRESS_USAGES-UPDATED")
            .also { waitForAnyProcessingToComplete("coreperson-address-usage-synchronisation-updated-error", times = 2) }
        }

        @Test
        fun `will retry and send the event to the DLQ without updating the address usage`() {
          mappingApi.verify(2, getRequestedFor(urlPathEqualTo("/mapping/core-person/address/nomis-address-id/$addressId")))
          nomisApi.verify(0, getRequestedFor(urlPathEqualTo(nomisUsagePath)))
          corePersonCprApiMockServer.verify(0, putRequestedFor(urlPathEqualTo(usagePath)))
          await untilAsserted {
            assertThat(corePersonOffenderEventsQueue.countAllMessagesOnDLQQueue()).isEqualTo(1)
          }
        }

        @Test
        fun `will track the missing address mapping error for each attempt`() {
          verifyAddressUsageRetryTelemetry(
            "coreperson-address-usage-synchronisation-updated-error",
            "Received OFFENDER_ADDRESS_USAGES-UPDATED for address $addressId that has never been created",
          )
        }
      }
    }

    @Nested
    @DisplayName("OFFENDER_ADDRESS_USAGES-DELETED")
    inner class OffenderAddressUsageDeleted {
      @Nested
      inner class WhenDeletedInDps {
        @BeforeEach
        fun setUp() {
          sendAddressUsageEvent("OFFENDER_ADDRESS_USAGES-DELETED", auditModuleName = "DPS_SYNCHRONISATION_CORE_PERSON")
            .also { waitForAnyProcessingToComplete("coreperson-address-usage-synchronisation-deleted-skipped") }
        }

        @Test
        fun `will not delete the address usage in CPR`() {
          corePersonCprApiMockServer.verify(0, deleteRequestedFor(urlPathEqualTo(usagePath)))
        }

        @Test
        fun `will not delete the address usage mapping`() {
          mappingApi.verify(0, deleteRequestedFor(urlPathEqualTo(usageMappingPath)))
        }

        @Test
        fun `will track telemetry`() {
          verifyAddressUsageTelemetry("coreperson-address-usage-synchronisation-deleted-skipped")
        }
      }

      @Nested
      inner class WhenMappingExists {
        @BeforeEach
        fun setUp() {
          mappingApiMock.stubGetByNomisAddressUsageIdOrNull(addressId, usageCode, addressUsageMapping())
          mappingApiMock.stubGetByNomisAddressIdOrNull(addressId, addressMapping())
          corePersonCprApiMockServer.stubSyncDeleteAddressUsage(prisonNumber, cprAddressId, cprAddressUsageId)
          mappingApiMock.stubDeleteByNomisAddressUsageId(addressId, usageCode)
          sendAddressUsageEvent("OFFENDER_ADDRESS_USAGES-DELETED")
            .also { waitForAnyProcessingToComplete("coreperson-address-usage-synchronisation-deleted-success") }
        }

        @Test
        fun `will delete the address usage in CPR`() {
          corePersonCprApiMockServer.verify(deleteRequestedFor(urlPathEqualTo(usagePath)))
        }

        @Test
        fun `will delete the address usage mapping`() {
          mappingApi.verify(deleteRequestedFor(urlPathEqualTo(usageMappingPath)))
        }

        @Test
        fun `will track telemetry`() {
          verifyAddressUsageTelemetry("coreperson-address-usage-synchronisation-deleted-success", mapped = true)
        }
      }

      @Nested
      inner class WhenMappingDoesNotExist {
        @BeforeEach
        fun setUp() {
          mappingApiMock.stubGetByNomisAddressUsageIdOrNull(addressId, usageCode, null)
          sendAddressUsageEvent("OFFENDER_ADDRESS_USAGES-DELETED")
            .also { waitForAnyProcessingToComplete("coreperson-address-usage-synchronisation-deleted-ignored") }
        }

        @Test
        fun `will not delete the address usage in CPR`() {
          corePersonCprApiMockServer.verify(0, deleteRequestedFor(urlPathEqualTo(usagePath)))
        }

        @Test
        fun `will track telemetry`() {
          verifyAddressUsageTelemetry("coreperson-address-usage-synchronisation-deleted-ignored")
        }
      }

      @Nested
      inner class WhenAddressMappingDoesNotExist {
        @BeforeEach
        fun setUp() {
          mappingApiMock.stubGetByNomisAddressUsageIdOrNull(addressId, usageCode, addressUsageMapping())
          mappingApiMock.stubGetByNomisAddressIdOrNull(addressId, null)
          sendAddressUsageEvent("OFFENDER_ADDRESS_USAGES-DELETED")
            .also { waitForAnyProcessingToComplete("coreperson-address-usage-synchronisation-deleted-error", times = 2) }
        }

        @Test
        fun `will retry and send the event to the DLQ without deleting the address usage or mapping`() {
          mappingApi.verify(2, getRequestedFor(urlPathEqualTo("/mapping/core-person/address/nomis-address-id/$addressId")))
          corePersonCprApiMockServer.verify(0, deleteRequestedFor(urlPathEqualTo(usagePath)))
          mappingApi.verify(0, deleteRequestedFor(urlPathEqualTo(usageMappingPath)))
          await untilAsserted {
            assertThat(corePersonOffenderEventsQueue.countAllMessagesOnDLQQueue()).isEqualTo(1)
          }
        }

        @Test
        fun `will track the missing address mapping error for each attempt`() {
          verifyAddressUsageRetryTelemetry(
            "coreperson-address-usage-synchronisation-deleted-error",
            "Received OFFENDER_ADDRESS_USAGES-DELETED for address $addressId that has never been created",
          )
        }
      }
    }

    private fun addressMapping() = CorePersonAddressMappingDto(
      cprId = cprAddressId,
      nomisId = addressId,
      nomisPrisonNumber = prisonNumber,
      mappingType = CorePersonAddressMappingDto.MappingType.NOMIS_CREATED,
    )

    private fun addressUsageMapping(cprId: String = cprAddressUsageId) = CorePersonAddressUsageMappingDto(
      cprId = cprId,
      nomisId = addressId,
      addressUsageCode = usageCode,
      nomisPrisonNumber = prisonNumber,
      mappingType = CorePersonAddressUsageMappingDto.MappingType.NOMIS_CREATED,
    )

    private fun addressUsageResponse() = syncCorePersonAddressUsageResponse(
      nomisAddressId = addressId,
      addressUsageCode = SysconAddressUsageMapping.NomisAddressUsageCode.CURFEW,
      cprAddressUsageId = cprAddressUsageId,
    )

    private fun verifyAddressUsageTelemetry(eventName: String, mapped: Boolean = false) {
      verify(telemetryClient).trackEvent(
        eq(eventName),
        check {
          assertThat(it["prisonNumber"]).isEqualTo(prisonNumber)
          assertThat(it["nomisOffenderId"]).isEqualTo(offenderId.toString())
          assertThat(it["nomisAddressId"]).isEqualTo(addressId.toString())
          assertThat(it["nomisAddressUsageCode"]).isEqualTo(usageCode)
          if (mapped) {
            assertThat(it["cprAddressId"]).isEqualTo(cprAddressId)
            assertThat(it["cprAddressUsageId"]).isEqualTo(cprAddressUsageId)
          }
        },
        isNull(),
      )
    }

    private fun verifyAddressUsageRetryTelemetry(eventName: String, error: String) {
      verify(telemetryClient, times(2)).trackEvent(
        eq(eventName),
        check {
          assertThat(it["prisonNumber"]).isEqualTo(prisonNumber)
          assertThat(it["nomisAddressId"]).isEqualTo(addressId.toString())
          assertThat(it["nomisAddressUsageCode"]).isEqualTo(usageCode)
          assertThat(it["error"]).isEqualTo(error)
        },
        isNull(),
      )
    }

    private fun sendAddressUsageEvent(eventType: String, auditModuleName: String = "NOMIS") = awsSqsCorePersonOffenderEventsClient.sendMessage(
      corePersonQueueOffenderEventsUrl,
      offenderAddressUsageEvent(eventType, offenderId, addressId, usageCode, auditModuleName),
    )
  }

  private fun sendAddressEvent(
    eventType: String,
    offenderId: Long = 1234L,
    addressId: Long = 3456L,
    auditModuleName: String = "NOMIS",
  ) = awsSqsCorePersonOffenderEventsClient.sendMessage(
    corePersonQueueOffenderEventsUrl,
    offenderAddressEvent(eventType, "A1234BC", offenderId, addressId, auditModuleName),
  )
}

private fun offenderEmailEvent(
  eventType: String,
  offenderId: Long,
  internetAddressId: Long,
  auditModuleName: String,
) = """
  {
    "MessageId": "ae06c49e-1f41-4b9f-b2f2-dcca610d02cd",
    "Type": "Notification",
    "Message": "{\"eventType\":\"$eventType\",\"offenderIdDisplay\":\"A1234BC\",\"offenderId\":$offenderId,\"internetAddressId\":$internetAddressId,\"auditModuleName\":\"$auditModuleName\"}",
    "MessageAttributes": {
      "eventType": {"Type": "String", "Value": "$eventType"}
    }
  }
""".trimIndent()

private fun offenderPhoneEvent(
  eventType: String,
  offenderId: Long,
  phoneId: Long,
  addressId: Long?,
  auditModuleName: String,
) = """
  {
    "MessageId": "ae06c49e-1f41-4b9f-b2f2-dcca610d02cd",
    "Type": "Notification",
    "Message": "{\"eventType\":\"$eventType\",\"offenderIdDisplay\":\"A1234BC\",\"offenderId\":$offenderId,\"phoneId\":$phoneId,\"addressId\":${addressId ?: "null"},\"auditModuleName\":\"$auditModuleName\"}",
    "MessageAttributes": {
      "eventType": {"Type": "String", "Value": "$eventType"}
    }
  }
""".trimIndent()

private fun offenderAddressUsageEvent(
  eventType: String,
  rootOffenderId: Long,
  addressId: Long,
  addressUsage: String,
  auditModuleName: String,
) = """
  {
    "MessageId": "ae06c49e-1f41-4b9f-b2f2-dcca610d02cd",
    "Type": "Notification",
    "Message": "{\"eventType\":\"$eventType\",\"offenderIdDisplay\":\"A1234BC\",\"rootOffenderId\":$rootOffenderId,\"addressId\":$addressId,\"addressUsage\":\"$addressUsage\",\"auditModuleName\":\"$auditModuleName\"}",
    "MessageAttributes": {
      "eventType": {"Type": "String", "Value": "$eventType"}
    }
  }
""".trimIndent()

private fun offenderAddressEvent(
  eventType: String,
  offenderIdDisplay: String,
  offenderId: Long,
  addressId: Long,
  auditModuleName: String,
) = """
  {
    "MessageId": "ae06c49e-1f41-4b9f-b2f2-dcca610d02cd",
    "Type": "Notification",
    "Message": "{\"eventType\":\"$eventType\",\"offenderIdDisplay\":\"$offenderIdDisplay\",\"offenderId\":$offenderId,\"addressId\":$addressId,\"auditModuleName\":\"$auditModuleName\"}",
    "MessageAttributes": {
      "eventType": {"Type": "String", "Value": "$eventType"}
    }
  }
""".trimIndent()

private fun nomisAddress(addressId: Long) = OffenderAddress(
  addressId = addressId,
  primaryAddress = true,
  mailAddress = true,
  createdDateTime = LocalDateTime.parse("2001-03-03T00:00:00"),
  createdByUsername = "SYSTEM",
  lastUpdatedDateTime = null,
  lastUpdatedByUsername = null,
)
