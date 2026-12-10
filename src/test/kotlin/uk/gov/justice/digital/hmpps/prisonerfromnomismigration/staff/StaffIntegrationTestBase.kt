package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.staff

import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.beans.factory.annotation.Autowired
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.integration.SqsIntegrationTestBase
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.persistence.repository.StaffIdBufferRepository
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.service.STAFF_QUEUE_ID
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.service.STAFF_SYNC_QUEUE_ID
import uk.gov.justice.hmpps.sqs.HmppsQueue

@ExtendWith(
  StaffDpsApiExtension::class,
)
abstract class StaffIntegrationTestBase : SqsIntegrationTestBase() {

  @Autowired
  protected lateinit var staffIdBufferRepository: StaffIdBufferRepository

  internal val staffMigrationQueue by lazy { hmppsQueueService.findByQueueId(STAFF_QUEUE_ID) as HmppsQueue }
  internal val staffOffenderEventsQueue by lazy { hmppsQueueService.findByQueueId(STAFF_SYNC_QUEUE_ID) as HmppsQueue }

  override fun getQueues(): List<HmppsQueue> = listOf(staffMigrationQueue, staffOffenderEventsQueue)

  @BeforeEach
  fun clearStaffIdBuffer() = runTest {
    staffIdBufferRepository.deleteAll()
  }
}
