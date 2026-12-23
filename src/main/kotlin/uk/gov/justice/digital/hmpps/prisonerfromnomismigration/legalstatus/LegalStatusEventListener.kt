package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus

import io.awspring.cloud.sqs.annotation.SqsListener
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.readValue
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.listeners.EventFeatureSwitch
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.listeners.SQSMessage
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.listeners.SynchronisationMessageType.RETRY_SYNCHRONISATION_MAPPING
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.listeners.asCompletableFuture
import java.util.concurrent.CompletableFuture

@Service
class LegalStatusEventListener(
  private val jsonMapper: JsonMapper,
  private val eventFeatureSwitch: EventFeatureSwitch,
  private val syncService: LegalStatusSyncService,
) {

  private companion object {
    val log: Logger = LoggerFactory.getLogger(this::class.java)
  }

  @SqsListener("eventlegalstatus", factory = "hmppsQueueContainerFactoryProxy")
  fun onMessage(message: String): CompletableFuture<Void?> {
    log.debug("Received offender event message {}", message)
    val sqsMessage: SQSMessage = jsonMapper.readValue(message)
    return asCompletableFuture {
      when (sqsMessage.Type) {
        "Notification" -> {
          val eventType = sqsMessage.MessageAttributes!!.eventType.Value
          if (eventFeatureSwitch.isEnabled(eventType, "legalstatus")) {
            when (eventType) {
              "OFFENDER_IMPRISON_STATUSES-INSERTED" -> syncService.imprisonmentStatusInserted(sqsMessage.Message.fromJson())
              "OFFENDER_IMPRISON_STATUSES-UPDATED" -> syncService.imprisonmentStatusUpdated(sqsMessage.Message.fromJson())
              "OFFENDER_IMPRISON_STATUSES-DELETED" -> syncService.imprisonmentStatusDeleted(sqsMessage.Message.fromJson())
              "prison-offender-events.prisoner.merged" -> syncService.prisonerMerged(sqsMessage.Message.fromJson())
              "prison-offender-events.prisoner.booking.moved" -> syncService.prisonerBookingMoved(sqsMessage.Message.fromJson())
              "BOOKING-DELETED" -> syncService.bookingDeleted(sqsMessage.Message.fromJson())
              else -> log.info("Received a message I wasn't expecting {}", eventType)
            }
          } else {
            log.info("Feature switch is disabled for event {}", eventType)
          }
        }
        RETRY_SYNCHRONISATION_MAPPING.name -> syncService.retryCreateMapping(sqsMessage.Message.fromJson())
        else -> log.info("Received a message I wasn't expecting {}", sqsMessage.Type)
      }
    }
  }

  private inline fun <reified T> String.fromJson(): T = jsonMapper.readValue(this)
}
