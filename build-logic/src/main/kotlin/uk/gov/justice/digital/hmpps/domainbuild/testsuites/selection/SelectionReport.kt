package uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection

import uk.gov.justice.digital.hmpps.domainbuild.testsuites.TestSuite
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.Impact.AllTestSuites
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.Impact.NoTestSuites
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.Impact.SelectedTestSuites
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.ReportFormat.MARKDOWN
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.ReportFormat.TEXT
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.SelectedTestSuite.Fallback
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.SelectedTestSuite.Importing
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.SelectedTestSuite.Own
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.SelectionMode.ON
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.SelectionMode.SHADOW

/** The test suites as the GitHub matrix CI runs: `{"tests":["test","testAlerts"]}`. */
internal fun List<TestSuite>.toGithubMatrix(): String = joinToString(",", """{"tests":[""", "]}") { "\"$it\"" }

/**
 * The plan as the markdown summary that shadow and on mode write, with a row for each of the first [maxRows] files.
 * Shadow mode says what would run, on mode what runs.
 */
fun SelectionPlan.toMarkdown(mode: SelectionMode = SHADOW, maxRows: Int = 100): String = buildString {
  val verb = if (mode == ON) "running" else "would run"
  appendLine("## Test selection ($verb ${selectedTestSuites.size} of ${allTestSuites.size} test suites)")
  appendLine()
  val testSuites = selectedTestSuites.joinToString(", ") { "`$it`" }
  appendLine(testSuites.ifEmpty { "No test suites needed." })
  runEverythingReason?.let { appendLine().appendLine("Everything runs: $it") }
  if (files.isNotEmpty()) {
    appendLine()
    markdownTable(HEADINGS, rows(maxRows, MARKDOWN)).forEach(::appendLine)
    appendNotShown(files.size - maxRows)
  }
  appendUnselectableTests(unselectableTests)
}

private val UNSELECTABLE_TEST_HEADINGS = listOf("File", "Run by", "A change to it selects")

private fun StringBuilder.appendUnselectableTests(tests: List<UnselectableTest>) {
  if (tests.isEmpty()) return
  appendLine().appendLine("### Tests not selected by their test suite").appendLine()
  appendLine("Move these tests into a package with its own test suite.").appendLine()
  val rows = tests.map { listOf(escapeMarkdown(it.path.value), MARKDOWN.code(it.runningTestSuite.taskName), it.impact.testSuitesCell(MARKDOWN)) }
  markdownTable(UNSELECTABLE_TEST_HEADINGS, rows).forEach(::appendLine)
}

/** The plan as the text table that `explainSelectTests` prints, with a row for each of the first [maxRows] files. */
fun SelectionPlan.toText(maxRows: Int = 100): String = buildString {
  val testSuites = selectedTestSuites.joinToString(", ").ifEmpty { "none" }
  appendLine("Would run ${selectedTestSuites.size} of ${allTestSuites.size} test suites: $testSuites")
  runEverythingReason?.let { appendLine("Everything runs: $it") }
  if (files.isNotEmpty()) {
    appendLine()
    textTable(rows(maxRows, TEXT)).forEach(::appendLine)
    appendNotShown(files.size - maxRows)
  }
}

private val HEADINGS = listOf("File", "Rule", "Test suites")

// The two reports differ only in how they write a cell: markdown escapes text from the pull request and puts test
// suites in backticks.
private enum class ReportFormat(val escape: (String) -> String, val code: (String) -> String) {
  MARKDOWN(escape = ::escapeMarkdown, code = { "`$it`" }),
  TEXT(escape = { it }, code = { it }),
}

// file names come from the pull request, so keep them from being rendered as markdown or html
private fun escapeMarkdown(text: String) = text
  .replace("<", "&lt;")
  .replace(">", "&gt;")
  .replace(markdownCharacters) { "\\${it.value}" }

private val markdownCharacters = Regex("""[\\|`\[\]()]""")

private fun SelectionPlan.rows(maxRows: Int, format: ReportFormat) = files.take(maxRows).map { it.cells(format) }

private fun ClassifiedFile.cells(format: ReportFormat): List<String> {
  val file = format.escape(path.value)
  val rule = format.escape(impact.rule)
  return listOf(file, rule, impact.testSuitesCell(format))
}

private fun Impact.testSuitesCell(format: ReportFormat) = when (this) {
  is NoTestSuites -> "none"
  is AllTestSuites -> "all"
  is SelectedTestSuites -> testSuites.joinToString(", ") { it.describe(format) }
}

private fun SelectedTestSuite.describe(format: ReportFormat): String {
  val reason = when (this) {
    is Own -> null
    is Importing -> reason
    is Fallback -> reason
  }?.let { " (${format.escape(it)})" }.orEmpty()
  return format.code(testSuite.taskName) + reason
}

private fun markdownTable(headings: List<String>, rows: List<List<String>>): List<String> {
  val separator = headings.map { "---" }
  return (listOf(headings, separator) + rows).map { it.joinToString(" | ", "| ", " |") }
}

// columns padded to their widest cell, except the last, which is underlined to the width of its heading
private fun textTable(rows: List<List<String>>): List<String> {
  val widths = HEADINGS.indices.map { column -> (rows + listOf(HEADINGS)).maxOf { it[column].length } }
  fun isLast(column: Int) = column == HEADINGS.lastIndex
  fun line(cells: List<String>) = cells
    .mapIndexed { column, cell -> if (isLast(column)) cell else cell.padEnd(widths[column]) }
    .joinToString("  ")
  fun underlineWidth(column: Int) = if (isLast(column)) HEADINGS[column].length else widths[column]
  val underline = HEADINGS.indices.map { "-".repeat(underlineWidth(it)) }
  return (listOf(HEADINGS, underline) + rows).map(::line)
}

private fun StringBuilder.appendNotShown(fileCount: Int) {
  if (fileCount > 0) appendLine().appendLine("... and $fileCount more files")
}
