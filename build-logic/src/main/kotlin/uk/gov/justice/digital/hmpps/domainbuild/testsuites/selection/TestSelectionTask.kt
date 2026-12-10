package uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection

import org.gradle.api.DefaultTask
import org.gradle.api.file.ProjectLayout
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.options.Option
import uk.gov.justice.digital.hmpps.domainbuild.Domain
import uk.gov.justice.digital.hmpps.domainbuild.FilePath
import uk.gov.justice.digital.hmpps.domainbuild.apimodel.Spec
import uk.gov.justice.digital.hmpps.domainbuild.apimodel.readSpecChanges
import uk.gov.justice.digital.hmpps.domainbuild.apimodel.spec
import uk.gov.justice.digital.hmpps.domainbuild.toFilePaths
import uk.gov.justice.digital.hmpps.domainbuild.toProjectTestSuites
import java.io.File
import javax.inject.Inject

// What both selection tasks share: the domains, the base branch, and planning which test suites a list of changed files
// needs.
abstract class TestSelectionTask : DefaultTask() {
  @get:Input
  abstract val domains: ListProperty<Domain>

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
    return selectWithSources(paths, runAll, projectTestSuites(), ::readSources, ::changesOf)
  }

  // a list that does not exist is treated as no changes
  protected fun readChangedFiles(path: String) = projectFile(path).takeIf { it.exists() }?.readLines().orEmpty()

  protected fun projectTestSuites() = domains.get().toProjectTestSuites(packagePrefix.get())

  protected fun projectFile(path: String): File = layout.projectDirectory.file(path).asFile

  private fun readSources() = readKotlinSources(layout.projectDirectory.asFile)

  private fun changesOf(spec: Spec) = readSpecChanges(spec, ::readBaseFile, ::readCurrentFile)

  private fun readBaseFile(path: FilePath) = fileAtMergeBase(base.get(), path, layout.projectDirectory.asFile)

  private fun readCurrentFile(path: FilePath) = projectFile(path.value).takeIf { it.isFile }?.readText()
}

enum class SelectionMode { OFF, SHADOW, ON }
