package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.locations

import com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.anyUrl
import com.github.tomakehurst.wiremock.client.WireMock.deleteRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.equalTo
import com.github.tomakehurst.wiremock.client.WireMock.exactly
import com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath
import com.github.tomakehurst.wiremock.client.WireMock.moreThan
import com.github.tomakehurst.wiremock.client.WireMock.moreThanOrExactly
import com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo
import com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo
import org.assertj.core.api.Assertions.assertThat
import org.awaitility.kotlin.await
import org.awaitility.kotlin.matches
import org.awaitility.kotlin.untilCallTo
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.Mockito.eq
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.atLeast
import org.mockito.kotlin.check
import org.mockito.kotlin.isNull
import org.mockito.kotlin.reset
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import software.amazon.awssdk.services.sqs.SqsAsyncClient
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.integration.sendMessage
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.locations.model.ErrorResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.wiremock.LocationsApiExtension
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.wiremock.LocationsApiExtension.Companion.locationsApi
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.wiremock.MappingApiExtension
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.wiremock.MappingApiExtension.Companion.LOCATIONS_CREATE_MAPPING_URL
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.wiremock.MappingApiExtension.Companion.LOCATIONS_GET_MAPPING_URL
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.wiremock.MappingApiExtension.Companion.mappingApi
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.wiremock.NomisApiExtension
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.wiremock.NomisApiExtension.Companion.nomisApi
import uk.gov.justice.hmpps.sqs.countAllMessagesOnQueue
import java.util.AbstractMap.SimpleEntry

