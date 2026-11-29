package uk.gov.justice.digital.hmpps.testselection

import uk.gov.justice.digital.hmpps.testselection.Impact.Feature
import uk.gov.justice.digital.hmpps.testselection.Impact.None

enum class SelectionMode { OFF, SHADOW, ON }

data class SelectionPlan(
  val suites: List<String>,
  val allSuites: List<String>,
  val files: List<Classification>,
  val reason: String?,
) {
  fun toMarkdown(maxRows: Int = 100): String = buildString {
    appendLine("## Test selection (would run ${suites.size} of ${allSuites.size} suites)")
    appendLine()
    appendLine(if (suites.isEmpty()) "No suites needed." else suites.joinToString(", ") { "`$it`" })
    reason?.let { appendLine().appendLine("Everything runs: $it") }
    if (files.isNotEmpty()) {
      appendLine()
      appendLine("| File | Rule | Suites |")
      appendLine("| --- | --- | --- |")
      files.take(maxRows).forEach { appendLine("| ${it.path.escape()} | ${it.reason.escape()} | ${it.suitesMarkdown()} |") }
      if (files.size > maxRows) appendLine().appendLine("... and ${files.size - maxRows} more files")
    }
  }

  // file names come from the pull request, so keep them from being rendered as markdown or html
  fun toText(maxRows: Int = 100): String = buildString {
    appendLine("Would run ${suites.size} of ${allSuites.size} suites: ${suites.joinToString(", ").ifEmpty { "none" }}")
    reason?.let { appendLine("Everything runs: $it") }
    if (files.isNotEmpty()) {
      val rows = files.take(maxRows).map { Triple(it.path, it.reason, it.suitesText()) }
      val fileWidth = maxOf("File".length, rows.maxOf { it.first.length })
      val ruleWidth = maxOf("Rule".length, rows.maxOf { it.second.length })
      appendLine()
      (listOf(Triple("File", "Rule", "Suites")) + rows).forEachIndexed { index, (file, rule, suites) ->
        appendLine("${file.padEnd(fileWidth)}  ${rule.padEnd(ruleWidth)}  $suites")
        if (index == 0) appendLine("${"-".repeat(fileWidth)}  ${"-".repeat(ruleWidth)}  ${"-".repeat("Suites".length)}")
      }
      if (files.size > maxRows) appendLine().appendLine("... and ${files.size - maxRows} more files")
    }
  }

  private fun Classification.suitesMarkdown() = listOfNotNull(impact.describe().takeUnless { hasOnlyExtras() }).plus(extraSuites.map { "`${it.suite}` (${it.why.escape()})" }).joinToString(", ")

  private fun Classification.suitesText() = listOfNotNull(impact.describeText().takeUnless { hasOnlyExtras() }).plus(extraSuites.map { "${it.suite} (${it.why})" }).joinToString(", ")

  private fun Classification.hasOnlyExtras() = impact is None && extraSuites.isNotEmpty()

  private fun Impact.describeText() = if (this is Feature) testTask else describe().removeSurrounding("`")

  private fun String.escape() = replace("<", "&lt;").replace(">", "&gt;").replace(Regex("""[\\|`\[\]()]""")) { "\\${it.value}" }

  private fun Impact.describe() = when (this) {
    None -> "none"
    is Feature -> "`$testTask`"
    else -> "all"
  }
}

fun select(
  changedFiles: List<String>,
  runAll: Boolean,
  models: List<ModelConfiguration>,
  packagePrefix: String,
  graph: ImportGraph = ImportGraph.EMPTY,
  graphFailure: String? = null,
): SelectionPlan {
  val allSuites = selectTests(models)
  val files = changedFiles.filter { it.isNotBlank() }.map { classify(it.trim(), models, packagePrefix).withImporters(graph, models, packagePrefix) }
  val impacts = files.map { it.impact }
  val everything = when {
    runAll -> "run-all requested"
    graphFailure != null -> "the import graph could not be built: $graphFailure"
    files.isEmpty() -> "no changed files"
    impacts.any { it !is None && it !is Feature } -> "a changed file affects every suite"
    else -> null
  }
  val suites = if (everything != null) {
    allSuites
  } else {
    val tasks = impacts.filterIsInstance<Feature>().map { it.testTask }.toSet() + files.flatMap { it.extraSuites }.map { it.suite }
    allSuites.filter { it in tasks }
  }
  return SelectionPlan(suites, allSuites, files, everything)
}

private fun Classification.withImporters(graph: ImportGraph, models: List<ModelConfiguration>, packagePrefix: String): Classification {
  val own = (impact as? Feature)?.testTask ?: return this
  val importers = graph.consumersOf(path, models, packagePrefix)
  // a spec of a model with no suite of its own is covered by whoever imports the model, with test only as the fallback
  val specWithoutSuite = specName(path)?.let { spec -> models.firstOrNull { it.name == spec }?.testPackageName == null } == true
  return if (specWithoutSuite && importers.isNotEmpty()) copy(impact = None, extraSuites = importers) else copy(extraSuites = importers.filter { it.suite != own })
}

// Builds the import graph from the sources, running everything if that fails rather than risking a missed suite.
fun selectWithSources(changedFiles: List<String>, runAll: Boolean, models: List<ModelConfiguration>, packagePrefix: String, readSources: () -> Map<String, String>): SelectionPlan {
  val graph = try {
    buildImportGraph(readSources(), models, packagePrefix)
  } catch (e: Exception) {
    return select(changedFiles, runAll, models, packagePrefix, graphFailure = e.message ?: e.javaClass.simpleName)
  }
  return select(changedFiles, runAll, models, packagePrefix, graph)
}
