package uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection

import uk.gov.justice.digital.hmpps.domainbuild.testsuites.TestSuite

// The selected test suites, every test suite, the classified files, when everything runs, why, and the tests that no
// change to them would select.
data class SelectionPlan(
  val selectedTestSuites: List<TestSuite>,
  val allTestSuites: List<TestSuite>,
  val files: List<ClassifiedFile>,
  val runEverythingReason: String?,
  val unselectableTests: List<UnselectableTest> = emptyList(),
)