private const val DPS_LOCATION_ID = "abcdef12-1234-1234-1234-1234567890ab"
private const val NOMIS_LOCATION_ID = 12345L
private const val NOMIS_API_URL = "/locations/$NOMIS_LOCATION_ID"
private const val NOMIS_MAPPING_API_URL = "$LOCATIONS_GET_MAPPING_URL/$NOMIS_LOCATION_ID"
private const val DPS_PARENT_LOCATION_ID = "fedcba98-1234-1234-1234-1234567890ab"
private const val NOMIS_PARENT_LOCATION_ID = 45678L

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class LocationsSynchronisationIntTest : LocationsIntegrationTestBase() {

  override fun resetTelemetryClient() {}

  private fun setUpTestClass() {
    NomisApiExtension.resetAndDisableResetBeforeEach()
    MappingApiExtension.resetAndDisableResetBeforeEach()
    LocationsApiExtension.resetAndDisableResetBeforeEach()

    reset(telemetryClient)
  }

  @Nested
  @TestInstance(TestInstance.Lifecycle.PER_CLASS)
  inner class WhenCreateByDPS {

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    inner class WhenNotAVsipRoom {
      @BeforeAll
      fun setUp() {
        setUpTestClass()

        awsSqsLocationsOffenderEventsClient.sendMessage(
          locationsQueueOffenderEventsUrl,
          locationEvent(auditModuleName = "DPS_SYNCHRONISATION"),
        ).also {
          waitForAnyProcessingToComplete("locations-synchronisation-skipped")
        }
      }

      @Test
      fun `the event is ignored`() {
        verify(telemetryClient).trackEvent(
          eq("locations-synchronisation-skipped"),
          check {
            assertThat(it["nomisLocationId"]).isEqualTo("$NOMIS_LOCATION_ID")
            assertThat(it["dpsLocationId"]).isNull()
          },
          isNull(),
        )
      }

      @Test
      fun `will not call any apis`() {
        nomisApi.verify(exactly(0), getRequestedFor(anyUrl()))
        mappingApi.verify(exactly(0), getRequestedFor(anyUrl()))
        locationsApi.verify(exactly(0), anyRequestedFor(anyUrl()))
      }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    inner class WhenCreationOfAVsipRoom {
      @BeforeAll
      fun setUp() {
        setUpTestClass()

        nomisApi.stubGetLocation(NOMIS_LOCATION_ID, NOMIS_PARENT_LOCATION_ID)
        mappingApi.stubGetLocation(DPS_PARENT_LOCATION_ID, NOMIS_PARENT_LOCATION_ID)
        locationsApi.stubUpsertLocationForSynchronisation(DPS_LOCATION_ID)
        mappingApi.stubMappingCreate(LOCATIONS_CREATE_MAPPING_URL)

        awsSqsLocationsOffenderEventsClient.sendMessage(
          locationsQueueOffenderEventsUrl,
          locationEvent(auditModuleName = "DPS_SYNCHRONISATION", description = "BLI-VISIT-VSIP_SOC"),
        ).also {
          waitForAnyProcessingToComplete("locations-created-synchronisation-success")
        }
      }

      @Test
      fun `the event is processed`() {
        verify(telemetryClient).trackEvent(
          eq("locations-created-synchronisation-success"),
          check {
            assertThat(it["nomisLocationId"]).isEqualTo("$NOMIS_LOCATION_ID")
            assertThat(it["dpsLocationId"]).isEqualTo(DPS_LOCATION_ID)
          },
          isNull(),
        )
      }

      @Test
      fun `will retrieve details about the location from NOMIS`() {
        nomisApi.verify(getRequestedFor(urlEqualTo(NOMIS_API_URL)))
      }

      @Test
      fun `will retrieve mapping to check if this is a new location`() {
        mappingApi.verify(getRequestedFor(urlPathEqualTo(NOMIS_MAPPING_API_URL)))
      }

      @Test
      fun `will create the location in the locations service`() {
        locationsApi.verify(postRequestedFor(urlPathEqualTo("/sync/upsert")))
      }
    }
  }

  @Nested
  @TestInstance(TestInstance.Lifecycle.PER_CLASS)
  @DisplayName("AGENCY_INTERNAL_LOCATIONS-UPDATED")
  inner class LocationDetailUpserted {

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("When there is a new Location")
    inner class WhenNewLocation {

      @Nested
      @TestInstance(TestInstance.Lifecycle.PER_CLASS)
      inner class WhenCreateByNomisSuccess {
        @BeforeAll
        fun setUp() {
          setUpTestClass()

          nomisApi.stubGetLocation(NOMIS_LOCATION_ID, NOMIS_PARENT_LOCATION_ID)
          mappingApi.stubGetAnyLocationNotFound()
          mappingApi.stubGetLocation(DPS_PARENT_LOCATION_ID, NOMIS_PARENT_LOCATION_ID)
          locationsApi.stubUpsertLocationForSynchronisation(DPS_LOCATION_ID)
          mappingApi.stubMappingCreate(LOCATIONS_CREATE_MAPPING_URL)

          awsSqsLocationsOffenderEventsClient.sendMessage(
            locationsQueueOffenderEventsUrl,
            locationEvent(),
          ).also {
            waitForAnyProcessingToComplete("locations-created-synchronisation-success")
          }
        }

        @Test
        fun `will retrieve details about the location from NOMIS`() {
          nomisApi.verify(getRequestedFor(urlEqualTo(NOMIS_API_URL)))
        }

        @Test
        fun `will retrieve mapping to check if this is a new location`() {
          mappingApi.verify(getRequestedFor(urlPathEqualTo(NOMIS_MAPPING_API_URL)))
        }

        @Test
        fun `will create the location in the locations service`() {
          locationsApi.verify(
            postRequestedFor(urlPathEqualTo("/sync/upsert"))
              .withRequestBody(matchingJsonPath("code", equalTo("001")))
              .withRequestBody(matchingJsonPath("locationType", equalTo("CELL")))
              .withRequestBody(matchingJsonPath("certifiedCell", equalTo("true")))
              .withRequestBody(matchingJsonPath("capacity.maxCapacity", equalTo("1")))
              .withRequestBody(matchingJsonPath("capacity.workingCapacity", equalTo("1")))
              .withRequestBody(matchingJsonPath("capacity.certifiedNormalAccommodation", equalTo("1")))
              .withRequestBody(matchingJsonPath("internalMovementAllowed", equalTo("true"))),
          )
        }

        @Test
        fun `will create a mapping between the two records`() {
          mappingApi.verify(
            postRequestedFor(urlPathEqualTo("/mapping/locations"))
              .withRequestBody(matchingJsonPath("dpsLocationId", equalTo(DPS_LOCATION_ID)))
              .withRequestBody(matchingJsonPath("nomisLocationId", equalTo(NOMIS_LOCATION_ID.toString()))),
          )
        }

        @Test
        fun `will create telemetry tracking the create`() {
          verify(telemetryClient).trackEvent(
            eq("locations-created-synchronisation-success"),
            check {
              assertThat(it["dpsLocationId"]).isEqualTo(DPS_LOCATION_ID)
              assertThat(it["nomisLocationId"]).isEqualTo(NOMIS_LOCATION_ID.toString())
              assertThat(it["key"]).isEqualTo("HMI-D-1-007")
              assertThat(it).doesNotContain(SimpleEntry("mapping", "initial-failure"))
            },
            isNull(),
          )
        }
      }

      @Nested
      @TestInstance(TestInstance.Lifecycle.PER_CLASS)
      inner class WhenCreateByNomisWithMinimalDataSuccess {
        @BeforeAll
        fun setUp() {
          setUpTestClass()

          nomisApi.stubGetLocationWithMinimalData(NOMIS_LOCATION_ID)
          mappingApi.stubGetAnyLocationNotFound()
          locationsApi.stubUpsertLocationForSynchronisation(locationId = DPS_LOCATION_ID)
          mappingApi.stubMappingCreate(LOCATIONS_CREATE_MAPPING_URL)

          awsSqsLocationsOffenderEventsClient.sendMessage(
            locationsQueueOffenderEventsUrl,
            locationEvent(),
          ).also {
            waitForAnyProcessingToComplete("locations-created-synchronisation-success")
          }
        }

        @Test
        fun `will retrieve details about the location from NOMIS`() {
          nomisApi.verify(getRequestedFor(urlEqualTo(NOMIS_API_URL)))
        }

        @Test
        fun `will retrieve mapping to check if this is a new location`() {
          mappingApi.verify(getRequestedFor(urlPathEqualTo(NOMIS_MAPPING_API_URL)))
        }

        @Test
        fun `will create the location in the locations service`() {
          locationsApi.verify(postRequestedFor(urlPathEqualTo("/sync/upsert")))
        }

        @Test
        fun `will create a mapping between the two records`() {
          mappingApi.verify(
            postRequestedFor(urlPathEqualTo("/mapping/locations"))
              .withRequestBody(matchingJsonPath("dpsLocationId", equalTo(DPS_LOCATION_ID)))
              .withRequestBody(matchingJsonPath("nomisLocationId", equalTo(NOMIS_LOCATION_ID.toString()))),
          )
        }

        @Test
        fun `will create telemetry tracking the create`() {
          verify(telemetryClient).trackEvent(
            eq("locations-created-synchronisation-success"),
            check {
              assertThat(it["dpsLocationId"]).isEqualTo(DPS_LOCATION_ID)
              assertThat(it["nomisLocationId"]).isEqualTo(NOMIS_LOCATION_ID.toString())
            },
            isNull(),
          )
        }
      }

      @Nested
      @TestInstance(TestInstance.Lifecycle.PER_CLASS)
      inner class WhenNomisHasNoLocation {
        @BeforeAll
        fun setUp() {
          setUpTestClass()

          nomisApi.stubGetLocationNotFound(NOMIS_LOCATION_ID)

          awsSqsLocationsOffenderEventsClient.sendMessage(
            locationsQueueOffenderEventsUrl,
            locationEvent(),
          )
          awsSqsLocationsOffenderEventDlqClient.waitForMessageCountOnQueue(locationsQueueOffenderEventsDlqUrl, 1)
        }

        @Test
        fun `will not create the location in the locations service`() {
          locationsApi.verify(exactly(0), anyRequestedFor(anyUrl()))
        }

        @Test
        fun `will attempt to get mapping data`() {
          mappingApi.verify(moreThan(0), getRequestedFor(anyUrl()))
        }

        @Test
        fun `will create failure telemetry tracking`() {
          verify(telemetryClient, atLeast(1)).trackEvent(
            eq("locations-created-synchronisation-failed"),
            check {
              assertThat(it["nomisLocationId"]).isEqualTo("$NOMIS_LOCATION_ID")
              assertThat(it["exception"]).isEqualTo("404 Not Found from GET http://localhost:8081/locations/$NOMIS_LOCATION_ID")
            },
            isNull(),
          )
        }
      }

      @Nested
      @TestInstance(TestInstance.Lifecycle.PER_CLASS)
      inner class WhenCreateByProfileFails {
        @BeforeAll
        fun setUp() {
          setUpTestClass()

          nomisApi.stubGetLocationWithMinimalData(NOMIS_LOCATION_ID)
          mappingApi.stubGetAnyLocationNotFound()

          awsSqsLocationsOffenderEventsClient.sendMessage(
            locationsQueueOffenderEventsUrl,
            locationEvent(eventType = "AGY_INT_LOC_PROFILES-UPDATED"),
          )
          awsSqsLocationsOffenderEventDlqClient.waitForMessageCountOnQueue(locationsQueueOffenderEventsDlqUrl, 1)
        }

        @Test
        fun `will repeatedly fail to retrieve mapping`() {
          mappingApi.verify(
            moreThanOrExactly(2),
            getRequestedFor(urlPathEqualTo(NOMIS_MAPPING_API_URL)),
          )
        }

        @Test
        fun `will not retrieve details about the location from NOMIS`() {
          nomisApi.verify(exactly(0), getRequestedFor(urlEqualTo(NOMIS_API_URL)))
        }

        @Test
        fun `will not create the location in the locations service`() {
          locationsApi.verify(exactly(0), postRequestedFor(urlPathEqualTo("/sync/upsert")))
        }

        @Test
        fun `will not create a mapping between the two records`() {
          mappingApi.verify(exactly(0), postRequestedFor(urlPathEqualTo("/mapping/locations")))
        }
      }

      @Nested
      @TestInstance(TestInstance.Lifecycle.PER_CLASS)
      inner class WhenCreateByUsageFails {
        @BeforeAll
        fun setUp() {
          setUpTestClass()

          nomisApi.stubGetLocationWithMinimalData(NOMIS_LOCATION_ID)
          mappingApi.stubGetAnyLocationNotFound()

          awsSqsLocationsOffenderEventsClient.sendMessage(
            locationsQueueOffenderEventsUrl,
            locationEvent(eventType = "INT_LOC_USAGE_LOCATIONS-UPDATED"),
          ).also {
            waitForAnyProcessingToComplete("locations-synchronisation-skipped-usage")
          }
        }

        @Test
        fun `will give up if it fails to retrieve mapping`() {
          verify(telemetryClient).trackEvent(
            eq("locations-synchronisation-skipped-usage"),
            check {
              assertThat(it["nomisLocationId"]).isEqualTo("$NOMIS_LOCATION_ID")
            },
            isNull(),
          )
        }

        @Test
        fun `will check the mapping but not call any other apis`() {
          mappingApi.verify(
            exactly(1),
            getRequestedFor(urlPathEqualTo(NOMIS_MAPPING_API_URL)),
          )
          nomisApi.verify(exactly(0), getRequestedFor(urlEqualTo(NOMIS_API_URL)))
          locationsApi.verify(exactly(0), postRequestedFor(urlPathEqualTo("/sync/upsert")))
          mappingApi.verify(exactly(0), postRequestedFor(urlPathEqualTo("/mapping/locations")))
        }
      }

      @Nested
      @TestInstance(TestInstance.Lifecycle.PER_CLASS)
      @DisplayName("When mapping create returns 409 (duplicate location written to Location API)")
      inner class WhenDuplicateMapping {

        private val duplicationLocationId = "12345678-1234-1234-1234-1234567890ab"

        @BeforeAll
        fun setUp() {
          setUpTestClass()

          nomisApi.stubGetLocationWithMinimalData(NOMIS_LOCATION_ID)
          mappingApi.stubGetAnyLocationNotFound()
          locationsApi.stubUpsertLocationForSynchronisation(locationId = duplicationLocationId)
          mappingApi.stubLocationMappingCreateConflict(
            nomisLocationId = NOMIS_LOCATION_ID,
            existingLocationId = DPS_LOCATION_ID,
            duplicateLocationId = duplicationLocationId,
          )

          awsSqsLocationsOffenderEventsClient.sendMessage(
            locationsQueueOffenderEventsUrl,
            locationEvent(),
          ).also {
            waitForAnyProcessingToComplete("from-nomis-synch-location-duplicate", "locations-created-synchronisation-success")
          }
        }

        @Test
        fun `will create one location`() {
          assertThat(locationsApi.createLocationSynchronisationCount()).isEqualTo(1)
        }

        @Test
        fun `will not retry the mapping`() {
          mappingApi.verifyCreateMappingLocationIds(arrayOf(duplicationLocationId), times = 1)
        }

        @Test
        fun `will create telemetry tracking the duplicate`() {
          verify(telemetryClient).trackEvent(
            eq("from-nomis-synch-location-duplicate"),
            check {
              assertThat(it["duplicateDpsLocationId"]).isEqualTo(duplicationLocationId)
              assertThat(it["duplicateNomisLocationId"]).isEqualTo(NOMIS_LOCATION_ID.toString())
              assertThat(it["existingDpsLocationId"]).isEqualTo(DPS_LOCATION_ID)
              assertThat(it["existingNomisLocationId"]).isEqualTo(NOMIS_LOCATION_ID.toString())
              assertThat(it["migrationId"]).isNull()
            },
            isNull(),
          )
        }
      }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("When Location is updated in Nomis")
    inner class WhenUpdated {
      @Nested
      @TestInstance(TestInstance.Lifecycle.PER_CLASS)
      inner class WhenUpdateByNomisSuccess {
        @BeforeAll
        fun setUp() {
          setUpTestClass()

          nomisApi.stubGetLocation(NOMIS_LOCATION_ID, NOMIS_PARENT_LOCATION_ID)
          mappingApi.stubGetLocation(DPS_LOCATION_ID, NOMIS_LOCATION_ID)
          mappingApi.stubGetLocation(DPS_PARENT_LOCATION_ID, NOMIS_PARENT_LOCATION_ID)
          locationsApi.stubUpsertLocationForSynchronisation(DPS_LOCATION_ID)

          awsSqsLocationsOffenderEventsClient.sendMessage(
            locationsQueueOffenderEventsUrl,
            locationEvent(),
          ).also {
            waitForAnyProcessingToComplete("locations-updated-synchronisation-success")
          }
        }

        @Test
        fun `will retrieve details about the location from NOMIS`() {
          nomisApi.verify(getRequestedFor(urlEqualTo(NOMIS_API_URL)))
        }

        @Test
        fun `will retrieve mapping to check if this is a new location`() {
          mappingApi.verify(getRequestedFor(urlPathEqualTo(NOMIS_MAPPING_API_URL)))
        }

        @Test
        fun `will send the update to the location in the locations service`() {
          locationsApi.verify(postRequestedFor(urlPathEqualTo("/sync/upsert")))
        }

        @Test
        fun `will not add a new mapping between the two records`() {
          mappingApi.verify(exactly(0), postRequestedFor(anyUrl()))
        }

        @Test
        fun `will create telemetry tracking the update`() {
          verify(telemetryClient).trackEvent(
            eq("locations-updated-synchronisation-success"),
            check {
              assertThat(it["dpsLocationId"]).isEqualTo(DPS_LOCATION_ID)
              assertThat(it["nomisLocationId"]).isEqualTo(NOMIS_LOCATION_ID.toString())
            },
            isNull(),
          )
        }
      }

      @Nested
      @TestInstance(TestInstance.Lifecycle.PER_CLASS)
      inner class WhenUpdateByNomisLocationApiFailure {
        @BeforeAll
        fun setUp() {
          setUpTestClass()

          nomisApi.stubGetLocation(NOMIS_LOCATION_ID, NOMIS_PARENT_LOCATION_ID)
          mappingApi.stubGetLocation(DPS_LOCATION_ID, NOMIS_LOCATION_ID)
          mappingApi.stubGetLocation(DPS_PARENT_LOCATION_ID, NOMIS_PARENT_LOCATION_ID)
          locationsApi.stubUpsertLocationForSynchronisationWithError(
            ErrorResponse(
              status = 400,
              userMessage = "test error",
              developerMessage = "dev error",
            ),
          )

          awsSqsLocationsOffenderEventsClient.sendMessage(
            locationsQueueOffenderEventsUrl,
            locationEvent(),
          ).also {
            awsSqsLocationsOffenderEventDlqClient.waitForMessageCountOnQueue(locationsQueueOffenderEventsDlqUrl, 1)
          }
        }

        @Test
        fun `will send the update to the location in the locations service`() {
          locationsApi.verify(postRequestedFor(urlPathEqualTo("/sync/upsert")))
        }

        @Test
        fun `will create failure telemetry tracking the update`() {
          verify(telemetryClient, atLeast(1)).trackEvent(
            eq("locations-updated-synchronisation-failed"),
            check {
              assertThat(it["dpsLocationId"]).isEqualTo(DPS_LOCATION_ID)
              assertThat(it["nomisLocationId"]).isEqualTo(NOMIS_LOCATION_ID.toString())
              assertThat(it["exception"]).isEqualTo("400 Bad Request from POST http://localhost:8093/sync/upsert")
            },
            isNull(),
          )
        }
      }

      @Nested
      inner class WhenCellPermanentlyDeactivated {

        @ParameterizedTest
        @ValueSource(strings = ["107", "120"])
        internal fun `it will ignore the event after a locations api 409 occurs`(error: String) {
          setUpTestClass()

          mappingApi.stubGetLocation(DPS_LOCATION_ID, NOMIS_LOCATION_ID)
          nomisApi.stubGetLocationWithMinimalData(NOMIS_LOCATION_ID)
          locationsApi.stubUpsertLocationForSynchronisationWithError(
            ErrorResponse(
              409,
              "Deactivated Location Exception: xxx",
              "Location MDI-A-1-003 cannot be updated as permanently deactivated/has been converted to non-res cell)",
              error.toInt(),
            ),
          )

          awsSqsLocationsOffenderEventsClient.sendMessage(
            locationsQueueOffenderEventsUrl,
            locationEvent(),
          ).also {
            waitForAnyProcessingToComplete("locations-updated-synchronisation-skipped-deactivated")
          }

          assertThat(locationsApi.createLocationSynchronisationCount()).isEqualTo(1)

          verify(telemetryClient).trackEvent(
            eq("locations-updated-synchronisation-skipped-deactivated"),
            check {
              assertThat(it["dpsLocationId"]).isEqualTo(DPS_LOCATION_ID)
              assertThat(it["nomisLocationId"]).isEqualTo(NOMIS_LOCATION_ID.toString())
            },
            isNull(),
          )
        }
      }

      @Nested
      @TestInstance(TestInstance.Lifecycle.PER_CLASS)
      inner class WhenUpdateByNomisInIgnoredPrison {
        @BeforeAll
        fun setUp() {
          setUpTestClass()

          awsSqsLocationsOffenderEventsClient.sendMessage(
            locationsQueueOffenderEventsUrl,
            locationEvent(prison = "LT3"),
          ).also {
            waitForAnyProcessingToComplete("locations-synchronisation-skipped-ignored-prison")
          }
        }

        @Test
        fun `will create telemetry tracking the update but will be ignored`() {
          verify(telemetryClient).trackEvent(
            eq("locations-synchronisation-skipped-ignored-prison"),
            check {
              assertThat(it["nomisLocationId"]).isEqualTo(NOMIS_LOCATION_ID.toString())
            },
            isNull(),
          )
        }

        @Test
        fun `will not call nomis or locations apis`() {
          nomisApi.verify(exactly(0), anyRequestedFor(anyUrl()))
          locationsApi.verify(exactly(0), anyRequestedFor(anyUrl()))
        }
      }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("When Location is deleted in Nomis")
    inner class WhenDeleted {
      @Nested
      @TestInstance(TestInstance.Lifecycle.PER_CLASS)
      inner class WhenDeleteByNomisSuccess {
        @BeforeAll
        fun setUp() {
          setUpTestClass()

          mappingApi.stubGetLocation(DPS_LOCATION_ID, NOMIS_LOCATION_ID)
          locationsApi.stubDeleteLocation(DPS_LOCATION_ID)
          mappingApi.stubLocationsDeleteMapping(DPS_LOCATION_ID)

          awsSqsLocationsOffenderEventsClient.sendMessage(
            locationsQueueOffenderEventsUrl,
            locationEvent(recordDeleted = true),
          ).also {
            waitForAnyProcessingToComplete("locations-deleted-synchronisation-success", "locations-deleted-mapping-success")
          }
        }

        @Test
        fun `will retrieve mapping`() {
          mappingApi.verify(getRequestedFor(urlPathEqualTo(NOMIS_MAPPING_API_URL)))
        }

        @Test
        fun `will delete the location from the locations service`() {
          locationsApi.verify(deleteRequestedFor(urlPathEqualTo("/sync/delete/$DPS_LOCATION_ID")))
        }

        @Test
        fun `will delete the mapping`() {
          mappingApi.verify(
            deleteRequestedFor(urlPathEqualTo("/mapping/locations/dps/$DPS_LOCATION_ID")),
          )
        }

        @Test
        fun `will create telemetry tracking the deletion`() {
          verify(telemetryClient).trackEvent(
            eq("locations-deleted-synchronisation-success"),
            check {
              assertThat(it["dpsLocationId"]).isEqualTo(DPS_LOCATION_ID)
            },
            isNull(),
          )
          verify(telemetryClient).trackEvent(
            eq("locations-deleted-mapping-success"),
            check {
              assertThat(it["dpsLocationId"]).isEqualTo(DPS_LOCATION_ID)
            },
            isNull(),
          )
        }
      }

      @Nested
      @TestInstance(TestInstance.Lifecycle.PER_CLASS)
      inner class WhenMappingIsMissing {
        @BeforeAll
        fun setUp() {
          setUpTestClass()

          locationsApi.stubDeleteLocation(DPS_LOCATION_ID)
          mappingApi.stubLocationsDeleteMapping(DPS_LOCATION_ID)

          awsSqsLocationsOffenderEventsClient.sendMessage(
            locationsQueueOffenderEventsUrl,
            locationEvent(recordDeleted = true),
          )
          awsSqsLocationsOffenderEventDlqClient.waitForMessageCountOnQueue(locationsQueueOffenderEventsDlqUrl, 1)
        }

        @Test
        fun `will repeatedly try to retrieve mapping`() {
          mappingApi.verify(moreThanOrExactly(2), getRequestedFor(urlPathEqualTo(NOMIS_MAPPING_API_URL)))
        }

        @Test
        fun `will not delete the location from the locations service`() {
          locationsApi.verify(
            exactly(0),
            deleteRequestedFor(urlPathEqualTo("/sync/delete/$DPS_LOCATION_ID")),
          )
        }

        @Test
        fun `will not create telemetry tracking the deletion`() {
          verify(telemetryClient, times(0)).trackEvent(
            eq("locations-deleted-synchronisation-success"),
            any(),
            anyOrNull(),
          )
        }
      }

      @Nested
      @TestInstance(TestInstance.Lifecycle.PER_CLASS)
      inner class WhenDeleteLocationFails {
        @BeforeAll
        fun setUp() {
          setUpTestClass()

          mappingApi.stubGetLocation(DPS_LOCATION_ID, NOMIS_LOCATION_ID)
          locationsApi.stubDeleteLocationWithError(DPS_LOCATION_ID)

          awsSqsLocationsOffenderEventsClient.sendMessage(
            locationsQueueOffenderEventsUrl,
            locationEvent(recordDeleted = true),
          )
          awsSqsLocationsOffenderEventDlqClient.waitForMessageCountOnQueue(locationsQueueOffenderEventsDlqUrl, 1)
        }

        @Test
        fun `will retrieve mapping`() {
          mappingApi.verify(getRequestedFor(urlPathEqualTo(NOMIS_MAPPING_API_URL)))
        }

        @Test
        fun `will repeatedly fail to delete the location from the locations service`() {
          locationsApi.verify(
            moreThanOrExactly(2),
            deleteRequestedFor(urlPathEqualTo("/sync/delete/$DPS_LOCATION_ID")),
          )
        }

        @Test
        fun `will not delete the mapping`() {
          mappingApi.verify(
            exactly(0),
            deleteRequestedFor(urlPathEqualTo("/mapping/locations/dps/$DPS_LOCATION_ID")),
          )
        }

        @Test
        fun `will create failure telemetry`() {
          verify(telemetryClient, times(2)).trackEvent(
            eq("locations-deleted-synchronisation-failed"),
            check {
              assertThat(it["exception"]).startsWith("500 Internal Server Error from DELETE")
            },
            isNull(),
          )
        }
      }

      @Nested
      @TestInstance(TestInstance.Lifecycle.PER_CLASS)
      inner class WhenDeleteMappingFails {
        @BeforeAll
        fun setUp() {
          setUpTestClass()

          mappingApi.stubGetLocation(DPS_LOCATION_ID, NOMIS_LOCATION_ID)
          locationsApi.stubDeleteLocation(DPS_LOCATION_ID)
          mappingApi.stubLocationsDeleteMappingWithError(DPS_LOCATION_ID)

          awsSqsLocationsOffenderEventsClient.sendMessage(
            locationsQueueOffenderEventsUrl,
            locationEvent(recordDeleted = true),
          ).also {
            waitForAnyProcessingToComplete("locations-deleted-synchronisation-success", "locations-deleted-mapping-failed")
          }
        }

        @Test
        fun `will retrieve mapping`() {
          mappingApi.verify(getRequestedFor(urlPathEqualTo(NOMIS_MAPPING_API_URL)))
        }

        @Test
        fun `will delete the location from the locations service`() {
          locationsApi.verify(
            exactly(1),
            deleteRequestedFor(urlPathEqualTo("/sync/delete/$DPS_LOCATION_ID")),
          )
        }

        @Test
        fun `will fail to delete the mapping once only`() {
          mappingApi.verify(
            exactly(1),
            deleteRequestedFor(urlPathEqualTo("/mapping/locations/dps/$DPS_LOCATION_ID")),
          )
        }

        @Test
        fun `will create telemetry tracking the deletion`() {
          verify(telemetryClient).trackEvent(
            eq("locations-deleted-synchronisation-success"),
            check {
              assertThat(it["dpsLocationId"]).isEqualTo(DPS_LOCATION_ID)
            },
            isNull(),
          )
          verify(telemetryClient).trackEvent(
            eq("locations-deleted-mapping-failed"),
            check {
              assertThat(it["dpsLocationId"]).isEqualTo(DPS_LOCATION_ID)
            },
            isNull(),
          )
        }
      }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("When Profile is deleted in Nomis")
    inner class WhenProfileDeleted {
      @BeforeAll
      fun setUp() {
        setUpTestClass()

        nomisApi.stubGetLocation(NOMIS_LOCATION_ID, NOMIS_PARENT_LOCATION_ID)
        mappingApi.stubGetLocation(DPS_LOCATION_ID, NOMIS_LOCATION_ID)
        mappingApi.stubGetLocation(DPS_PARENT_LOCATION_ID, NOMIS_PARENT_LOCATION_ID)
        locationsApi.stubUpsertLocationForSynchronisation(DPS_LOCATION_ID)

        awsSqsLocationsOffenderEventsClient.sendMessage(
          locationsQueueOffenderEventsUrl,
          locationEvent(eventType = "AGY_INT_LOC_PROFILES-UPDATED", recordDeleted = true),
        ).also {
          waitForAnyProcessingToComplete("locations-updated-synchronisation-success")
        }
      }

      @Test
      fun `will retrieve details about the location from NOMIS`() {
        nomisApi.verify(getRequestedFor(urlEqualTo(NOMIS_API_URL)))
      }

      @Test
      fun `will retrieve mapping to check if this is a new location`() {
        mappingApi.verify(getRequestedFor(urlPathEqualTo(NOMIS_MAPPING_API_URL)))
      }

      @Test
      fun `will send an update to the location in the locations service`() {
        locationsApi.verify(postRequestedFor(urlPathEqualTo("/sync/upsert")))
      }

      @Test
      fun `will not add a new mapping between the two records`() {
        mappingApi.verify(exactly(0), postRequestedFor(anyUrl()))
      }

      @Test
      fun `will create telemetry tracking the update`() {
        verify(telemetryClient).trackEvent(
          eq("locations-updated-synchronisation-success"),
          check {
            assertThat(it["dpsLocationId"]).isEqualTo(DPS_LOCATION_ID)
            assertThat(it["nomisLocationId"]).isEqualTo(NOMIS_LOCATION_ID.toString())
          },
          isNull(),
        )
      }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("When Usage is deleted in Nomis")
    inner class WhenUsageDeleted {
      @BeforeAll
      fun setUp() {
        setUpTestClass()

        nomisApi.stubGetLocation(NOMIS_LOCATION_ID, NOMIS_PARENT_LOCATION_ID)
        mappingApi.stubGetLocation(DPS_LOCATION_ID, NOMIS_LOCATION_ID)
        mappingApi.stubGetLocation(DPS_PARENT_LOCATION_ID, NOMIS_PARENT_LOCATION_ID)
        locationsApi.stubUpsertLocationForSynchronisation(DPS_LOCATION_ID)

        awsSqsLocationsOffenderEventsClient.sendMessage(
          locationsQueueOffenderEventsUrl,
          locationEvent(eventType = "INT_LOC_USAGE_LOCATIONS-UPDATED", recordDeleted = true),
        ).also {
          waitForAnyProcessingToComplete("locations-updated-synchronisation-success")
        }
      }

      @Test
      fun `will retrieve details about the location from NOMIS`() {
        nomisApi.verify(getRequestedFor(urlEqualTo(NOMIS_API_URL)))
      }

      @Test
      fun `will retrieve mapping to check if this is a new location`() {
        mappingApi.verify(getRequestedFor(urlPathEqualTo(NOMIS_MAPPING_API_URL)))
      }

      @Test
      fun `will send an update to the location in the locations service`() {
        locationsApi.verify(postRequestedFor(urlPathEqualTo("/sync/upsert")))
      }

      @Test
      fun `will not add a new mapping between the two records`() {
        mappingApi.verify(exactly(0), postRequestedFor(anyUrl()))
      }

      @Test
      fun `will create telemetry tracking the update`() {
        verify(telemetryClient).trackEvent(
          eq("locations-updated-synchronisation-success"),
          check {
            assertThat(it["dpsLocationId"]).isEqualTo(DPS_LOCATION_ID)
            assertThat(it["nomisLocationId"]).isEqualTo(NOMIS_LOCATION_ID.toString())
          },
          isNull(),
        )
      }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("When Usage is deleted in Nomis for location which does not exist")
    inner class WhenUsageDeletedNoLocation {
      @BeforeAll
      fun setUp() {
        setUpTestClass()

        awsSqsLocationsOffenderEventsClient.sendMessage(
          locationsQueueOffenderEventsUrl,
          locationEvent(eventType = "INT_LOC_USAGE_LOCATIONS-UPDATED", locationId = 99999),
        ).also {
          waitForAnyProcessingToComplete("locations-synchronisation-skipped-usage")
        }
      }

      @Test
      fun `will create telemetry tracking the update`() {
        verify(telemetryClient).trackEvent(
          eq("locations-synchronisation-skipped-usage"),
          check {
            assertThat(it["nomisLocationId"]).isEqualTo("99999")
          },
          isNull(),
        )
      }
    }
  }
}

fun SqsAsyncClient.waitForMessageCountOnQueue(queueUrl: String, messageCount: Int) = await untilCallTo {
  countAllMessagesOnQueue(queueUrl)
    .get()
} matches { it == messageCount }

fun locationEvent(
  eventType: String = "AGENCY_INTERNAL_LOCATIONS-UPDATED",
  locationId: Long = NOMIS_LOCATION_ID,
  auditModuleName: String = "OIMILOCA",
  recordDeleted: Boolean = false,
  prison: String = "HMI",
  description: String = "$prison-D-1-007",
) = """{
    "Type" : "Notification",
    "MessageId" : "be8e7273-0446-5590-8c7f-2f24e966322e",
    "TopicArn" : "arn:aws:sns:eu-west-2:754256621582:cloud-platform-Digital-Prison-Services-f221e27fcfcf78f6ab4f4c3cc165eee7",
    "Message" : "{\"nomisEventType\":\"$eventType\",\"recordDeleted\":\"$recordDeleted\",\"eventDatetime\":\"2024-04-22T16:36:47.0000000Z\",\"prisonId\":\"$prison\",\"description\":\"$description\",\"eventType\":\"$eventType\",\"auditModuleName\":\"$auditModuleName\",\"internalLocationId\":\"$locationId\"}",
    "Timestamp" : "2023-08-17T09:39:44.790Z",
    "SignatureVersion" : "1",
    "Signature" : "dummy==",
    "SigningCertURL" : "https://sns.eu-west-2.amazonaws.com/SimpleNotificationService-01d088a6f77103d0fe307c0069e40ed6.pem",
    "UnsubscribeURL" : "https://sns.eu-west-2.amazonaws.com/?Action=Unsubscribe&SubscriptionArn=arn:aws:sns:eu-west-2:754256621582:cloud-platform-Digital-Prison-Services-f221e27fcfcf78f6ab4f4c3cc165eee7:bc997c88-9318-4ec0-b424-3f4579c9be6d",
    "MessageAttributes" : {
      "publishedAt" : {"Type":"String","Value":"2023-08-17T10:39:44.744191611+01:00"},
      "eventType" : {"Type": "String","Value": "$eventType"}
   }
}
""".trimIndent()
