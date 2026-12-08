package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus

import org.junit.jupiter.api.extension.ExtendWith
import software.amazon.awssdk.services.sqs.SqsAsyncClient
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.integration.SqsIntegrationTestBase
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.service.LEGAL_STATUS_QUEUE_ID
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.service.LEGAL_STATUS_SYNC_QUEUE_ID
import uk.gov.justice.hmpps.sqs.HmppsQueue

@ExtendWith(
  LegalStatusDpsApiExtension::class,
)
abstract class LegalStatusIntegrationTestBase : SqsIntegrationTestBase() {
  internal val legalStatusOffenderEventsQueue by lazy { hmppsQueueService.findByQueueId(LEGAL_STATUS_SYNC_QUEUE_ID) as HmppsQueue }
  internal val legalStatusMigrationQueue by lazy { hmppsQueueService.findByQueueId(LEGAL_STATUS_QUEUE_ID) as HmppsQueue }
  internal val legalStatusMigrationDlqUrl by lazy { legalStatusMigrationQueue.dlqUrl as String }
  internal val legalStatusMigrationDlqClient by lazy { legalStatusMigrationQueue.sqsDlqClient as SqsAsyncClient }

  override fun getQueues() = listOf(legalStatusOffenderEventsQueue)
}
