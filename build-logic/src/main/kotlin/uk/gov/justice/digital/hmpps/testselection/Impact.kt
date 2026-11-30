package uk.gov.justice.digital.hmpps.testselection

// What a changed file needs tested, and the rule that decided it.
sealed interface Impact {
  val rule: String

  data class NoTestSuites(override val rule: String) : Impact

  data class AllTestSuites(override val rule: String) : Impact

  data class SelectedTestSuites(override val rule: String, val testSuite: TestSuite) : Impact
}

data class ClassifiedFile(val path: FilePath, val impact: Impact)
