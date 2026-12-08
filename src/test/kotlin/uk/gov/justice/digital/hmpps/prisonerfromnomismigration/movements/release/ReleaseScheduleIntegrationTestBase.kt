package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.movements.release

import org.junit.jupiter.api.extension.ExtendWith
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.movements.MovementsIntegrationTestBase

@ExtendWith(
  ReleaseScheduleDpsApiExtension::class,
)
abstract class ReleaseScheduleIntegrationTestBase : MovementsIntegrationTestBase()
