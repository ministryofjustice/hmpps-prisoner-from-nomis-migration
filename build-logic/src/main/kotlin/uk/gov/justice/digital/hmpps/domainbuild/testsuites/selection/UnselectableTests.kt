package uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection

import org.gradle.api.GradleException
import uk.gov.justice.digital.hmpps.domainbuild.FilePath
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.ProjectTestSuites
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.TestSuite
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.Impact.AllTestSuites
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.Impact.NoTestSuites
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.Impact.SelectedTestSuites

/**
 * The test files in [sources] whose running test suite a change to them would not select. The running test suite comes
 * from the declared package, as the test tasks filter by class name, and the selected ones from the path rules.
 */
fun findUnselectableTests(sources: Map<FilePath, String>, suites: ProjectTestSuites): List<UnselectableTest> = sources
  .filter { (path, content) -> path.isUnder("$TEST_SOURCE_ROOT/") && content.hasTests() }
  .mapNotNull { (path, content) -> unselectableTestOrNull(path, content, suites) }
  .sortedBy { it.path.value }

private fun unselectableTestOrNull(path: FilePath, content: String, suites: ProjectTestSuites): UnselectableTest? {
  val runningTestSuite = suites.testSuiteRunning(KotlinSourceFile.parse(path, content).packageName)
  val impact = classify(path, suites).impact
  return UnselectableTest(path, runningTestSuite, impact).takeUnless { impact.selects(runningTestSuite) }
}

private fun Impact.selects(testSuite: TestSuite) = when (this) {
  is AllTestSuites -> true
  is SelectedTestSuites -> testSuites.any { it.testSuite == testSuite }
  is NoTestSuites -> false
}

private val testAnnotation = Regex("@(?:\\w+\\.)*(?:Test|ParameterizedTest|RepeatedTest|TestFactory|TestTemplate)\\b")

private fun String.hasTests() = testAnnotation.containsMatchIn(this)

/** Fails the build if there are [UnselectableTest]s, saying how to fix them. */
internal fun List<UnselectableTest>.failIfAny() {
  if (isEmpty()) return
  throw GradleException(
    "The following tests are not selected by their test suite. Move each into a package with its " +
      "own test suite: a package with test suites below it must have no tests directly in it, and every " +
      "sub-package with tests needs its own test suite.\n" +
      joinToString("\n") { "  ${it.description}" },
  )
}
