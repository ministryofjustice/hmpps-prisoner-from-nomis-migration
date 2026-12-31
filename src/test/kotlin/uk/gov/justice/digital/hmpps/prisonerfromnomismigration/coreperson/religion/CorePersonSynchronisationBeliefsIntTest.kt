package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson

import com.github.tomakehurst.wiremock.client.WireMock.deleteRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.putRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo
import com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching
import kotlinx.coroutines.test.runTest
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.mockito.kotlin.check
import org.mockito.kotlin.eq
import org.mockito.kotlin.isNull
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.springframework.beans.factory.annotation.Autowired
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.religion.ReligionsMappingApiMockServer
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.integration.sendMessage
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.DuplicateErrorContentObject
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.DuplicateMappingErrorResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.ReligionMappingDto
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.wiremock.withRequestBodyJsonPath

class CorePersonSynchronisationBeliefsIntTest(
  @Autowired private val nomisApi: CorePersonNomisApiMockServer,
  @Autowired private val mappingApiMock: ReligionsMappingApiMockServer,
) : CorePersonIntegrationTestBase() {
  private val cprApi = CorePersonCprApiExtension.cprCorePersonServer

  @Nested
  @DisplayName("OFFENDER_BELIEFS")
  inner class OffenderBeliefs {
    @Nested
    @DisplayName("OFFENDER_BELIEFS-INSERTED")
    inner class OffenderBeliefsCreated {

      @Nested
      inner class WhenCreatedInDps {
        @BeforeEach
        fun setUp() {
          sendBeliefsEvent(
            prisonerNumber = "A1234AA",
            beliefId = 1,
            eventType = "INSERTED",
            auditModuleName = "DPS_SYNCHRONISATION",
          )
            .also { waitForAnyProcessingToComplete() }
        }

        @Test
        fun `will track telemetry`() {
          verify(telemetryClient).trackEvent(
            eq("coreperson-beliefs-synchronisation-created-skipped"),
            check {
              assertThat(it["prisonNumber"]).isEqualTo("A1234AA")
              assertThat(it["nomisId"]).isEqualTo("1")
            },
            isNull(),
          )
        }
      }

      @Nested
      inner class HappyPath {

        @BeforeEach
        fun setup() {
          // The only time we should be acting on an insert event is when there is one unmapped belief.
          // Otherwise, we should be acting on the update only.
          nomisApi.stubGetOffenderReligions(prisonNumber = "A1234AA", religions = listOf(offenderBelief1))
          // There should be no mappings for this offender
          mappingApiMock.stubExistsReligionMappingByNomisPrisonNumber("A1234AA", false)
          cprApi.stubSyncCreateOffenderBelief("A1234AA")
          mappingApiMock.stubCreateReligionMapping()
        }

        @Nested
        inner class HappyPathNoFailures {
          @Test
          fun `should sync new belief to CPR`() = runTest {
            sendBeliefsEvent(prisonerNumber = "A1234AA", beliefId = 1, eventType = "INSERTED")
              .also { waitForAnyProcessingToComplete() }

            verifyNomis(offenderNo = "A1234AA")
            verifyMappingExists(nomisPrisonNumber = "A1234AA")
            cprApi.verify(
              postRequestedFor(urlPathEqualTo("/syscon-sync/person/A1234AA/religion"))
                .withRequestBodyJsonPath("nomisReligionId", 1)
                .withRequestBodyJsonPath("current", true)
                .withRequestBodyJsonPath("religionCode", "ZORO")
                .withRequestBodyJsonPath("changeReasonKnown", false)
                .withRequestBodyJsonPath("startDate", "2015-08-02")
                .withRequestBodyJsonPath("createUserId", "KOFEADDY")
                .withRequestBodyJsonPath("createDateTime", "2016-08-01T10:55:00"),
            )
            verifyMappingSaved()

            verifyTelemetry(
              "coreperson-beliefs-synchronisation-created-success",
              offenderNo = "A1234AA",
              nomisId = 1,
            )
          }
        }

        @Nested
        inner class HappyPathWithMappingFailures {
          @Nested
          inner class MappingFailures {

            @Nested
            inner class FailureAndRecovery {
              @BeforeEach
              fun setUp() {
                mappingApiMock.stubCreateReligionMappingFailureFollowedBySuccess()
                mappingApiMock.stubExistsReligionMappingByNomisPrisonNumber("A1234AA", false)
                sendBeliefsEvent(prisonerNumber = "A1234AA", beliefId = 1, eventType = "INSERTED")
                  .also { waitForAnyProcessingToComplete("coreperson-beliefs-synchronisation-mapping-created") }

                verifyNomis(offenderNo = "A1234AA")
                verifyMappingExists(nomisPrisonNumber = "A1234AA")
                verifyCpr()
              }

              @Test
              fun `will eventually create mapping after a retry`() {
                verifyMappingSaved(2)
              }

              @Test
              fun `will track telemetry`() {
                verify(telemetryClient).trackEvent(
                  eq("coreperson-beliefs-synchronisation-created-success"),
                  check {
                    assertThat(it["prisonNumber"]).isEqualTo("A1234AA")
                    assertThat(it["nomisId"]).isEqualTo("1")
                  },
                  isNull(),
                )
              }
            }

            @Nested
            inner class DuplicateDetected {
              val cprExistingId = "existing"
              val cprDuplicateId = "duplicate"

              @BeforeEach
              fun setUp() {
                mappingApiMock.stubCreateReligionMapping(
                  error = DuplicateMappingErrorResponse(
                    moreInfo = DuplicateErrorContentObject(
                      duplicate = ReligionMappingDto(
                        nomisPrisonNumber = "A1234AA",
                        cprId = cprDuplicateId,
                        nomisId = 1,
                        mappingType = ReligionMappingDto.MappingType.NOMIS_CREATED,
                      ),
                      existing = ReligionMappingDto(
                        nomisPrisonNumber = "A1234AA",
                        cprId = cprExistingId,
                        nomisId = 1,
                        mappingType = ReligionMappingDto.MappingType.NOMIS_CREATED,
                      ),
                    ),
                    errorCode = 1409,
                    status = DuplicateMappingErrorResponse.Status._409_CONFLICT,
                    userMessage = "Duplicate mapping",
                  ),
                )
                mappingApiMock.stubExistsReligionMappingByNomisPrisonNumber("A1234AA", false)
                sendBeliefsEvent(prisonerNumber = "A1234AA", beliefId = 1, eventType = "INSERTED")
                  .also { waitForAnyProcessingToComplete("coreperson-beliefs-synchronisation-duplicate") }
              }

              @Test
              fun `will create the religion in CPR only once`() {
                verifyCpr(1)
              }

              @Test
              fun `will not bother retrying mapping`() {
                verifyMappingSaved(1)
              }

              @Test
              fun `will track telemetry`() {
                verify(telemetryClient).trackEvent(
                  eq("coreperson-beliefs-synchronisation-created-success"),
                  check {
                    assertThat(it["prisonNumber"]).isEqualTo("A1234AA")
                    assertThat(it["nomisId"]).isEqualTo("1")
                  },
                  isNull(),
                )

                verify(telemetryClient).trackEvent(
                  eq("coreperson-beliefs-synchronisation-duplicate"),
                  check {
                    assertThat(it["nomisPrisonNumber"]).isEqualTo("A1234AA")
                    assertThat(it["existingNomisId"]).isEqualTo("1")
                    assertThat(it["existingCprId"]).isEqualTo(cprExistingId)
                    assertThat(it["duplicateNomisId"]).isEqualTo("1")
                    assertThat(it["duplicateCprId"]).isEqualTo(cprDuplicateId)
                  },
                  isNull(),
                )
              }
            }
          }
        }
      }

      @Nested
      inner class UnHappyPath {
        @Nested
        inner class AlreadyExists {

          @BeforeEach
          fun setUp() {
            mappingApiMock.stubExistsReligionMappingByNomisPrisonNumber(nomisPrisonNumber = "A1234AA", exists = true)
            sendBeliefsEvent(prisonerNumber = "A1234AA", beliefId = 1, eventType = "INSERTED")
              .also { waitForAnyProcessingToComplete() }
          }

          @Test
          fun `will not call Nomis`() {
            verifyNomis("A1234AA", 0)
          }

          @Test
          fun `will not create the religion in CPR`() {
            verifyCpr(0)
          }

          @Test
          fun `will not attempt to create a mapping`() {
            verifyMappingSaved(0)
          }

          @Test
          fun `will track telemetry`() {
            verify(telemetryClient).trackEvent(
              eq("coreperson-beliefs-synchronisation-created-ignored"),
              check {
                assertThat(it["prisonNumber"]).isEqualTo("A1234AA")
                assertThat(it["nomisId"]).isEqualTo("1")
              },
              isNull(),
            )
          }
        }
      }
    }

    @Nested
    @DisplayName("OFFENDER_BELIEFS-UPDATED")
    inner class OffenderBeliefsUpdated {
      @Nested
      inner class WhenUpdatedInDps {
        @BeforeEach
        fun setUp() {
          sendBeliefsEvent(
            prisonerNumber = "A1234AA",
            beliefId = 1,
            eventType = "UPDATED",
            auditModuleName = "DPS_SYNCHRONISATION",
          )
            .also { waitForAnyProcessingToComplete() }
        }

        @Test
        fun `will track telemetry`() {
          verify(telemetryClient).trackEvent(
            eq("coreperson-beliefs-synchronisation-updated-created-skipped"),
            check {
              assertThat(it["prisonNumber"]).isEqualTo("A1234AA")
              assertThat(it["nomisId"]).isEqualTo("1")
            },
            isNull(),
          )
        }
      }

      @Nested
      inner class HappyPathCreate {
        @BeforeEach
        fun setup() {
          // We should act on an update event to create when we find an unmapped active belief
          nomisApi.stubGetOffenderReligions(prisonNumber = "A1234AA", religions = multipleBeliefs())
          // Active belief has no mapping
          mappingApiMock.stubGetReligionByNomisIdOrNull(nomisId = 1, nomisPrisonNumber = "A1234AA", null)
          mappingApiMock.stubGetReligionByNomisIdOrNull(nomisId = 2, nomisPrisonNumber = "A1234AA")
          cprApi.stubSyncCreateOffenderBelief("A1234AA")
          mappingApiMock.stubCreateReligionMapping()
          // Event is based on the previously active belief
          sendBeliefsEvent(prisonerNumber = "A1234AA", beliefId = 2, eventType = "UPDATED")
            .also { waitForAnyProcessingToComplete("coreperson-beliefs-synchronisation-created-success") }
        }

        @Test
        fun `should sync new belief to CPR`() = runTest {
          verifyNomis(offenderNo = "A1234AA")
          verifyMappingCheck(nomisId = 1)
          cprApi.verify(
            postRequestedFor(urlPathEqualTo("/syscon-sync/person/A1234AA/religion"))
              .withRequestBodyJsonPath("nomisReligionId", 1)
              .withRequestBodyJsonPath("current", true)
              .withRequestBodyJsonPath("religionCode", "ZORO")
              .withRequestBodyJsonPath("changeReasonKnown", false)
              .withRequestBodyJsonPath("startDate", "2015-08-02")
              .withRequestBodyJsonPath("createUserId", "KOFEADDY")
              .withRequestBodyJsonPath("createDateTime", "2016-08-01T10:55:00"),
          )
          verifyMappingSaved()

          verifyTelemetry(
            "coreperson-beliefs-synchronisation-created-success",
            offenderNo = "A1234AA",
            nomisId = 1,
          )
        }

        @Test
        fun `will track telemetry`() {
          verify(telemetryClient).trackEvent(
            eq("coreperson-beliefs-synchronisation-created-success"),
            check {
              assertThat(it["prisonNumber"]).isEqualTo("A1234AA")
              assertThat(it["nomisId"]).isEqualTo("1")
            },
            isNull(),
          )
        }
      }

      @Nested
      inner class HappyPathUpdate {

        @BeforeEach
        fun setup() {
          // We should act on an update event to do a simple update of the comment when there is already a mapping.
          val multipleBeliefs = multipleBeliefs()
          nomisApi.stubGetOffenderReligions(prisonNumber = "A1234AA", religions = multipleBeliefs)
          // Active belief already has a mapping
          mappingApiMock.stubGetReligionByNomisIdOrNull(nomisId = 1, nomisPrisonNumber = "A1234AA")
          // This is the belief that is having its comment updated
          mappingApiMock.stubGetReligionByNomisIdOrNull(nomisId = 2, nomisPrisonNumber = "A1234AA")
          cprApi.stubSyncUpdateOffenderBelief("A1234AA", "123456")
          sendBeliefsEvent(prisonerNumber = "A1234AA", beliefId = 2, eventType = "UPDATED")
            .also { waitForAnyProcessingToComplete("coreperson-beliefs-synchronisation-updated-success") }
        }

        @Test
        fun `should sync belief to CPR`() = runTest {
          verifyNomis(offenderNo = "A1234AA")
          verifyMappingCheck(nomisId = 2)
          cprApi.verify(
            putRequestedFor(urlPathEqualTo("/syscon-sync/person/A1234AA/religion/123456"))
              .withRequestBodyJsonPath("comments", "No longer believes in Zoroastrianism")
              .withRequestBodyJsonPath("modifyUserId", "KOFE_MOD")
              .withRequestBodyJsonPath("modifyDateTime", "2017-08-01T10:55:00"),
          )
          verifyMappingSaved(count = 0)
        }

        @Test
        fun `will track telemetry`() {
          verify(telemetryClient).trackEvent(
            eq("coreperson-beliefs-synchronisation-updated-success"),
            check {
              assertThat(it["prisonNumber"]).isEqualTo("A1234AA")
              assertThat(it["nomisId"]).isEqualTo("2")
              assertThat(it["cprId"]).isEqualTo("123456")
            },
            isNull(),
          )
        }
      }
    }

    @Nested
    @DisplayName("OFFENDER_BELIEFS-DELETED")
    inner class OffenderBeliefsDeleted {
      @Nested
      inner class WhenDeletedInDps {
        @BeforeEach
        fun setUp() {
          sendBeliefsEvent(
            prisonerNumber = "A1234AA",
            beliefId = 1,
            eventType = "DELETED",
            auditModuleName = "DPS_SYNCHRONISATION",
          )
            .also { waitForAnyProcessingToComplete("coreperson-beliefs-synchronisation-deleted-skipped") }
        }

        @Test
        fun `will not call NOMIS or CPR`() {
          verifyNomis(count = 0)
          cprApi.verify(0, deleteRequestedFor(urlPathMatching("/syscon-sync/person/A1234AA/religion.*")))
        }

        @Test
        fun `will track telemetry`() {
          verify(telemetryClient).trackEvent(
            eq("coreperson-beliefs-synchronisation-deleted-skipped"),
            check {
              assertThat(it["prisonNumber"]).isEqualTo("A1234AA")
              assertThat(it["nomisOffenderBeliefId"]).isEqualTo("1")
            },
            isNull(),
          )
        }
      }

      @Nested
      inner class WhenDeletedInNomis {
        @BeforeEach
        fun setUp() {
          sendBeliefsEvent(
            prisonerNumber = "A1234AA",
            beliefId = 1,
            eventType = "DELETED",
            auditModuleName = "OIDBELIF",
          )
            .also { waitForAnyProcessingToComplete("coreperson-beliefs-synchronisation-deleted-notimplemented") }
        }

        @Test
        fun `will track telemetry`() {
          verify(telemetryClient).trackEvent(
            eq("coreperson-beliefs-synchronisation-deleted-notimplemented"),
            check {
              assertThat(it["prisonNumber"]).isEqualTo("A1234AA")
              assertThat(it["nomisOffenderBeliefId"]).isEqualTo("1")
            },
            isNull(),
          )
        }
      }
    }
  }

  private fun verifyNomis(offenderNo: String = "A1234AA", count: Int = 1) {
    nomisApi.verify(count, getRequestedFor(urlPathMatching("/core-person/$offenderNo/religions")))
  }
  private fun verifyCpr(count: Int = 1) {
    cprApi.verify(count, postRequestedFor(urlPathMatching("/syscon-sync/person/A1234AA/religion")))
  }

  private fun verifyMappingExists(nomisPrisonNumber: String = "") {
    mappingApiMock.verify(getRequestedFor(urlPathMatching("/mapping/core-person-religion/religion/nomis-prison-number/$nomisPrisonNumber/exists")))
  }

  private fun verifyMappingCheck(nomisId: Long = 1) {
    mappingApiMock.verify(getRequestedFor(urlPathMatching("/mapping/core-person-religion/religion/nomis-id/$nomisId")))
  }
  private fun verifyMappingSaved(count: Int = 1) {
    mappingApiMock.verify(count, postRequestedFor(urlPathMatching("/mapping/core-person-religion/religion")))
  }

  private fun verifyTelemetry(
    name: String,
    offenderNo: String = "A1234AA",
    nomisId: Long = 1,
    error: String? = null,
    count: Int = 1,
  ) = verify(telemetryClient, times(count)).trackEvent(
    eq(name),
    check {
      assertThat(it["prisonNumber"]).isEqualTo(offenderNo)
      assertThat(it["nomisId"]).isEqualTo(nomisId.toString())
      error?.run { assertThat(it["error"]).isEqualTo(error) }
    },
    isNull(),
  )

  private fun beliefsEvent(
    prisonerNumber: String = "A1234AA",
    beliefId: Long = 234,
    eventType: String,
    auditModuleName: String? = "OIDBELIF",
  ) = """
   {
      "Type" : "Notification",
      "MessageId" : "298a61d6-e078-51f2-9c60-3f348f8bde68",
      "TopicArn" : "arn:aws:sns:eu-west-2:754256621582:cloud-platform-Digital-Prison-Services-f221e27fcfcf78f6ab4f4c3cc165eee7",
      "Message" : "{\"eventType\":\"OFFENDER_BELIEFS-$eventType\",\"eventDatetime\":\"2024-06-11T16:30:59\",\"offenderIdDisplay\":\"$prisonerNumber\",\"bookingId\":12345,\"rootOffenderId\":123,\"offenderBeliefId\":$beliefId,\"auditModuleName\":\"$auditModuleName\"}",
      "Timestamp" : "2024-06-11T15:30:59.048Z",
      "SignatureVersion" : "1",
      "Signature" : "kyuV8tDWmRoixtnyXauR/mzBdkO4yWXEFLZU6256JRIRfcGBNdn7+TPcRnM7afa6N6DwUs3TDKQ17U7W8hkB86r/J1PsfEpF8qOr8bZd4J/RDNAHJxmNnuTzy351ISDYjdxccREF57pLXtaMcu0Z6nJTTnv9pn7qOVasuxUIGANaD214P6iXkWvsFj0AgR1TVITHW5jMFTE+ln2PTLQ9N6dwx4/foIlFsQu7rWnx3hy9+x7gtInnDIaQSvI2gHQQI51TpQrES0YKjn5Tb25ANS8bZooK7knt9F+Hv3bejDyXWgR3fyC4SJbUvbVhfVI/aRhOv/qLwFGSOFKt6I0KAA==",
      "SigningCertURL" : "https://sns.eu-west-2.amazonaws.com/SimpleNotificationService-60eadc530605d63b8e62a523676ef735.pem",
      "UnsubscribeURL" : "https://sns.eu-west-2.amazonaws.com/?Action=Unsubscribe&SubscriptionArn=arn:aws:sns:eu-west-2:754256621582:cloud-platform-Digital-Prison-Services-f221e27fcfcf78f6ab4f4c3cc165eee7:e5c3f313-ccda-4a2f-9667-e2519fd01a19",
      "MessageAttributes" : {
        "publishedAt" : {"Type":"String","Value":"2024-06-11T16:30:59.023769832+01:00"},
        "eventType" : {"Type":"String","Value":"OFFENDER_BELIEFS-$eventType"}
      }
   }
  """.trimIndent()

  private fun sendBeliefsEvent(
    prisonerNumber: String,
    beliefId: Long,
    eventType: String,
    auditModuleName: String? = null,
  ) = awsSqsCorePersonOffenderEventsClient.sendMessage(
    corePersonQueueOffenderEventsUrl,
    beliefsEvent(prisonerNumber, beliefId, eventType, auditModuleName),
  )
}
