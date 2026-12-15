package uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection

import uk.gov.justice.digital.hmpps.domainbuild.FilePath
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.TestSuite
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.Impact.AllTestSuites
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.Impact.NoTestSuites
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.Impact.SelectedTestSuites

/**
 * A test file whose tests [runningTestSuite] runs, but whose path selects a different [impact], so a change to it would
 * not run them: such as a test directly in movements, which `test` runs but which selects the movements.* test suites.
 */
data class UnselectableTest(val path: FilePath, val runningTestSuite: TestSuite, val impact: Impact) {
  val description get() = "$path: run by $runningTestSuite, but a change to it selects ${impact.selectedTestSuites()}"
}

private fun Impact.selectedTestSuites() = when (this) {
  is SelectedTestSuites -> testSuites.joinToString(", ") { it.testSuite.taskName }
  is NoTestSuites -> "no test suites ($rule)"
  is AllTestSuites -> "every test suite"
}
