package uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection

import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import uk.gov.justice.digital.hmpps.domainbuild.Domain
import uk.gov.justice.digital.hmpps.domainbuild.FilePath
import uk.gov.justice.digital.hmpps.domainbuild.toProjectTestSuites

/**
 * `checkTestSuites`: fails if a change to a test file would not select the test suite that runs it (see
 * [findUnselectableTests]), the check `selectTests` makes on a branch, but over all the [testSources].
 */
abstract class CheckTestSuitesTask : DefaultTask() {
  @get:Input
  abstract val domains: ListProperty<Domain>

  @get:Input
  abstract val packagePrefix: Property<String>

  @get:InputFiles
  @get:PathSensitive(PathSensitivity.RELATIVE)
  abstract val testSources: ConfigurableFileCollection

  // the test sources' paths are relative to this, as the path rules expect
  @get:Internal
  abstract val projectDirectory: DirectoryProperty

  @TaskAction
  fun check() {
    val suites = domains.get().toProjectTestSuites(packagePrefix.get())
    findUnselectableTests(readTestSources(), suites).failIfAny()
  }

  private fun readTestSources(): Map<FilePath, String> {
    val projectDir = projectDirectory.get().asFile
    return testSources.files.associate { FilePath(it.relativeTo(projectDir).invariantSeparatorsPath) to it.readText() }
  }
}
