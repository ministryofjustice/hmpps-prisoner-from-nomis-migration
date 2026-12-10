package uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection

import uk.gov.justice.digital.hmpps.domainbuild.FilePath
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.TestSuite
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.SelectedTestSuite.Own

// What a changed file needs tested, and the rule that decided it.
sealed interface Impact {
  val rule: String

  data class NoTestSuites(override val rule: String) : Impact

  data class AllTestSuites(override val rule: String) : Impact

  data class SelectedTestSuites(override val rule: String, val testSuites: List<SelectedTestSuite>) : Impact {
    constructor(rule: String, testSuite: TestSuite) : this(rule, listOf(Own(testSuite)))
  }
}

// A test suite a changed file needs: its domain's own, one that imports the file or spec, or `test`, the fallback for a
// spec nothing imports and for changes to a shared spec that a shared package imports or nothing imports.
sealed interface SelectedTestSuite {
  val testSuite: TestSuite

  data class Own(override val testSuite: TestSuite) : SelectedTestSuite

  data class Importing(override val testSuite: TestSuite, val reason: String) : SelectedTestSuite

  data class Fallback(override val testSuite: TestSuite, val reason: String) : SelectedTestSuite
}

data class ClassifiedFile(val path: FilePath, val impact: Impact)
