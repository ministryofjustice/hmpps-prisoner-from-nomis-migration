package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus

import com.github.tomakehurst.wiremock.client.WireMock.anyUrl
import com.github.tomakehurst.wiremock.client.WireMock.deleteRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.putRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo
import org.assertj.core.api.Assertions.assertThat
import org.awaitility.kotlin.await
import org.awaitility.kotlin.matches
import org.awaitility.kotlin.untilAsserted
import org.awaitility.kotlin.untilCallTo
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.mockito.kotlin.atLeastOnce
import org.mockito.kotlin.check
import org.mockito.kotlin.eq
import org.mockito.kotlin.isNull
import org.mockito.kotlin.verify
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpStatus.INTERNAL_SERVER_ERROR
import org.springframework.http.HttpStatus.NOT_FOUND
import software.amazon.awssdk.services.sqs.SqsAsyncClient
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helper.bookingDeletedEvent
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helper.bookingMovedDomainEvent
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helper.mergeDomainEvent
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.integration.sendMessage
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus.LegalStatusDpsApiExtension.Companion.dpsLegalStatusServer
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus.LegalStatusDpsApiMockServer.Companion.getRequestBody
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus.LegalStatusDpsApiMockServer.Companion.syncMigrationBulkCreateImprisonmentStatusesResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus.model.SyncCreateImprisonmentStatusRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus.model.SyncMigrationBulkCreateImprisonmentStatusesResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus.model.SyncMigrationCreateImprisonmentStatusesRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus.model.SyncUpdateImprisonmentStatusRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.DuplicateErrorContentObject
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.DuplicateMappingErrorResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.CodeDescription
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.wiremock.NomisApiExtension.Companion.nomisApi
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.wiremock.withRequestBodyJsonPath
import uk.gov.justice.hmpps.sqs.countAllMessagesOnQueue
import java.time.LocalDateTime
import java.util.UUID
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus.LegalStatusDpsApiMockServer.Companion.imprisonmentStatusResponse as dpsImprisonmentStatusResponse

