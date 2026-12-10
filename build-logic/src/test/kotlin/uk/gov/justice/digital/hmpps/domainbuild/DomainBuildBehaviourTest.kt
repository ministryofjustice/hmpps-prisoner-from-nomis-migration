package uk.gov.justice.digital.hmpps.domainbuild

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class DomainBuildBehaviourTest : FixtureProjectTest() {
  @Test
  fun `models with the same test task name fail the build`() {
    writeBuild(
      """domain(name = "agency-registers", packageName = "agency", testPackageName = "agency", url = "http://localhost")""",
      """domain(name = "agencyRegisters", packageName = "agency2", testPackageName = "agency2", url = "http://localhost")""",
    )

    assertThat(runner("selectTests").buildAndFail().output).contains("Cannot add task 'writeAgencyRegistersJson' as a task with that name already exists")
  }
}
