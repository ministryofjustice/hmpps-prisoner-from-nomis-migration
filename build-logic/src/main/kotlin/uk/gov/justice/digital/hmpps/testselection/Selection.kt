package uk.gov.justice.digital.hmpps.testselection

import uk.gov.justice.digital.hmpps.testselection.Impact.AllTestSuites
import uk.gov.justice.digital.hmpps.testselection.Impact.SelectedTestSuites

/**
 * Plans the test suites [changedFiles] need, using an import graph built from the sources [readSources] returns.
 * If the graph can't be built, everything runs rather than risking a missed test suite.
 */
fun selectWithSources(
  changedFiles: List<FilePath>,
  runAll: Boolean,
  models: ProjectModels,
  readSources: () -> Map<FilePath, String>,
): SelectionPlan {
  val graph = runCatching { ImportGraph.build(readSources(), models) }
  return select(changedFiles, runAll, models, graph)
}

/**
 * Plans the test suites [changedFiles] need: each file is classified by its path, then the test suites that import it
 * are added from [graph]. Every test suite runs if [runAll] is set, the graph failed, there are no changed files, or a
 * file affects every test suite.
 */
fun select(
  changedFiles: List<FilePath>,
  runAll: Boolean,
  models: ProjectModels,
  graph: Result<ImportGraph> = Result.success(ImportGraph.EMPTY),
): SelectionPlan {
  val allTestSuites = models.allTestSuites
  val files = classifyChangedFiles(changedFiles, models, graph.getOrDefault(ImportGraph.EMPTY))
  val runEverythingReason = reasonToRunEverything(runAll, graph, files)
  val selectedTestSuites = runEverythingReason?.let { allTestSuites } ?: suitesNeededBy(files, allTestSuites)
  return SelectionPlan(selectedTestSuites, allTestSuites, files, runEverythingReason)
}

private fun classifyChangedFiles(changedFiles: List<FilePath>, models: ProjectModels, graph: ImportGraph) = changedFiles
  .map { classify(it, models).withImportingSuites(graph, models) }

private fun reasonToRunEverything(runAll: Boolean, graph: Result<ImportGraph>, files: List<ClassifiedFile>) = when {
  runAll -> "run-all requested"
  graph.isFailure -> "the import graph could not be built: ${graph.failureMessage()}"
  files.isEmpty() -> "no changed files"
  files.any { it.affectsEverySuite() } -> "a changed file affects every test suite"
  else -> null
}

// kept in the order of allTestSuites
private fun suitesNeededBy(files: List<ClassifiedFile>, allTestSuites: List<TestSuite>): List<TestSuite> {
  val selected = files.map { it.impact }.filterIsInstance<SelectedTestSuites>()
  val needed = selected.flatMap { it.testSuites }.map { it.testSuite }.toSet()
  return allTestSuites.filter { it in needed }
}

private fun ClassifiedFile.affectsEverySuite() = impact is AllTestSuites

private fun Result<*>.failureMessage() = exceptionOrNull()?.let { it.message ?: it.javaClass.simpleName }

private fun ClassifiedFile.withImportingSuites(graph: ImportGraph, models: ProjectModels): ClassifiedFile {
  val selected = impact as? SelectedTestSuites ?: return this
  val importing = graph.importingTestSuitesOf(path, models)
  val testSuites = when {
    // covered by whoever imports the model, with test only as the fallback
    isSpecOfModelWithoutSuite(models) && importing.isNotEmpty() -> importing
    else -> selected.testSuites + importing.notAlreadyIn(selected.testSuites)
  }
  return copy(impact = selected.copy(testSuites = testSuites))
}

private fun List<SelectedTestSuite>.notAlreadyIn(selected: List<SelectedTestSuite>): List<SelectedTestSuite> {
  val selectedTestSuites = selected.map { it.testSuite }
  return filter { it.testSuite !in selectedTestSuites }
}

private fun ClassifiedFile.isSpecOfModelWithoutSuite(models: ProjectModels): Boolean {
  val model = path.spec?.let { models.modelOf(it) }
  return model?.hasOwnTestSuite == false
}
