package uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection

import uk.gov.justice.digital.hmpps.domainbuild.FilePath
import uk.gov.justice.digital.hmpps.domainbuild.apimodel.Spec
import uk.gov.justice.digital.hmpps.domainbuild.apimodel.SpecChanges
import uk.gov.justice.digital.hmpps.domainbuild.apimodel.readSpecChanges
import uk.gov.justice.digital.hmpps.domainbuild.apimodel.spec
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.ProjectTestSuites
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.TestSuite
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.Impact.AllTestSuites
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.Impact.NoTestSuites
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.Impact.SelectedTestSuites

/** Reads what changed in a shared spec; null when that is unknown, so every test suite is needed. */
typealias ReadSpecChanges = (Spec) -> SpecChanges?

/**
 * Plans the test suites [changedFiles] need, using an import graph built from the sources [readSources] returns and
 * the changes [readSpecChanges] finds in changed shared specs. If the graph can't be built, or has no imports at all
 * (a sign the parsing failed), everything runs rather than risking a missed test suite. The plan also has the
 * [UnselectableTest]s in the sources, none if they can't be read.
 */
fun selectWithSources(
  changedFiles: List<FilePath>,
  runAll: Boolean,
  suites: ProjectTestSuites,
  readSources: () -> Map<FilePath, String>,
  readSpecChanges: ReadSpecChanges,
): SelectionPlan {
  val sources = runCatching(readSources)
  val graph = sources.mapCatching { buildGraphWithImports(it, suites) }
  val unselectableTests = sources.map { findUnselectableTests(it, suites) }.getOrDefault(emptyList())
  return select(changedFiles, runAll, suites, graph, readSpecChanges).copy(unselectableTests = unselectableTests)
}

private fun buildGraphWithImports(sources: Map<FilePath, String>, suites: ProjectTestSuites) = ImportGraph.build(sources, suites)
  .also {
    check(it.hasImports) {
      "the Kotlin sources had no imports (${sources.size} files read), so the import parsing has probably broken; " +
        "fix `KotlinSourceFile` or set `TEST_SELECTION=off` until it is fixed"
    }
  }

/**
 * Plans the test suites [changedFiles] need: each file is classified by its path, then the test suites that import it
 * are added from [graph]. A changed shared spec needs only the test suites using what [readSpecChanges] says changed in
 * it; if that is null, unknown, it needs every test suite. Every test suite runs if [runAll] is set, the graph failed,
 * there are no changed files, or a file affects every test suite.
 */
fun select(
  changedFiles: List<FilePath>,
  runAll: Boolean,
  suites: ProjectTestSuites,
  graph: Result<ImportGraph> = Result.success(ImportGraph.EMPTY),
  readSpecChanges: ReadSpecChanges = { null },
): SelectionPlan {
  val allTestSuites = suites.allTestSuites
  val files = classifyChangedFiles(changedFiles, suites, graph.getOrDefault(ImportGraph.EMPTY), readSpecChanges)
  val runEverythingReason = reasonToRunEverything(runAll, graph, files)
  val selectedTestSuites = runEverythingReason?.let { allTestSuites } ?: suitesNeededBy(files, allTestSuites)
  return SelectionPlan(selectedTestSuites, allTestSuites, files, runEverythingReason)
}

private fun classifyChangedFiles(
  changedFiles: List<FilePath>,
  suites: ProjectTestSuites,
  graph: ImportGraph,
  readSpecChanges: ReadSpecChanges,
) = changedFiles.map { path ->
  classify(path, suites)
    .withSpecChanges(graph, readSpecChanges)
    .withImportingSuites(graph, suites)
}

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

// the generator ignore file of a shared spec still affects every test suite
private fun ClassifiedFile.withSpecChanges(
  graph: ImportGraph,
  readSpecChanges: ReadSpecChanges,
): ClassifiedFile {
  val spec = sharedSpecWithFile(path) ?: return this
  val changes = readSpecChanges(spec) ?: return this
  return copy(impact = impactOfSpecChanges(changes, graph))
}

private fun impactOfSpecChanges(changes: SpecChanges, graph: ImportGraph) = when {
  changes.isEmpty -> NoTestSuites("shared spec ${changes.spec}: no schema or operation changed")
  else -> SelectedTestSuites(
    "shared spec ${changes.spec}, ${changes.summary}",
    graph.importingTestSuitesOfChanges(changes),
  )
}

private fun ClassifiedFile.withImportingSuites(graph: ImportGraph, suites: ProjectTestSuites): ClassifiedFile {
  val selected = impact as? SelectedTestSuites ?: return this
  val importing = graph.importingTestSuitesOf(path, suites)
  val testSuites = when {
    // covered by whoever imports the model, with test only as the fallback
    isSpecOfModelWithoutSuite(suites) && importing.isNotEmpty() -> importing
    else -> selected.testSuites + importing.notAlreadyIn(selected.testSuites)
  }
  return copy(impact = selected.copy(testSuites = testSuites))
}

private fun List<SelectedTestSuite>.notAlreadyIn(selected: List<SelectedTestSuite>): List<SelectedTestSuite> {
  val selectedTestSuites = selected.map { it.testSuite }
  return filter { it.testSuite !in selectedTestSuites }
}

private fun ClassifiedFile.isSpecOfModelWithoutSuite(suites: ProjectTestSuites): Boolean {
  val spec = path.spec ?: return false
  return suites.models.modelOf(spec) != null && suites.testSuiteOfSpec(spec) == null
}
