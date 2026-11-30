package uk.gov.justice.digital.hmpps.testselection

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class ProjectModelsTest {
  private fun model(name: String, testPackageName: String? = null) = ModelConfiguration(name = name, packageName = name, testPackageName = testPackageName, url = "http://localhost")

  private fun allTestSuites(vararg models: ModelConfiguration) = ProjectModels(models.toList(), "prefix").allTestSuites

  @Test
  fun `test task comes first then models with a test package in alphabetical order`() {
    assertThat(allTestSuites(model("b", "b"), model("none"), model("a-b-c", "abc"))).isEqualTo(suites("test", "testABC", "testB"))
  }

  @Test
  fun `only the default test task when no model has separate tests`() {
    assertThat(allTestSuites(model("none"))).isEqualTo(suites("test"))
  }

  @Test
  fun `task name is derived from model name not test package`() {
    val allTestSuites = allTestSuites(
      model("agency-registers", "agency"),
      model("sentencing-adjustments", "sentencing"),
      model("visit-balance", "visitbalances"),
    )

    assertThat(allTestSuites).isEqualTo(suites("test", "testAgencyRegisters", "testSentencingAdjustments", "testVisitBalance"))
  }
}
