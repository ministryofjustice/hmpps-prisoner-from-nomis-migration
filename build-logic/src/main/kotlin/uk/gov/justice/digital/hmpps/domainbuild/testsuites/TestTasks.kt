package uk.gov.justice.digital.hmpps.domainbuild.testsuites

import org.gradle.api.Project
import org.gradle.api.plugins.jvm.JvmTestSuite
import org.gradle.api.tasks.testing.Test
import org.gradle.testing.base.TestingExtension

/**
 * Registers each test package's own test suite as a Gradle test task, which `check` depends on, and makes `test` skip
 * those packages.
 */
internal fun Project.registerTestTasks(tests: List<TestConfiguration>, packagePrefix: String) {
  pluginManager.withPlugin("java") { registerTestTasksOfJavaProject(tests, packagePrefix) }
}

private fun Project.registerTestTasksOfJavaProject(tests: List<TestConfiguration>, packagePrefix: String) {
  val testSuite = extensions.getByType(TestingExtension::class.java).suites.named("test", JvmTestSuite::class.java)

  tests.forEach { test ->
    val task = tasks.register(test.toTestTaskName(), Test::class.java) {
      testClassesDirs = files(testSuite.map { it.sources.output.classesDirs })
      classpath = files(testSuite.map { it.sources.runtimeClasspath })
      group = "Run tests"
      description = "Run tests for ${test.name}"
      shouldRunAfter("test")
      useJUnitPlatform()
      filter { includeTestsMatching("$packagePrefix.${test.testPackageName}.*") }
      maxHeapSize = "1024m"
    }
    tasks.named("check") { dependsOn(task) }
  }

  tasks.named("test", Test::class.java) {
    filter {
      tests.forEach { excludeTestsMatching("$packagePrefix.${it.testPackageName}.*") }
    }
  }
}
