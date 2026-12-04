package uk.gov.justice.digital.hmpps.testselection

import org.gradle.api.DefaultTask
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.file.ProjectLayout
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.options.Option
import uk.gov.justice.digital.hmpps.testselection.SelectionMode.OFF
import uk.gov.justice.digital.hmpps.testselection.SelectionMode.ON
import uk.gov.justice.digital.hmpps.testselection.SelectionMode.SHADOW
import java.io.File
import javax.inject.Inject

abstract class SelectiveTestsExtension {
  abstract val modelConfigurations: ListProperty<ModelConfiguration>
  abstract val packagePrefix: Property<String>
}

// What both selection tasks share: the models, the base branch, and planning which test suites a list of changed files
// needs.
abstract class TestSelectionTask : DefaultTask() {
  @get:Input
  abstract val models: ListProperty<ModelConfiguration>

  @get:Input
  abstract val packagePrefix: Property<String>

  @get:Input
  @get:Option(
    option = "base",
    description = "Branch to compare against, defaults to origin/main: where changed files and the old versions of " +
      "changed shared specs come from",
  )
  abstract val base: Property<String>

  @get:Inject
  abstract val layout: ProjectLayout

  init {
    base.convention("origin/main")
  }

  protected fun planChanges(changedFiles: List<String>, runAll: Boolean): SelectionPlan {
    val paths = changedFiles.toFilePaths()
    return selectWithSources(paths, runAll, projectModels(), ::readSources, ::changesOf)
  }

  // a list that does not exist is treated as no changes
  protected fun readChangedFiles(path: String) = projectFile(path).takeIf { it.exists() }?.readLines().orEmpty()

  protected fun projectModels() = ProjectModels(models.get(), packagePrefix.get())

  protected fun projectFile(path: String): File = layout.projectDirectory.file(path).asFile

  private fun readSources() = readKotlinSources(layout.projectDirectory.asFile)

  private fun changesOf(spec: Spec) = readSpecChanges(spec, ::readBaseFile, ::readCurrentFile)

  private fun readBaseFile(path: FilePath) = fileAtMergeBase(base.get(), path, layout.projectDirectory.asFile)

  private fun readCurrentFile(path: FilePath) = projectFile(path.value).takeIf { it.isFile }?.readText()
}

enum class SelectionMode { OFF, SHADOW, ON }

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
      OFF -> printMatrix(projectModels().allTestSuites)
      SHADOW, ON -> runCatching(::printSelection).onFailure(::printEveryTestSuiteAfterFailure)
    }
  }

  private fun printSelection() {
    val plan = planChanges(changedFiles(), runAll.get())
    if (mode.get() == SHADOW) {
      writeSummary(plan.toMarkdown())
      printMatrix(plan.allTestSuites)
    } else {
      printMatrix(plan.selectedTestSuites)
    }
  }

  // an unexpected failure must not stop the build: running everything is always safe
  private fun printEveryTestSuiteAfterFailure(failure: Throwable) {
    logger.warn("Test selection failed, running every test suite", failure)
    writeSummary("## Test selection failed, running every test suite\n\n${failure.message ?: failure}\n")
    printMatrix(projectModels().allTestSuites)
  }

  private fun changedFiles() = changedFilesList.orNull?.let(::readChangedFiles).orEmpty()

  private fun writeSummary(markdown: String) {
    summaryFile.orNull?.let { projectFile(it).writeText(markdown) }
  }

  private fun printMatrix(testSuites: List<TestSuite>) = println(testSuites.toGithubMatrix())
}

/**
 * `explainSelectTests`: prints, as a text table, which test suites the changes on this branch since it left [base]
 * would need and why. For developers to run locally; it applies the same rules as [SelectTestsTask].
 */
abstract class ExplainSelectTestsTask : TestSelectionTask() {
  @get:Input
  @get:Optional
  @get:Option(option = "changed-files", description = "File of newline-separated changed paths, instead of asking git")
  abstract val changedFilesList: Property<String>

  @TaskAction
  fun print() = println(planChanges(changedFiles(), runAll = false).toText())

  private fun changedFiles() = changedFilesList.orNull?.let(::readChangedFiles)
    ?: changedFilesSince(base.get(), layout.projectDirectory.asFile)
}

/**
 * Registers `selectTests` and `explainSelectTests` and, once the build script has been evaluated, each model's tasks:
 * writing its spec, generating its client and, if it has a test package, its own test suite.
 * Configured by the `selectiveTests` extension.
 */
class SelectiveTestsPlugin : Plugin<Project> {
  override fun apply(project: Project) {
    val extension = project.extensions.create("selectiveTests", SelectiveTestsExtension::class.java)
    project.tasks.register("selectTests", SelectTestsTask::class.java) {
      group = "Test selection"
      description = "Prints the test tasks to run as a GitHub matrix"
      models.set(extension.modelConfigurations)
      packagePrefix.set(extension.packagePrefix)
    }
    project.tasks.register("explainSelectTests", ExplainSelectTestsTask::class.java) {
      group = "Test selection"
      description = "Prints which test suites the changes on this branch (against origin/main) would need"
      models.set(extension.modelConfigurations)
      packagePrefix.set(extension.packagePrefix)
    }
    // the tasks to register depend on the models, which are only known once the build script has been evaluated
    project.afterEvaluate {
      registerModelTasks(extension.modelConfigurations.get(), extension.packagePrefix.get())
    }
  }
}
