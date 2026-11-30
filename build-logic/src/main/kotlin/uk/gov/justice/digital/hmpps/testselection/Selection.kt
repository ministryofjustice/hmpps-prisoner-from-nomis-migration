package uk.gov.justice.digital.hmpps.testselection

import uk.gov.justice.digital.hmpps.testselection.Impact.AllTestSuites
import uk.gov.justice.digital.hmpps.testselection.Impact.SelectedTestSuites

/**
 * Plans the test suites [changedFiles] need, classifying each file by its path. Every test suite runs if [runAll] is
 * set, there are no changed files, or a file affects every test suite.
 */
fun select(changedFiles: List<FilePath>, runAll: Boolean, models: ProjectModels): SelectionPlan {
  val allTestSuites = models.allTestSuites
  val files = changedFiles.map { classify(it, models) }
  val runEverythingReason = reasonToRunEverything(runAll, files)
  val selectedTestSuites = runEverythingReason?.let { allTestSuites } ?: suitesNeededBy(files, allTestSuites)
  return SelectionPlan(selectedTestSuites, allTestSuites, files, runEverythingReason)
}

private fun reasonToRunEverything(runAll: Boolean, files: List<ClassifiedFile>) = when {
  runAll -> "run-all requested"
  files.isEmpty() -> "no changed files"
  files.any { it.affectsEverySuite() } -> "a changed file affects every test suite"
  else -> null
}

// kept in the order of allTestSuites
private fun suitesNeededBy(files: List<ClassifiedFile>, allTestSuites: List<TestSuite>): List<TestSuite> {
  val selected = files.map { it.impact }.filterIsInstance<SelectedTestSuites>()
  val needed = selected.map { it.testSuite }.toSet()
  return allTestSuites.filter { it in needed }
}

private fun ClassifiedFile.affectsEverySuite() = impact is AllTestSuites
