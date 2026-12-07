package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus

import io.awspring.cloud.sqs.annotation.SqsListener
import org.springframework.stereotype.Service
import software.amazon.awssdk.services.sqs.model.Message
import tools.jackson.databind.json.JsonMapper
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.listeners.MigrationMessageListener
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.service.LEGAL_STATUS_QUEUE_ID
import java.util.concurrent.CompletableFuture

@Service
class LegalStatusMigrationMessageListener(
  jsonMapper: JsonMapper,
  migrationService: LegalStatusMigrationService,
) : MigrationMessageListener(jsonMapper, migrationService) {
  @SqsListener(LEGAL_STATUS_QUEUE_ID, factory = "hmppsQueueContainerFactoryProxy")
  fun onMigrationMessage(message: String, rawMessage: Message): CompletableFuture<Void?> = onMessage(message, rawMessage)
}
