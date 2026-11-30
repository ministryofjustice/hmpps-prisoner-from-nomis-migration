package uk.gov.justice.digital.hmpps.testselection

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class SelectionTest {
  private val prefix = "uk.gov.justice.digital.hmpps.prisonerfromnomismigration"
  private val base = "src/main/kotlin/uk/gov/justice/digital/hmpps/prisonerfromnomismigration"
  private val modelList = listOf(
    ModelConfiguration(name = "alerts", packageName = "alerts", testPackageName = "alerts", url = "http://localhost"),
    ModelConfiguration(name = "casenotes", packageName = "casenotes", testPackageName = "casenotes", url = "http://localhost"),
    ModelConfiguration(name = "agency-registers", packageName = "agencyregisters", testPackageName = "agency", url = "http://localhost"),
  )
  private val models = ProjectModels(modelList, prefix)
  private val allTestSuites = suites("test", "testAgencyRegisters", "testAlerts", "testCasenotes")

  private fun plan(vararg files: String, runAll: Boolean = false) = select(paths(*files), runAll, models)

  @Test
  fun `domains are unioned and sorted with test first`() {
    val result = plan("$base/casenotes/A.kt", "$base/alerts/A.kt", "$base/health/A.kt", "$base/alerts/B.kt")

    assertThat(result.selectedTestSuites).isEqualTo(suites("test", "testAlerts", "testCasenotes"))
    assertThat(result.allTestSuites).isEqualTo(allTestSuites)
  }

  @Test
  fun `no test suites when nothing can affect the tests`() {
    assertThat(plan("README.md", "helm_deploy/values-dev.yaml").selectedTestSuites).isEmpty()
  }

  @Test
  fun `a shared file runs everything even alongside domains`() {
    assertThat(plan("$base/alerts/A.kt", "$base/service/S.kt").selectedTestSuites).isEqualTo(allTestSuites)
  }

  @Test
  fun `an unclassified file runs everything`() {
    assertThat(plan("$base/alerts/A.kt", "mystery.txt").selectedTestSuites).isEqualTo(allTestSuites)
  }

  @Test
  fun `an empty diff runs everything`() {
    assertThat(plan().selectedTestSuites).isEqualTo(allTestSuites)
  }

  @Test
  fun `run all runs everything even when files are irrelevant, and says why`() {
    val result = plan("README.md", runAll = true)

    assertThat(result.selectedTestSuites).isEqualTo(allTestSuites)
    assertThat(result.runEverythingReason).isEqualTo("run-all requested")
  }
}
