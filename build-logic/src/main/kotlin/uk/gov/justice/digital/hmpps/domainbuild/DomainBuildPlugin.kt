package uk.gov.justice.digital.hmpps.domainbuild

import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.testing.Test
import org.gradle.language.base.plugins.LifecycleBasePlugin
import uk.gov.justice.digital.hmpps.domainbuild.apimodel.registerModelTasks
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.registerTestTasks
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.CheckTestSuitesTask
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.ExplainSelectTestsTask
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.SelectTestsTask
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.TEST_SOURCE_ROOT

abstract class DomainBuildExtension {
  abstract val domains: ListProperty<Domain>
  abstract val packagePrefix: Property<String>
}

/**
 * Registers `selectTests`, `explainSelectTests` and `checkTestSuites`, which `check` and every test task depend on, and,
 * once the build script has been evaluated, each domain's tasks:
 * writing its spec and generating its client if it has a model and, if it has a test package, its own test suite.
 * Configured by the `domainBuild` extension.
 */
class DomainBuildPlugin : Plugin<Project> {
  override fun apply(project: Project) {
    val extension = project.extensions.create("domainBuild", DomainBuildExtension::class.java)
    project.tasks.register("selectTests", SelectTestsTask::class.java) {
      group = "Test selection"
      description = "Prints the test tasks to run as a GitHub matrix"
      domains.set(extension.domains)
      packagePrefix.set(extension.packagePrefix)
    }
    project.tasks.register("explainSelectTests", ExplainSelectTestsTask::class.java) {
      group = "Test selection"
      description = "Prints which test suites the changes on this branch (against origin/main) would need"
      domains.set(extension.domains)
      packagePrefix.set(extension.packagePrefix)
    }
    val checkTestSuites = project.tasks.register("checkTestSuites", CheckTestSuitesTask::class.java) {
      group = "verification"
      description = "Checks that a change to any test selects the test suite that runs it"
      domains.set(extension.domains)
      packagePrefix.set(extension.packagePrefix)
      testSources.from(project.fileTree(TEST_SOURCE_ROOT) { include("**/*.kt") })
      projectDirectory.set(project.layout.projectDirectory)
    }
    project.plugins.withType(LifecycleBasePlugin::class.java) {
      project.tasks.named(LifecycleBasePlugin.CHECK_TASK_NAME) { dependsOn(checkTestSuites) }
    }
    // so running any test suite locally fails on a test that is in the wrong package, not just check
    project.tasks.withType(Test::class.java).configureEach { dependsOn(checkTestSuites) }
    // the tasks to register depend on the models, which are only known once the build script has been evaluated
    project.afterEvaluate {
      val suites = extension.domains.get().toProjectTestSuites(extension.packagePrefix.get())
      registerModelTasks(suites.models)
      registerTestTasks(suites.tests, suites.packagePrefix)
    }
  }
}
