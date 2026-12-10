package uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection

import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.options.Option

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