class LegalStatusSyncIntTest(
  @Autowired private val nomisApiMock: LegalStatusNomisApiMockServer,
  @Autowired private val mappingApiMock: LegalStatusMappingApiMockServer,
) : LegalStatusIntegrationTestBase() {
  private val dpsApiMock = dpsLegalStatusServer
  private val dlqClient by lazy { legalStatusOffenderEventsQueue.sqsDlqClient as SqsAsyncClient }
  private val dlqUrl by lazy { legalStatusOffenderEventsQueue.dlqUrl as String }

  private val bookingId = 12345L
  private val sequence = 3L
  private val offenderNo = "A1234BC"
  private val dpsImprisonmentStatusId: UUID = UUID.fromString("a04f7a8d-61aa-400c-9395-f4dc62f36ab0")

  @Nested
  @DisplayName("OFFENDER_IMPRISON-STATUSES_INSERTED")
  inner class ImprisonmentStatusInserted {

    @Nested
    inner class WhenCreatedInDps {
      @BeforeEach
      fun setUp() {
        legalStatusOffenderEventsQueue.sendMessage(
          imprisonmentStatusEvent(
            eventType = "OFFENDER_IMPRISON-STATUSES_INSERTED",
            bookingId = bookingId,
            offenderNo = offenderNo,
            imprisonmentStatusSeq = sequence,
            auditModuleName = "DPS_SYNCHRONISATION",
          ),
        ).also { waitForAnyProcessingToComplete() }
      }

      @Test
      fun `will track telemetry`() {
        verify(telemetryClient).trackEvent(
          eq("legalstatus-synchronisation-created-skipped"),
          check {
            assertThat(it["bookingId"]).isEqualTo(bookingId.toString())
            assertThat(it["offenderNo"]).isEqualTo(offenderNo)
            assertThat(it["nomisSequence"]).isEqualTo(sequence.toString())
          },
          isNull(),
        )
      }

      @Test
      fun `will not check the mapping or create in DPS`() {
        mappingApiMock.verify(0, getRequestedFor(anyUrl()))
        dpsApiMock.verify(0, postRequestedFor(anyUrl()))
      }
    }

    @Nested
    inner class WhenCreatedInNomis {

      @Nested
      inner class MappingAlreadyExists {
        @BeforeEach
        fun setUp() {
          mappingApiMock.stubGetByNomisId(
            nomisBookingId = bookingId,
            nomisSequenceNumber = sequence.toInt(),
            mapping = imprisonmentStatusMapping(
              nomisBookingId = bookingId,
              nomisSequenceNumber = sequence.toInt(),
              dpsId = dpsImprisonmentStatusId,
            ),
          )
          legalStatusOffenderEventsQueue.sendMessage(
            imprisonmentStatusEvent(
              eventType = "OFFENDER_IMPRISON-STATUSES_INSERTED",
              bookingId = bookingId,
              offenderNo = offenderNo,
              imprisonmentStatusSeq = sequence,
            ),
          ).also { waitForAnyProcessingToComplete() }
        }

        @Test
        fun `will track telemetry`() {
          verify(telemetryClient).trackEvent(
            eq("legalstatus-synchronisation-created-ignored"),
            check {
              assertThat(it["bookingId"]).isEqualTo(bookingId.toString())
              assertThat(it["offenderNo"]).isEqualTo(offenderNo)
              assertThat(it["nomisSequence"]).isEqualTo(sequence.toString())
              assertThat(it["dpsImprisonmentStatusId"]).isEqualTo(dpsImprisonmentStatusId.toString())
            },
            isNull(),
          )
        }

        @Test
        fun `will not create in DPS`() {
          dpsApiMock.verify(0, postRequestedFor(anyUrl()))
        }
      }

      @Nested
      inner class HappyPath {
        @BeforeEach
        fun setUp() {
          mappingApiMock.stubGetByNomisId(nomisBookingId = bookingId, nomisSequenceNumber = sequence.toInt(), status = NOT_FOUND)
          nomisApiMock.stubGetImprisonmentStatus(
            bookingId = bookingId,
            sequence = sequence,
            response = imprisonmentStatusResponse(bookingId = bookingId, sequence = sequence, offenderNo = offenderNo).copy(
              status = CodeDescription(code = "SENT", description = "Adult Imprisonment Without Option"),
              createdBy = "USER1",
              createdAt = LocalDateTime.parse("2026-01-01T10:00:00"),
              updatedBy = "USER2",
              updatedAt = LocalDateTime.parse("2026-01-02T10:00:00"),
              comment = "some comment",
            ),
          )
          dpsApiMock.stubCreateImprisonmentStatus(dpsImprisonmentStatusResponse(id = dpsImprisonmentStatusId))
          mappingApiMock.stubCreateMapping()

          legalStatusOffenderEventsQueue.sendMessage(
            imprisonmentStatusEvent(
              eventType = "OFFENDER_IMPRISON-STATUSES_INSERTED",
              bookingId = bookingId,
              offenderNo = offenderNo,
              imprisonmentStatusSeq = sequence,
            ),
          ).also { waitForAnyProcessingToComplete() }
        }

        @Test
        fun `will check if the mapping already exists`() {
          mappingApiMock.verify(getRequestedFor(urlPathEqualTo("/mapping/legal-status/nomis-booking-id/$bookingId/nomis-sequence/$sequence")))
        }

        @Test
        fun `will retrieve the NOMIS imprisonment status`() {
          nomisApi.verify(getRequestedFor(urlPathEqualTo("/prisoners/booking-id/$bookingId/imprisonment-statuses/$sequence")))
        }

        @Test
        fun `will create the imprisonment status in DPS`() {
          val request: SyncCreateImprisonmentStatusRequest = getRequestBody(postRequestedFor(urlPathEqualTo("/sync/imprisonment-status")))
          with(request) {
            assertThat(prisonNumber).isEqualTo(offenderNo)
            assertThat(prisonId).isEqualTo("MDI")
            assertThat(status).isEqualTo("SENT")
            assertThat(createdBy).isEqualTo("USER1")
            assertThat(createdAt).isEqualTo(LocalDateTime.parse("2026-01-01T10:00:00"))
            assertThat(updatedBy).isEqualTo("USER2")
            assertThat(updatedAt).isEqualTo(LocalDateTime.parse("2026-01-02T10:00:00"))
            assertThat(comment).isEqualTo("some comment")
          }
        }

        @Test
        fun `will create the mapping`() {
          mappingApiMock.verify(
            postRequestedFor(urlPathEqualTo("/mapping/legal-status"))
              .withRequestBodyJsonPath("dpsId", dpsImprisonmentStatusId.toString())
              .withRequestBodyJsonPath("nomisBookingId", bookingId)
              .withRequestBodyJsonPath("nomisSequenceNumber", sequence)
              .withRequestBodyJsonPath("mappingType", "NOMIS_CREATED"),
          )
        }

        @Test
        fun `will track telemetry`() {
          verify(telemetryClient).trackEvent(
            eq("legalstatus-synchronisation-created-success"),
            check {
              assertThat(it["bookingId"]).isEqualTo(bookingId.toString())
              assertThat(it["offenderNo"]).isEqualTo(offenderNo)
              assertThat(it["nomisSequence"]).isEqualTo(sequence.toString())
              assertThat(it["dpsImprisonmentStatusId"]).isEqualTo(dpsImprisonmentStatusId.toString())
            },
            isNull(),
          )
        }
      }

      @Nested
      inner class MappingFailures {
        @BeforeEach
        fun setUp() {
          mappingApiMock.stubGetByNomisId(nomisBookingId = bookingId, nomisSequenceNumber = sequence.toInt(), status = NOT_FOUND)
          nomisApiMock.stubGetImprisonmentStatus(bookingId = bookingId, sequence = sequence)
          dpsApiMock.stubCreateImprisonmentStatus(dpsImprisonmentStatusResponse(id = dpsImprisonmentStatusId))
        }

        @Nested
        inner class FailureAndRecovery {
          @BeforeEach
          fun setUp() {
            mappingApiMock.stubCreateMappingFailureFollowedBySuccess()

            legalStatusOffenderEventsQueue.sendMessage(
              imprisonmentStatusEvent(
                eventType = "OFFENDER_IMPRISON-STATUSES_INSERTED",
                bookingId = bookingId,
                offenderNo = offenderNo,
                imprisonmentStatusSeq = sequence,
              ),
            ).also { waitForAnyProcessingToComplete("legalstatus-synchronisation-mapping-created") }
          }

          @Test
          fun `will create the imprisonment status in DPS only once`() {
            dpsApiMock.verify(1, postRequestedFor(urlPathEqualTo("/sync/imprisonment-status")))
          }

          @Test
          fun `will eventually create the mapping after a retry`() {
            mappingApiMock.verify(2, postRequestedFor(urlPathEqualTo("/mapping/legal-status")))
          }

          @Test
          fun `will track telemetry`() {
            verify(telemetryClient).trackEvent(
              eq("legalstatus-synchronisation-created-success"),
              check {
                assertThat(it["bookingId"]).isEqualTo(bookingId.toString())
                assertThat(it["nomisSequence"]).isEqualTo(sequence.toString())
                assertThat(it["dpsImprisonmentStatusId"]).isEqualTo(dpsImprisonmentStatusId.toString())
              },
              isNull(),
            )

            verify(telemetryClient).trackEvent(
              eq("legalstatus-synchronisation-mapping-created"),
              check {
                assertThat(it["bookingId"]).isEqualTo(bookingId.toString())
                assertThat(it["nomisSequence"]).isEqualTo(sequence.toString())
                assertThat(it["dpsImprisonmentStatusId"]).isEqualTo(dpsImprisonmentStatusId.toString())
              },
              isNull(),
            )
          }
        }

        @Nested
        inner class DuplicateDetected {
          @BeforeEach
          fun setUp() {
            mappingApiMock.stubCreateMappingConflict(
              DuplicateMappingErrorResponse(
                moreInfo = DuplicateErrorContentObject(
                  duplicate = imprisonmentStatusMapping(
                    nomisBookingId = bookingId,
                    nomisSequenceNumber = sequence.toInt(),
                    dpsId = dpsImprisonmentStatusId,
                  ),
                  existing = imprisonmentStatusMapping(
                    nomisBookingId = bookingId,
                    nomisSequenceNumber = sequence.toInt(),
                    dpsId = UUID.fromString("00000000-0000-0000-0000-000000000001"),
                  ),
                ),
                errorCode = 1409,
                status = DuplicateMappingErrorResponse.Status._409_CONFLICT,
                userMessage = "Duplicate mapping",
              ),
            )

            legalStatusOffenderEventsQueue.sendMessage(
              imprisonmentStatusEvent(
                eventType = "OFFENDER_IMPRISON-STATUSES_INSERTED",
                bookingId = bookingId,
                offenderNo = offenderNo,
                imprisonmentStatusSeq = sequence,
              ),
            ).also { waitForAnyProcessingToComplete("from-nomis-sync-legalstatus-duplicate") }
          }

          @Test
          fun `will create the imprisonment status in DPS only once`() {
            dpsApiMock.verify(1, postRequestedFor(urlPathEqualTo("/sync/imprisonment-status")))
          }

          @Test
          fun `will not retry the mapping`() {
            mappingApiMock.verify(1, postRequestedFor(urlPathEqualTo("/mapping/legal-status")))
          }

          @Test
          fun `will track telemetry`() {
            await untilAsserted {
              verify(telemetryClient).trackEvent(
                eq("legalstatus-synchronisation-created-success"),
                check {
                  assertThat(it["bookingId"]).isEqualTo(bookingId.toString())
                  assertThat(it["nomisSequence"]).isEqualTo(sequence.toString())
                },
                isNull(),
              )
            }

            verify(telemetryClient).trackEvent(
              eq("from-nomis-sync-legalstatus-duplicate"),
              check {
                assertThat(it["duplicateNomisBookingId"]).isEqualTo(bookingId.toString())
                assertThat(it["duplicateNomisSequenceNumber"]).isEqualTo(sequence.toString())
                assertThat(it["duplicateDpsImprisonmentStatusId"]).isEqualTo(dpsImprisonmentStatusId.toString())
                assertThat(it["existingDpsImprisonmentStatusId"]).isEqualTo("00000000-0000-0000-0000-000000000001")
              },
              isNull(),
            )
          }
        }
      }
    }
  }

  @Nested
  @DisplayName("OFFENDER_IMPRISON-STATUSES_UPDATED")
  inner class ImprisonmentStatusUpdated {

    @Nested
    inner class WhenUpdatedInDps {
      @BeforeEach
      fun setUp() {
        legalStatusOffenderEventsQueue.sendMessage(
          imprisonmentStatusEvent(
            eventType = "OFFENDER_IMPRISON-STATUSES_UPDATED",
            bookingId = bookingId,
            offenderNo = offenderNo,
            imprisonmentStatusSeq = sequence,
            auditModuleName = "DPS_SYNCHRONISATION",
          ),
        ).also { waitForAnyProcessingToComplete() }
      }

      @Test
      fun `will track telemetry`() {
        verify(telemetryClient).trackEvent(
          eq("legalstatus-synchronisation-updated-skipped"),
          check {
            assertThat(it["bookingId"]).isEqualTo(bookingId.toString())
            assertThat(it["offenderNo"]).isEqualTo(offenderNo)
            assertThat(it["nomisSequence"]).isEqualTo(sequence.toString())
          },
          isNull(),
        )
      }

      @Test
      fun `will not check the mapping or update DPS`() {
        mappingApiMock.verify(0, getRequestedFor(anyUrl()))
        dpsApiMock.verify(0, putRequestedFor(anyUrl()))
      }
    }

    @Nested
    inner class WhenUpdatedInNomis {

      @Nested
      inner class MappingDoesNotExist {
        @BeforeEach
        fun setUp() {
          mappingApiMock.stubGetByNomisId(nomisBookingId = bookingId, nomisSequenceNumber = sequence.toInt(), status = NOT_FOUND)
          legalStatusOffenderEventsQueue.sendMessage(
            imprisonmentStatusEvent(
              eventType = "OFFENDER_IMPRISON-STATUSES_UPDATED",
              bookingId = bookingId,
              offenderNo = offenderNo,
              imprisonmentStatusSeq = sequence,
            ),
          )
          await untilCallTo { dlqClient.countAllMessagesOnQueue(dlqUrl).get() } matches { it == 1 }
        }

        @Test
        fun `will track telemetry for the failure`() {
          verify(telemetryClient, atLeastOnce()).trackEvent(
            eq("legalstatus-synchronisation-updated-error"),
            check {
              assertThat(it["bookingId"]).isEqualTo(bookingId.toString())
              assertThat(it["offenderNo"]).isEqualTo(offenderNo)
              assertThat(it["nomisSequence"]).isEqualTo(sequence.toString())
              assertThat(it["error"]).startsWith("404 Not Found")
            },
            isNull(),
          )
        }

        @Test
        fun `will not update DPS`() {
          dpsApiMock.verify(0, putRequestedFor(anyUrl()))
        }
      }

      @Nested
      inner class HappyPath {
        @BeforeEach
        fun setUp() {
          mappingApiMock.stubGetByNomisId(
            nomisBookingId = bookingId,
            nomisSequenceNumber = sequence.toInt(),
            mapping = imprisonmentStatusMapping(
              nomisBookingId = bookingId,
              nomisSequenceNumber = sequence.toInt(),
              dpsId = dpsImprisonmentStatusId,
            ),
          )
          nomisApiMock.stubGetImprisonmentStatus(
            bookingId = bookingId,
            sequence = sequence,
            response = imprisonmentStatusResponse(bookingId = bookingId, sequence = sequence, offenderNo = offenderNo).copy(
              status = CodeDescription(code = "RECEP_REM", description = "On remand"),
              createdBy = "USER1",
              createdAt = LocalDateTime.parse("2026-01-01T10:00:00"),
              updatedBy = "USER2",
              updatedAt = LocalDateTime.parse("2026-01-02T10:00:00"),
              comment = "updated comment",
            ),
          )
          dpsApiMock.stubUpdateImprisonmentStatus(dpsImprisonmentStatusId)

          legalStatusOffenderEventsQueue.sendMessage(
            imprisonmentStatusEvent(
              eventType = "OFFENDER_IMPRISON-STATUSES_UPDATED",
              bookingId = bookingId,
              offenderNo = offenderNo,
              imprisonmentStatusSeq = sequence,
            ),
          ).also { waitForAnyProcessingToComplete() }
        }

        @Test
        fun `will retrieve the NOMIS imprisonment status`() {
          nomisApi.verify(getRequestedFor(urlPathEqualTo("/prisoners/booking-id/$bookingId/imprisonment-statuses/$sequence")))
        }

        @Test
        fun `will update the imprisonment status in DPS`() {
          val request: SyncUpdateImprisonmentStatusRequest = getRequestBody(putRequestedFor(urlPathEqualTo("/sync/imprisonment-status/$dpsImprisonmentStatusId")))
          with(request) {
            assertThat(prisonNumber).isEqualTo(offenderNo)
            assertThat(prisonId).isEqualTo("MDI")
            assertThat(status).isEqualTo("RECEP_REM")
            assertThat(createdBy).isEqualTo("USER1")
            assertThat(createdAt).isEqualTo(LocalDateTime.parse("2026-01-01T10:00:00"))
            assertThat(updatedBy).isEqualTo("USER2")
            assertThat(updatedAt).isEqualTo(LocalDateTime.parse("2026-01-02T10:00:00"))
            assertThat(comment).isEqualTo("updated comment")
          }
        }

        @Test
        fun `will track telemetry`() {
          verify(telemetryClient).trackEvent(
            eq("legalstatus-synchronisation-updated-success"),
            check {
              assertThat(it["bookingId"]).isEqualTo(bookingId.toString())
              assertThat(it["offenderNo"]).isEqualTo(offenderNo)
              assertThat(it["nomisSequence"]).isEqualTo(sequence.toString())
              assertThat(it["dpsImprisonmentStatusId"]).isEqualTo(dpsImprisonmentStatusId.toString())
            },
            isNull(),
          )
        }
      }
    }
  }

  @Nested
  @DisplayName("OFFENDER_IMPRISON-STATUSES_DELETED")
  inner class ImprisonmentStatusDeleted {

    @Nested
    inner class MappingDoesNotExist {
      @BeforeEach
      fun setUp() {
        mappingApiMock.stubGetByNomisId(nomisBookingId = bookingId, nomisSequenceNumber = sequence.toInt(), status = NOT_FOUND)
        legalStatusOffenderEventsQueue.sendMessage(
          imprisonmentStatusEvent(
            eventType = "OFFENDER_IMPRISON-STATUSES_DELETED",
            bookingId = bookingId,
            offenderNo = offenderNo,
            imprisonmentStatusSeq = sequence,
          ),
        ).also { waitForAnyProcessingToComplete() }
      }

      @Test
      fun `will track telemetry`() {
        verify(telemetryClient).trackEvent(
          eq("legalstatus-synchronisation-deleted-ignored"),
          check {
            assertThat(it["bookingId"]).isEqualTo(bookingId.toString())
            assertThat(it["offenderNo"]).isEqualTo(offenderNo)
            assertThat(it["nomisSequence"]).isEqualTo(sequence.toString())
          },
          isNull(),
        )
      }

      @Test
      fun `will not delete from DPS or the mapping`() {
        dpsApiMock.verify(0, deleteRequestedFor(anyUrl()))
        mappingApiMock.verify(0, deleteRequestedFor(anyUrl()))
      }
    }

    @Nested
    inner class MappingExists {
      @BeforeEach
      fun setUp() {
        mappingApiMock.stubGetByNomisId(
          nomisBookingId = bookingId,
          nomisSequenceNumber = sequence.toInt(),
          mapping = imprisonmentStatusMapping(
            nomisBookingId = bookingId,
            nomisSequenceNumber = sequence.toInt(),
            dpsId = dpsImprisonmentStatusId,
          ),
        )
        dpsApiMock.stubDeleteImprisonmentStatus(dpsImprisonmentStatusId)
        mappingApiMock.stubDeleteByNomisId(nomisBookingId = bookingId, nomisSequenceNumber = sequence.toInt())

        legalStatusOffenderEventsQueue.sendMessage(
          imprisonmentStatusEvent(
            eventType = "OFFENDER_IMPRISON-STATUSES_DELETED",
            bookingId = bookingId,
            offenderNo = offenderNo,
            imprisonmentStatusSeq = sequence,
          ),
        ).also { waitForAnyProcessingToComplete() }
      }

      @Test
      fun `will delete the imprisonment status in DPS`() {
        dpsApiMock.verify(deleteRequestedFor(urlPathEqualTo("/sync/imprisonment-status/$dpsImprisonmentStatusId")))
      }

      @Test
      fun `will attempt to delete the mapping`() {
        mappingApiMock.verify(1, deleteRequestedFor(urlPathEqualTo("/mapping/legal-status/nomis-booking-id/$bookingId/nomis-sequence/$sequence")))
      }

      @Test
      fun `will track telemetry`() {
        verify(telemetryClient).trackEvent(
          eq("legalstatus-synchronisation-deleted-success"),
          check {
            assertThat(it["bookingId"]).isEqualTo(bookingId.toString())
            assertThat(it["offenderNo"]).isEqualTo(offenderNo)
            assertThat(it["nomisSequence"]).isEqualTo(sequence.toString())
            assertThat(it["dpsImprisonmentStatusId"]).isEqualTo(dpsImprisonmentStatusId.toString())
          },
          isNull(),
        )
      }
    }

    @Nested
    inner class WhenDeletedInDps {
      @BeforeEach
      fun setUp() {
        mappingApiMock.stubGetByNomisId(
          nomisBookingId = bookingId,
          nomisSequenceNumber = sequence.toInt(),
          mapping = imprisonmentStatusMapping(
            nomisBookingId = bookingId,
            nomisSequenceNumber = sequence.toInt(),
            dpsId = dpsImprisonmentStatusId,
          ),
        )
        dpsApiMock.stubDeleteImprisonmentStatus(dpsImprisonmentStatusId)
        mappingApiMock.stubDeleteByNomisId(nomisBookingId = bookingId, nomisSequenceNumber = sequence.toInt())

        legalStatusOffenderEventsQueue.sendMessage(
          imprisonmentStatusEvent(
            eventType = "OFFENDER_IMPRISON-STATUSES_DELETED",
            bookingId = bookingId,
            offenderNo = offenderNo,
            imprisonmentStatusSeq = sequence,
            auditModuleName = "DPS_SYNCHRONISATION",
          ),
        ).also { waitForAnyProcessingToComplete() }
      }

      @Test
      fun `will delete the imprisonment status in DPS`() {
        dpsApiMock.verify(deleteRequestedFor(urlPathEqualTo("/sync/imprisonment-status/$dpsImprisonmentStatusId")))
      }

      @Test
      fun `will attempt to delete the mapping`() {
        mappingApiMock.verify(1, deleteRequestedFor(urlPathEqualTo("/mapping/legal-status/nomis-booking-id/$bookingId/nomis-sequence/$sequence")))
      }

      @Test
      fun `will track telemetry`() {
        verify(telemetryClient).trackEvent(
          eq("legalstatus-synchronisation-deleted-success"),
          check {
            assertThat(it["bookingId"]).isEqualTo(bookingId.toString())
            assertThat(it["offenderNo"]).isEqualTo(offenderNo)
            assertThat(it["nomisSequence"]).isEqualTo(sequence.toString())
            assertThat(it["dpsImprisonmentStatusId"]).isEqualTo(dpsImprisonmentStatusId.toString())
          },
          isNull(),
        )
      }
    }

    @Nested
    inner class MappingDeleteFails {
      @BeforeEach
      fun setUp() {
        mappingApiMock.stubGetByNomisId(
          nomisBookingId = bookingId,
          nomisSequenceNumber = sequence.toInt(),
          mapping = imprisonmentStatusMapping(
            nomisBookingId = bookingId,
            nomisSequenceNumber = sequence.toInt(),
            dpsId = dpsImprisonmentStatusId,
          ),
        )
        dpsApiMock.stubDeleteImprisonmentStatus(dpsImprisonmentStatusId)
        mappingApiMock.stubDeleteByNomisId(nomisBookingId = bookingId, nomisSequenceNumber = sequence.toInt(), status = INTERNAL_SERVER_ERROR)

        legalStatusOffenderEventsQueue.sendMessage(
          imprisonmentStatusEvent(
            eventType = "OFFENDER_IMPRISON-STATUSES_DELETED",
            bookingId = bookingId,
            offenderNo = offenderNo,
            imprisonmentStatusSeq = sequence,
          ),
        ).also { waitForAnyProcessingToComplete("legalstatus-synchronisation-deleted-success") }
      }

      @Test
      fun `will delete the imprisonment status in DPS`() {
        dpsApiMock.verify(deleteRequestedFor(urlPathEqualTo("/sync/imprisonment-status/$dpsImprisonmentStatusId")))
      }

      @Test
      fun `will attempt to delete the mapping`() {
        mappingApiMock.verify(1, deleteRequestedFor(urlPathEqualTo("/mapping/legal-status/nomis-booking-id/$bookingId/nomis-sequence/$sequence")))
      }

      @Test
      fun `will track telemetry for the mapping delete failure`() {
        verify(telemetryClient).trackEvent(
          eq("legalstatus-synchronisation-mapping-deleted-failed"),
          check {
            assertThat(it["bookingId"]).isEqualTo(bookingId.toString())
            assertThat(it["nomisSequence"]).isEqualTo(sequence.toString())
            assertThat(it["dpsImprisonmentStatusId"]).isEqualTo(dpsImprisonmentStatusId.toString())
          },
          isNull(),
        )
      }

      @Test
      fun `will not put the message on the dead letter queue`() {
        assertThat(dlqClient.countAllMessagesOnQueue(dlqUrl).get()).isEqualTo(0)
      }

      @Test
      fun `will track telemetry`() {
        verify(telemetryClient).trackEvent(
          eq("legalstatus-synchronisation-deleted-success"),
          check {
            assertThat(it["bookingId"]).isEqualTo(bookingId.toString())
            assertThat(it["offenderNo"]).isEqualTo(offenderNo)
            assertThat(it["nomisSequence"]).isEqualTo(sequence.toString())
            assertThat(it["dpsImprisonmentStatusId"]).isEqualTo(dpsImprisonmentStatusId.toString())
          },
          isNull(),
        )
      }
    }
  }

  @Nested
  @DisplayName("prison-offender-events.prisoner.merged")
  inner class PrisonerMerged {
    private val removedOffenderNo = "A1000KT"
    private val nomisSequence = 1L

    @BeforeEach
    fun setUp() {
      dpsApiMock.stubMigrateImprisonmentStatuses(
        removedOffenderNo,
        SyncMigrationBulkCreateImprisonmentStatusesResponse(createdImprisonmentStatusIds = emptyList()),
      )
      nomisApiMock.stubGetImprisonmentStatuses(
        offenderNo = offenderNo,
        response = listOf(
          imprisonmentStatusResponse(
            bookingId = bookingId,
            sequence = nomisSequence,
            offenderNo = offenderNo,
          ),
        ),
      )
    }

    private fun stubDpsCreateForRetainedPrisoner() = dpsApiMock.stubMigrateImprisonmentStatuses(
      offenderNo,
      syncMigrationBulkCreateImprisonmentStatusesResponse(
        nomisBookingId = bookingId,
        nomisSequenceNumber = nomisSequence,
        dpsId = dpsImprisonmentStatusId,
      ),
    )

    private fun sendMergeEvent() = legalStatusOffenderEventsQueue.sendMessage(
      mergeDomainEvent(bookingId = bookingId, offenderNo = offenderNo, removedOffenderNo = removedOffenderNo),
    )

    @Nested
    inner class HappyPath {
      @BeforeEach
      fun setUp() {
        stubDpsCreateForRetainedPrisoner()
        mappingApiMock.stubCreateMappings()

        sendMergeEvent().also { waitForAnyProcessingToComplete("legalstatus-synchronisation-merge-success") }
      }

      @Test
      fun `will remove all imprisonment statuses in DPS for the removed prisoner`() {
        dpsApiMock.verify(
          postRequestedFor(urlPathEqualTo("/sync/migration/$removedOffenderNo"))
            .withRequestBodyJsonPath("imprisonmentStatuses.size()", "0"),
        )
      }

      @Test
      fun `will only retrieve the NOMIS imprisonment statuses for the retained prisoner`() {
        nomisApi.verify(getRequestedFor(urlPathEqualTo("/prisoners/$offenderNo/imprisonment-statuses")))
        nomisApi.verify(0, getRequestedFor(urlPathEqualTo("/prisoners/$removedOffenderNo/imprisonment-statuses")))
      }

      @Test
      fun `will send the retained prisoner's imprisonment statuses to DPS`() {
        val request: SyncMigrationCreateImprisonmentStatusesRequest =
          getRequestBody(postRequestedFor(urlPathEqualTo("/sync/migration/$offenderNo")))
        with(request.imprisonmentStatuses.single()) {
          assertThat(nomisBookingId).isEqualTo(bookingId)
          assertThat(nomisSequenceNumber).isEqualTo(nomisSequence)
          assertThat(prisonNumber).isEqualTo(offenderNo)
          assertThat(status).isEqualTo("SENT")
        }
      }

      @Test
      fun `will create the mappings`() {
        mappingApiMock.verify(
          postRequestedFor(urlPathEqualTo("/mapping/legal-status/batch"))
            .withRequestBodyJsonPath("$[0].dpsId", dpsImprisonmentStatusId.toString())
            .withRequestBodyJsonPath("$[0].nomisBookingId", bookingId)
            .withRequestBodyJsonPath("$[0].nomisSequenceNumber", nomisSequence)
            .withRequestBodyJsonPath("$[0].mappingType", "NOMIS_CREATED"),
        )
      }

      @Test
      fun `will track telemetry`() {
        verify(telemetryClient).trackEvent(
          eq("legalstatus-synchronisation-merge-success"),
          check {
            assertThat(it["offenderNo"]).isEqualTo(offenderNo)
            assertThat(it["removedOffenderNo"]).isEqualTo(removedOffenderNo)
            assertThat(it["bookingId"]).isEqualTo(bookingId.toString())
            assertThat(it["imprisonmentStatusCount"]).isEqualTo("1")
          },
          isNull(),
        )
      }
    }

    @Nested
    inner class DpsFailure {
      @BeforeEach
      fun setUp() {
        dpsApiMock.stubMigrateImprisonmentStatuses(offenderNo, status = 500)

        sendMergeEvent()
        await untilCallTo { dlqClient.countAllMessagesOnQueue(dlqUrl).get() } matches { it == 1 }
      }

      @Test
      fun `will track telemetry for the failure`() {
        verify(telemetryClient, atLeastOnce()).trackEvent(
          eq("legalstatus-synchronisation-merge-error"),
          check {
            assertThat(it["offenderNo"]).isEqualTo(offenderNo)
            assertThat(it["removedOffenderNo"]).isEqualTo(removedOffenderNo)
            assertThat(it["error"]).startsWith("500 Internal Server Error")
          },
          isNull(),
        )
      }

      @Test
      fun `will not create any mappings`() {
        mappingApiMock.verify(0, postRequestedFor(anyUrl()))
      }
    }

    @Nested
    inner class MappingFailures {
      @BeforeEach
      fun setUp() {
        stubDpsCreateForRetainedPrisoner()
      }

      @Nested
      inner class FailureAndRecovery {
        @BeforeEach
        fun setUp() {
          mappingApiMock.stubCreateMappingsFailureFollowedBySuccess()

          sendMergeEvent().also { waitForAnyProcessingToComplete("legalstatus-synchronisation-merge-success") }
        }

        @Test
        fun `will repeat the whole merge including the DPS calls`() {
          dpsApiMock.verify(2, postRequestedFor(urlPathEqualTo("/sync/migration/$removedOffenderNo")))
          dpsApiMock.verify(2, postRequestedFor(urlPathEqualTo("/sync/migration/$offenderNo")))
        }

        @Test
        fun `will eventually create the mappings`() {
          mappingApiMock.verify(2, postRequestedFor(urlPathEqualTo("/mapping/legal-status/batch")))
        }

        @Test
        fun `will track telemetry for the failure and the success`() {
          verify(telemetryClient).trackEvent(
            eq("legalstatus-synchronisation-merge-error"),
            check {
              assertThat(it["offenderNo"]).isEqualTo(offenderNo)
              assertThat(it["removedOffenderNo"]).isEqualTo(removedOffenderNo)
            },
            isNull(),
          )
          verify(telemetryClient).trackEvent(
            eq("legalstatus-synchronisation-merge-success"),
            check {
              assertThat(it["offenderNo"]).isEqualTo(offenderNo)
              assertThat(it["removedOffenderNo"]).isEqualTo(removedOffenderNo)
              assertThat(it["imprisonmentStatusCount"]).isEqualTo("1")
            },
            isNull(),
          )
        }
      }

      @Nested
      inner class DuplicateDetected {
        @BeforeEach
        fun setUp() {
          mappingApiMock.stubCreateMappingsConflict(
            DuplicateMappingErrorResponse(
              moreInfo = DuplicateErrorContentObject(
                duplicate = imprisonmentStatusMapping(
                  nomisBookingId = bookingId,
                  nomisSequenceNumber = nomisSequence.toInt(),
                  dpsId = dpsImprisonmentStatusId,
                ),
                existing = imprisonmentStatusMapping(
                  nomisBookingId = bookingId,
                  nomisSequenceNumber = nomisSequence.toInt(),
                  dpsId = UUID.fromString("00000000-0000-0000-0000-000000000001"),
                ),
              ),
              errorCode = 1409,
              status = DuplicateMappingErrorResponse.Status._409_CONFLICT,
              userMessage = "Duplicate mapping",
            ),
          )

          sendMergeEvent().also { waitForAnyProcessingToComplete("legalstatus-synchronisation-merge-success") }
        }

        @Test
        fun `will update DPS only once`() {
          dpsApiMock.verify(1, postRequestedFor(urlPathEqualTo("/sync/migration/$offenderNo")))
        }

        @Test
        fun `will not retry the mappings`() {
          mappingApiMock.verify(1, postRequestedFor(urlPathEqualTo("/mapping/legal-status/batch")))
        }

        @Test
        fun `will track duplicate telemetry`() {
          verify(telemetryClient).trackEvent(
            eq("from-nomis-sync-legalstatus-duplicate"),
            check {
              assertThat(it["duplicateNomisBookingId"]).isEqualTo(bookingId.toString())
              assertThat(it["duplicateNomisSequenceNumber"]).isEqualTo(nomisSequence.toString())
              assertThat(it["duplicateDpsImprisonmentStatusId"]).isEqualTo(dpsImprisonmentStatusId.toString())
              assertThat(it["existingDpsImprisonmentStatusId"]).isEqualTo("00000000-0000-0000-0000-000000000001")
            },
            isNull(),
          )
        }
      }
    }
  }

  @Nested
  @DisplayName("prison-offender-events.prisoner.booking.moved")
  inner class PrisonerBookingMoved {
    private val movedFromOffenderNo = "A1000KT"
    private val movedToOffenderNo = offenderNo
    private val remainingBookingId = 99999L
    private val nomisSequence = 1L
    private val movedFromDpsImprisonmentStatusId: UUID = UUID.fromString("00000000-0000-0000-0000-000000000002")

    @BeforeEach
    fun setUp() {
      nomisApiMock.stubGetImprisonmentStatuses(
        offenderNo = movedFromOffenderNo,
        response = listOf(
          imprisonmentStatusResponse(bookingId = remainingBookingId, sequence = nomisSequence, offenderNo = movedFromOffenderNo),
        ),
      )
      nomisApiMock.stubGetImprisonmentStatuses(
        offenderNo = movedToOffenderNo,
        response = listOf(
          imprisonmentStatusResponse(bookingId = bookingId, sequence = nomisSequence, offenderNo = movedToOffenderNo),
        ),
      )
    }

    private fun stubDpsCreateForBothPrisoners() {
      dpsApiMock.stubMigrateImprisonmentStatuses(
        movedFromOffenderNo,
        syncMigrationBulkCreateImprisonmentStatusesResponse(
          nomisBookingId = remainingBookingId,
          nomisSequenceNumber = nomisSequence,
          dpsId = movedFromDpsImprisonmentStatusId,
        ),
      )
      dpsApiMock.stubMigrateImprisonmentStatuses(
        movedToOffenderNo,
        syncMigrationBulkCreateImprisonmentStatusesResponse(
          nomisBookingId = bookingId,
          nomisSequenceNumber = nomisSequence,
          dpsId = dpsImprisonmentStatusId,
        ),
      )
    }

    private fun sendBookingMovedEvent() = legalStatusOffenderEventsQueue.sendMessage(
      bookingMovedDomainEvent(bookingId = bookingId, movedToNomsNumber = movedToOffenderNo, movedFromNomsNumber = movedFromOffenderNo),
    )

    @Nested
    inner class HappyPath {
      @BeforeEach
      fun setUp() {
        stubDpsCreateForBothPrisoners()
        mappingApiMock.stubCreateMappings()

        sendBookingMovedEvent().also { waitForAnyProcessingToComplete("legalstatus-synchronisation-booking-moved-success") }
      }

      @Test
      fun `will retrieve the NOMIS imprisonment statuses for both prisoners`() {
        nomisApi.verify(getRequestedFor(urlPathEqualTo("/prisoners/$movedFromOffenderNo/imprisonment-statuses")))
        nomisApi.verify(getRequestedFor(urlPathEqualTo("/prisoners/$movedToOffenderNo/imprisonment-statuses")))
      }

      @Test
      fun `will send the moved from prisoner's remaining imprisonment statuses to DPS`() {
        val request: SyncMigrationCreateImprisonmentStatusesRequest =
          getRequestBody(postRequestedFor(urlPathEqualTo("/sync/migration/$movedFromOffenderNo")))
        with(request.imprisonmentStatuses.single()) {
          assertThat(nomisBookingId).isEqualTo(remainingBookingId)
          assertThat(nomisSequenceNumber).isEqualTo(nomisSequence)
          assertThat(prisonNumber).isEqualTo(movedFromOffenderNo)
        }
      }

      @Test
      fun `will send the moved to prisoner's imprisonment statuses to DPS`() {
        val request: SyncMigrationCreateImprisonmentStatusesRequest =
          getRequestBody(postRequestedFor(urlPathEqualTo("/sync/migration/$movedToOffenderNo")))
        with(request.imprisonmentStatuses.single()) {
          assertThat(nomisBookingId).isEqualTo(bookingId)
          assertThat(nomisSequenceNumber).isEqualTo(nomisSequence)
          assertThat(prisonNumber).isEqualTo(movedToOffenderNo)
        }
      }

      @Test
      fun `will create the mappings for both prisoners`() {
        mappingApiMock.verify(
          postRequestedFor(urlPathEqualTo("/mapping/legal-status/batch"))
            .withRequestBodyJsonPath("$[0].dpsId", movedFromDpsImprisonmentStatusId.toString())
            .withRequestBodyJsonPath("$[0].nomisBookingId", remainingBookingId)
            .withRequestBodyJsonPath("$[0].mappingType", "NOMIS_CREATED"),
        )
        mappingApiMock.verify(
          postRequestedFor(urlPathEqualTo("/mapping/legal-status/batch"))
            .withRequestBodyJsonPath("$[0].dpsId", dpsImprisonmentStatusId.toString())
            .withRequestBodyJsonPath("$[0].nomisBookingId", bookingId)
            .withRequestBodyJsonPath("$[0].mappingType", "NOMIS_CREATED"),
        )
      }

      @Test
      fun `will track telemetry`() {
        verify(telemetryClient).trackEvent(
          eq("legalstatus-synchronisation-booking-moved-success"),
          check {
            assertThat(it["bookingId"]).isEqualTo(bookingId.toString())
            assertThat(it["movedFromOffenderNo"]).isEqualTo(movedFromOffenderNo)
            assertThat(it["movedToOffenderNo"]).isEqualTo(movedToOffenderNo)
            assertThat(it["movedFromImprisonmentStatusCount"]).isEqualTo("1")
            assertThat(it["movedToImprisonmentStatusCount"]).isEqualTo("1")
          },
          isNull(),
        )
      }
    }

    @Nested
    inner class DpsFailure {
      @BeforeEach
      fun setUp() {
        dpsApiMock.stubMigrateImprisonmentStatuses(movedFromOffenderNo, status = 500)

        sendBookingMovedEvent()
        await untilCallTo { dlqClient.countAllMessagesOnQueue(dlqUrl).get() } matches { it == 1 }
      }

      @Test
      fun `will track telemetry for the failure`() {
        verify(telemetryClient, atLeastOnce()).trackEvent(
          eq("legalstatus-synchronisation-booking-moved-error"),
          check {
            assertThat(it["movedFromOffenderNo"]).isEqualTo(movedFromOffenderNo)
            assertThat(it["movedToOffenderNo"]).isEqualTo(movedToOffenderNo)
            assertThat(it["error"]).startsWith("500 Internal Server Error")
          },
          isNull(),
        )
      }

      @Test
      fun `will not create any mappings`() {
        mappingApiMock.verify(0, postRequestedFor(anyUrl()))
      }
    }

    @Nested
    inner class MappingFailures {
      @BeforeEach
      fun setUp() {
        stubDpsCreateForBothPrisoners()
      }

      @Nested
      inner class FailureAndRecovery {
        @BeforeEach
        fun setUp() {
          mappingApiMock.stubCreateMappingsFailureForDpsIdFollowedBySuccess(dpsImprisonmentStatusId)

          sendBookingMovedEvent().also { waitForAnyProcessingToComplete("legalstatus-synchronisation-booking-moved-success") }
        }

        @Test
        fun `will repeat the whole booking moved sync including the DPS calls`() {
          dpsApiMock.verify(2, postRequestedFor(urlPathEqualTo("/sync/migration/$movedFromOffenderNo")))
          dpsApiMock.verify(2, postRequestedFor(urlPathEqualTo("/sync/migration/$movedToOffenderNo")))
        }

        @Test
        fun `will eventually create the mappings`() {
          mappingApiMock.verify(4, postRequestedFor(urlPathEqualTo("/mapping/legal-status/batch")))
        }

        @Test
        fun `will track telemetry for the failure and the success`() {
          verify(telemetryClient).trackEvent(
            eq("legalstatus-synchronisation-booking-moved-error"),
            check {
              assertThat(it["movedFromOffenderNo"]).isEqualTo(movedFromOffenderNo)
              assertThat(it["movedToOffenderNo"]).isEqualTo(movedToOffenderNo)
            },
            isNull(),
          )
          verify(telemetryClient).trackEvent(
            eq("legalstatus-synchronisation-booking-moved-success"),
            check {
              assertThat(it["movedFromImprisonmentStatusCount"]).isEqualTo("1")
              assertThat(it["movedToImprisonmentStatusCount"]).isEqualTo("1")
            },
            isNull(),
          )
        }
      }

      @Nested
      inner class DuplicateDetected {
        @BeforeEach
        fun setUp() {
          mappingApiMock.stubCreateMappingsConflict(
            DuplicateMappingErrorResponse(
              moreInfo = DuplicateErrorContentObject(
                duplicate = imprisonmentStatusMapping(
                  nomisBookingId = bookingId,
                  nomisSequenceNumber = nomisSequence.toInt(),
                  dpsId = dpsImprisonmentStatusId,
                ),
                existing = imprisonmentStatusMapping(
                  nomisBookingId = bookingId,
                  nomisSequenceNumber = nomisSequence.toInt(),
                  dpsId = UUID.fromString("00000000-0000-0000-0000-000000000001"),
                ),
              ),
              errorCode = 1409,
              status = DuplicateMappingErrorResponse.Status._409_CONFLICT,
              userMessage = "Duplicate mapping",
            ),
          )

          sendBookingMovedEvent().also { waitForAnyProcessingToComplete("legalstatus-synchronisation-booking-moved-success") }
        }

        @Test
        fun `will update DPS only once for each prisoner`() {
          dpsApiMock.verify(1, postRequestedFor(urlPathEqualTo("/sync/migration/$movedFromOffenderNo")))
          dpsApiMock.verify(1, postRequestedFor(urlPathEqualTo("/sync/migration/$movedToOffenderNo")))
        }

        @Test
        fun `will not retry the mappings`() {
          mappingApiMock.verify(2, postRequestedFor(urlPathEqualTo("/mapping/legal-status/batch")))
        }

        @Test
        fun `will track duplicate telemetry`() {
          verify(telemetryClient, atLeastOnce()).trackEvent(
            eq("from-nomis-sync-legalstatus-duplicate"),
            check {
              assertThat(it["duplicateNomisBookingId"]).isEqualTo(bookingId.toString())
              assertThat(it["existingDpsImprisonmentStatusId"]).isEqualTo("00000000-0000-0000-0000-000000000001")
            },
            isNull(),
          )
        }
      }
    }
  }

  @Nested
  @DisplayName("BOOKING-DELETED")
  inner class BookingDeleted {
    private val remainingBookingId = 99999L
    private val nomisSequence = 1L

    @BeforeEach
    fun setUp() {
      nomisApiMock.stubGetImprisonmentStatuses(
        offenderNo = offenderNo,
        response = listOf(
          imprisonmentStatusResponse(bookingId = remainingBookingId, sequence = nomisSequence, offenderNo = offenderNo),
        ),
      )
    }

    private fun stubDpsCreate() = dpsApiMock.stubMigrateImprisonmentStatuses(
      offenderNo,
      syncMigrationBulkCreateImprisonmentStatusesResponse(
        nomisBookingId = remainingBookingId,
        nomisSequenceNumber = nomisSequence,
        dpsId = dpsImprisonmentStatusId,
      ),
    )

    private fun sendBookingDeletedEvent() = legalStatusOffenderEventsQueue.sendMessage(
      bookingDeletedEvent(bookingId = bookingId, offenderNo = offenderNo),
    )

    @Nested
    inner class HappyPath {
      @BeforeEach
      fun setUp() {
        stubDpsCreate()
        mappingApiMock.stubCreateMappings()

        sendBookingDeletedEvent().also { waitForAnyProcessingToComplete("legalstatus-synchronisation-booking-deleted-success") }
      }

      @Test
      fun `will retrieve the NOMIS imprisonment statuses for the prisoner`() {
        nomisApi.verify(getRequestedFor(urlPathEqualTo("/prisoners/$offenderNo/imprisonment-statuses")))
      }

      @Test
      fun `will send the prisoner's remaining imprisonment statuses to DPS once`() {
        dpsApiMock.verify(1, postRequestedFor(urlPathEqualTo("/sync/migration/$offenderNo")))
        val request: SyncMigrationCreateImprisonmentStatusesRequest =
          getRequestBody(postRequestedFor(urlPathEqualTo("/sync/migration/$offenderNo")))
        with(request.imprisonmentStatuses.single()) {
          assertThat(nomisBookingId).isEqualTo(remainingBookingId)
          assertThat(nomisSequenceNumber).isEqualTo(nomisSequence)
          assertThat(prisonNumber).isEqualTo(offenderNo)
        }
      }

      @Test
      fun `will create the mappings`() {
        mappingApiMock.verify(
          postRequestedFor(urlPathEqualTo("/mapping/legal-status/batch"))
            .withRequestBodyJsonPath("$[0].dpsId", dpsImprisonmentStatusId.toString())
            .withRequestBodyJsonPath("$[0].nomisBookingId", remainingBookingId)
            .withRequestBodyJsonPath("$[0].nomisSequenceNumber", nomisSequence)
            .withRequestBodyJsonPath("$[0].mappingType", "NOMIS_CREATED"),
        )
      }

      @Test
      fun `will track telemetry`() {
        verify(telemetryClient).trackEvent(
          eq("legalstatus-synchronisation-booking-deleted-success"),
          check {
            assertThat(it["offenderNo"]).isEqualTo(offenderNo)
            assertThat(it["bookingId"]).isEqualTo(bookingId.toString())
            assertThat(it["imprisonmentStatusCount"]).isEqualTo("1")
          },
          isNull(),
        )
      }
    }

    @Nested
    inner class NoRemainingImprisonmentStatuses {
      @BeforeEach
      fun setUp() {
        nomisApiMock.stubGetImprisonmentStatuses(offenderNo = offenderNo, response = emptyList())
        dpsApiMock.stubMigrateImprisonmentStatuses(
          offenderNo,
          SyncMigrationBulkCreateImprisonmentStatusesResponse(createdImprisonmentStatusIds = emptyList()),
        )
        mappingApiMock.stubCreateMappings()

        sendBookingDeletedEvent().also { waitForAnyProcessingToComplete("legalstatus-synchronisation-booking-deleted-success") }
      }

      @Test
      fun `will send an empty list to DPS to remove all imprisonment statuses`() {
        dpsApiMock.verify(
          postRequestedFor(urlPathEqualTo("/sync/migration/$offenderNo"))
            .withRequestBodyJsonPath("imprisonmentStatuses.size()", "0"),
        )
      }

      @Test
      fun `will track telemetry`() {
        verify(telemetryClient).trackEvent(
          eq("legalstatus-synchronisation-booking-deleted-success"),
          check {
            assertThat(it["offenderNo"]).isEqualTo(offenderNo)
            assertThat(it["imprisonmentStatusCount"]).isEqualTo("0")
          },
          isNull(),
        )
      }
    }

    @Nested
    inner class DpsFailure {
      @BeforeEach
      fun setUp() {
        dpsApiMock.stubMigrateImprisonmentStatuses(offenderNo, status = 500)

        sendBookingDeletedEvent()
        await untilCallTo { dlqClient.countAllMessagesOnQueue(dlqUrl).get() } matches { it == 1 }
      }

      @Test
      fun `will track telemetry for the failure`() {
        verify(telemetryClient, atLeastOnce()).trackEvent(
          eq("legalstatus-synchronisation-booking-deleted-error"),
          check {
            assertThat(it["offenderNo"]).isEqualTo(offenderNo)
            assertThat(it["error"]).startsWith("500 Internal Server Error")
          },
          isNull(),
        )
      }

      @Test
      fun `will not create any mappings`() {
        mappingApiMock.verify(0, postRequestedFor(anyUrl()))
      }
    }

    @Nested
    inner class MappingFailures {
      @BeforeEach
      fun setUp() {
        stubDpsCreate()
      }

      @Nested
      inner class FailureAndRecovery {
        @BeforeEach
        fun setUp() {
          mappingApiMock.stubCreateMappingsFailureFollowedBySuccess()

          sendBookingDeletedEvent().also { waitForAnyProcessingToComplete("legalstatus-synchronisation-booking-deleted-success") }
        }

        @Test
        fun `will repeat the whole sync including the DPS call`() {
          dpsApiMock.verify(2, postRequestedFor(urlPathEqualTo("/sync/migration/$offenderNo")))
        }

        @Test
        fun `will eventually create the mappings`() {
          mappingApiMock.verify(2, postRequestedFor(urlPathEqualTo("/mapping/legal-status/batch")))
        }

        @Test
        fun `will track telemetry for the failure and the success`() {
          verify(telemetryClient).trackEvent(
            eq("legalstatus-synchronisation-booking-deleted-error"),
            check { assertThat(it["offenderNo"]).isEqualTo(offenderNo) },
            isNull(),
          )
          verify(telemetryClient).trackEvent(
            eq("legalstatus-synchronisation-booking-deleted-success"),
            check {
              assertThat(it["offenderNo"]).isEqualTo(offenderNo)
              assertThat(it["imprisonmentStatusCount"]).isEqualTo("1")
            },
            isNull(),
          )
        }
      }

      @Nested
      inner class DuplicateDetected {
        @BeforeEach
        fun setUp() {
          mappingApiMock.stubCreateMappingsConflict(
            DuplicateMappingErrorResponse(
              moreInfo = DuplicateErrorContentObject(
                duplicate = imprisonmentStatusMapping(
                  nomisBookingId = remainingBookingId,
                  nomisSequenceNumber = nomisSequence.toInt(),
                  dpsId = dpsImprisonmentStatusId,
                ),
                existing = imprisonmentStatusMapping(
                  nomisBookingId = remainingBookingId,
                  nomisSequenceNumber = nomisSequence.toInt(),
                  dpsId = UUID.fromString("00000000-0000-0000-0000-000000000001"),
                ),
              ),
              errorCode = 1409,
              status = DuplicateMappingErrorResponse.Status._409_CONFLICT,
              userMessage = "Duplicate mapping",
            ),
          )

          sendBookingDeletedEvent().also { waitForAnyProcessingToComplete("legalstatus-synchronisation-booking-deleted-success") }
        }

        @Test
        fun `will update DPS only once`() {
          dpsApiMock.verify(1, postRequestedFor(urlPathEqualTo("/sync/migration/$offenderNo")))
        }

        @Test
        fun `will not retry the mappings`() {
          mappingApiMock.verify(1, postRequestedFor(urlPathEqualTo("/mapping/legal-status/batch")))
        }

        @Test
        fun `will track duplicate telemetry`() {
          verify(telemetryClient).trackEvent(
            eq("from-nomis-sync-legalstatus-duplicate"),
            check {
              assertThat(it["duplicateNomisBookingId"]).isEqualTo(remainingBookingId.toString())
              assertThat(it["duplicateDpsImprisonmentStatusId"]).isEqualTo(dpsImprisonmentStatusId.toString())
              assertThat(it["existingDpsImprisonmentStatusId"]).isEqualTo("00000000-0000-0000-0000-000000000001")
            },
            isNull(),
          )
        }
      }
    }
  }
}

