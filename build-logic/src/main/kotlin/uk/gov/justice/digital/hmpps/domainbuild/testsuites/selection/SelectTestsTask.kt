package uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection

import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.options.Option
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.TestSuite
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.SelectionMode.OFF
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.SelectionMode.ON
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.SelectionMode.SHADOW

/**
 * `selectTests`: prints the test suites for CI to run as a GitHub matrix. [SelectionMode.OFF] prints every test suite;
 * [SelectionMode.SHADOW] also prints every test suite, but writes what the changed files need to the summary file;
 * [SelectionMode.ON] prints only the test suites the changed files need.
 */
abstract class SelectTestsTask : TestSelectionTask() {
  @get:Input
  @get:Optional
  @get:Option(option = "changed-files", description = "File of newline-separated changed paths")
  abstract val changedFilesList: Property<String>

  @get:Input
  @get:Option(option = "run-all", description = "Run every test suite regardless of the changed files")
  abstract val runAll: Property<Boolean>

  @get:Input
  @get:Option(
    option = "mode",
    description = "off prints every test suite, shadow also writes the would-run summary, " +
      "on prints the selected test suites",
  )
  abstract val mode: Property<SelectionMode>

  @get:Input
  @get:Optional
  @get:Option(option = "summary-file", description = "Where shadow mode writes the markdown summary")
  abstract val summaryFile: Property<String>

  init {
    runAll.convention(false)
    mode.convention(OFF)
  }

  @TaskAction
  fun print() {
    when (mode.get()) {
      OFF -> printMatrix(projectTestSuites().allTestSuites)
      SHADOW, ON -> runCatching(::printSelection)
        .onFailure(::printEveryTestSuiteAfterFailure)
        .onSuccess(::failIfTestsCannotBeSelected)
    }
  }

  private fun printSelection(): SelectionPlan {
    val plan = planChanges(changedFiles(), runAll.get())
    writeSummary(plan.toMarkdown(mode.get()))
    printMatrix(if (mode.get() == SHADOW) plan.allTestSuites else plan.selectedTestSuites)
    return plan
  }

  // outside the fallback above: unlike an unexpected failure, this is the author's to fix
  private fun failIfTestsCannotBeSelected(plan: SelectionPlan) {
    if (!runAll.get()) plan.unselectableTests.failIfAny()
  }

  // an unexpected failure must not stop the build: running everything is always safe
  private fun printEveryTestSuiteAfterFailure(failure: Throwable) {
    logger.warn("Test selection failed, running every test suite", failure)
    writeSummary("## Test selection failed, running every test suite\n\n${failure.message ?: failure}\n")
    printMatrix(projectTestSuites().allTestSuites)
  }

  private fun changedFiles() = changedFilesList.orNull?.let(::readChangedFiles).orEmpty()

  private fun writeSummary(markdown: String) {
    summaryFile.orNull?.let { projectFile(it).writeText(markdown) }
  }

  private fun printMatrix(testSuites: List<TestSuite>) = println(testSuites.toGithubMatrix())
}
