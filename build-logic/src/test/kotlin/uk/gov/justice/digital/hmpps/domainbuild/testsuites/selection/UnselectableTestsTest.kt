package uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import uk.gov.justice.digital.hmpps.domainbuild.FilePath
import uk.gov.justice.digital.hmpps.domainbuild.domain
import uk.gov.justice.digital.hmpps.domainbuild.modelDomain
import uk.gov.justice.digital.hmpps.domainbuild.sources
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.TestSuite
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.Impact.SelectedTestSuites
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.SelectedTestSuite.Own
import uk.gov.justice.digital.hmpps.domainbuild.toProjectTestSuites

class UnselectableTestsTest {
  private val prefix = "uk.gov.justice.digital.hmpps.prisonerfromnomismigration"
  private val test = "src/test/kotlin/uk/gov/justice/digital/hmpps/prisonerfromnomismigration"
  private val main = "src/main/kotlin/uk/gov/justice/digital/hmpps/prisonerfromnomismigration"
  private val suites = listOf(
    domain(name = "alerts", packageName = "alerts", testPackageName = "alerts", url = "http://localhost"),
    modelDomain("taps", testPackageName = "movements.taps"),
    modelDomain("court", testPackageName = "movements.court"),
  ).toProjectTestSuites(prefix)
  private val movementsSuites = SelectedTestSuites(
    "package movements has test suites below it",
    listOf(Own(TestSuite("testCourt")), Own(TestSuite("testTaps"))),
  )

  private fun testClass(packageName: String, annotation: String = "@Test") = "package $prefix.$packageName\n\nclass ATest {\n  $annotation\n  fun `a test`() {}\n}"

  private fun unselectable(vararg pathToContent: Pair<String, String>) = findUnselectableTests(sources(*pathToContent), suites)

  @Test
  fun `a test directly in a package with test suites below it runs in test, which a change to it does not select`() {
    assertThat(unselectable("$test/movements/MovementsIntTest.kt" to testClass("movements")))
      .containsExactly(UnselectableTest(FilePath("$test/movements/MovementsIntTest.kt"), TestSuite.DEFAULT, movementsSuites))
  }

  @Test
  fun `a test in a sub-package without its own test suite is unselectable`() {
    assertThat(unselectable("$test/movements/other/OtherIntTest.kt" to testClass("movements.other")))
      .containsExactly(UnselectableTest(FilePath("$test/movements/other/OtherIntTest.kt"), TestSuite.DEFAULT, movementsSuites))
  }

  @Test
  fun `the test suite running a test comes from its declared package, not its directory`() {
    val path = "$test/alerts/TapsIntTest.kt"

    assertThat(unselectable(path to testClass("movements.taps")))
      .containsExactly(UnselectableTest(FilePath(path), TestSuite("testTaps"), SelectedTestSuites("domain package alerts", TestSuite("testAlerts"))))
  }

  @Test
  fun `parameterized and fully qualified test annotations count as tests`() {
    val found = unselectable(
      "$test/movements/AIntTest.kt" to testClass("movements", "@ParameterizedTest"),
      "$test/movements/BIntTest.kt" to testClass("movements", "@org.junit.jupiter.api.Test"),
    )

    assertThat(found.map { it.path.value }).containsExactly("$test/movements/AIntTest.kt", "$test/movements/BIntTest.kt")
  }

  @Test
  fun `support files without tests and main sources are ignored`() {
    val found = unselectable(
      "$test/movements/MovementsIntegrationTestBase.kt" to "package $prefix.movements\n\nabstract class MovementsIntegrationTestBase",
      "$main/movements/MovementsService.kt" to testClass("movements"),
    )

    assertThat(found).isEmpty()
  }

  @Test
  fun `tests in their own test suite's package or in a shared package can be selected`() {
    val found = unselectable(
      "$test/alerts/AlertsIntTest.kt" to testClass("alerts"),
      "$test/movements/taps/nested/TapsIntTest.kt" to testClass("movements.taps.nested"),
      "$test/integration/SharedIntTest.kt" to testClass("integration"),
    )

    assertThat(found).isEmpty()
  }
}
