package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus

import org.junit.jupiter.api.extension.ExtendWith
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.integration.SqsIntegrationTestBase
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.service.LEGAL_STATUS_SYNC_QUEUE_ID
import uk.gov.justice.hmpps.sqs.HmppsQueue

@ExtendWith(
  LegalStatusDpsApiExtension::class,
)
abstract class LegalStatusIntegrationTestBase : SqsIntegrationTestBase() {
  internal val legalStatusOffenderEventsQueue by lazy { hmppsQueueService.findByQueueId(LEGAL_STATUS_SYNC_QUEUE_ID) as HmppsQueue }

  override fun getQueues() = listOf(legalStatusOffenderEventsQueue)
}