fun imprisonmentStatusEvent(
  eventType: String,
  bookingId: Long = 12345,
  offenderNo: String = "A1234BC",
  imprisonmentStatusSeq: Long = 3,
  auditModuleName: String = "OIDADMIS",
) = // language=JSON
  """{
    "MessageId": "ae06c49e-1f41-4b9f-b2f2-dcca610d02cd", "Type": "Notification", "Timestamp": "2019-10-21T14:01:18.500Z", 
    "Message": "{\"eventType\":\"$eventType\",\"eventDatetime\":\"2019-10-21T15:00:25.489964\",\"bookingId\":$bookingId,\"offenderIdDisplay\":\"$offenderNo\",\"imprisonmentStatusSeq\":$imprisonmentStatusSeq,\"auditModuleName\":\"$auditModuleName\",\"nomisEventType\":\"$eventType\" }",
    "TopicArn": "arn:aws:sns:eu-west-1:000000000000:offender_events", 
    "MessageAttributes": {
      "eventType": {"Type": "String", "Value": "$eventType"}, 
      "id": {"Type": "String", "Value": "8b07cbd9-0820-0a0f-c32f-a9429b618e0b"}, 
      "contentType": {"Type": "String", "Value": "text/plain;charset=UTF-8"}, 
      "timestamp": {"Type": "Number.java.lang.Long", "Value": "1571666478344"}
    }
}
  """.trimIndent()
