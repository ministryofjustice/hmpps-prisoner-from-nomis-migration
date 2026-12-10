package uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection

import uk.gov.justice.digital.hmpps.domainbuild.testsuites.TestSuite

// The selected test suites, every test suite, the classified files and, when everything runs, why.
data class SelectionPlan(
  val selectedTestSuites: List<TestSuite>,
  val allTestSuites: List<TestSuite>,
  val files: List<ClassifiedFile>,
  val runEverythingReason: String?,
)
