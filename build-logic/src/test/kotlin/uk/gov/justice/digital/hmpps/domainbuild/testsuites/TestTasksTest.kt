package uk.gov.justice.digital.hmpps.domainbuild.testsuites

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.gradle.api.Project
import org.gradle.testfixtures.ProjectBuilder
import org.junit.jupiter.api.Test
import uk.gov.justice.digital.hmpps.domainbuild.Domain
import uk.gov.justice.digital.hmpps.domainbuild.domain
import uk.gov.justice.digital.hmpps.domainbuild.evaluateDomains
import uk.gov.justice.digital.hmpps.domainbuild.modelDomain
import org.gradle.api.tasks.testing.Test as TestTask

class TestTasksTest {
  private val project: Project = ProjectBuilder.builder().build()

  private fun evaluate(vararg domains: Domain) = project.evaluateDomains(*domains)

  @Test
  fun `only models with a test package get a test task which check depends on`() {
    evaluate(modelDomain("alerts", testPackageName = "alertstests"), modelDomain("nomis-prisoner"))

    val testAlerts = project.tasks.getByName("testAlerts") as TestTask
    assertThat(testAlerts.group).isEqualTo("Run tests")
    assertThat(testAlerts.filter.includePatterns).containsExactly("com.example.alertstests.*")
    assertThat(project.tasks.names).doesNotContain("testNomisPrisoner")
    assertThat(project.tasks.getByName("check").taskDependencies.getDependencies(null)).contains(testAlerts)
  }

  @Test
  fun `a test suite without a model gets a test task and no model tasks`() {
    evaluate(domain(name = "appointments", packageName = "appointments", testPackageName = "appointments"), modelDomain("alerts", testPackageName = "alerts"))

    val testAppointments = project.tasks.getByName("testAppointments") as TestTask
    assertThat(testAppointments.group).isEqualTo("Run tests")
    assertThat(testAppointments.filter.includePatterns).containsExactly("com.example.appointments.*")
    assertThat(project.tasks.getByName("check").taskDependencies.getDependencies(null)).contains(testAppointments)
    assertThat(project.tasks.names).doesNotContain("buildAppointmentsApiModel", "writeAppointmentsJson")
    assertThat((project.tasks.getByName("test") as TestTask).filter.excludePatterns).contains("com.example.appointments.*")
  }

  @Test
  fun `a project with no models still gets its test tasks`() {
    evaluate(domain(name = "appointments", packageName = "appointments", testPackageName = "appointments"))

    assertThat(project.tasks.names).contains("testAppointments")
    assertThat(project.tasks.names).noneMatch { it.startsWith("build") && it.endsWith("ApiModel") }
  }

  @Test
  fun `two test suites on one test package fail the build configuration`() {
    assertThatThrownBy { evaluate(modelDomain("alerts", testPackageName = "same"), domain(name = "appointments", packageName = "appointments", testPackageName = "same")) }
      .hasStackTraceContaining("same")
  }

  @Test
  fun `a test suite of a nested test package filters on that package and test excludes it`() {
    evaluate(modelDomain("taps", testPackageName = "movements.taps"), modelDomain("alerts", testPackageName = "alerts"))

    val testTaps = project.tasks.getByName("testTaps") as TestTask
    assertThat(testTaps.filter.includePatterns).containsExactly("com.example.movements.taps.*")
    assertThat((project.tasks.getByName("test") as TestTask).filter.excludePatterns)
      .containsExactlyInAnyOrder("com.example.movements.taps.*", "com.example.alerts.*")
  }

  @Test
  fun `check and every test task depend on checkTestSuites`() {
    evaluate(modelDomain("alerts", testPackageName = "alerts"))

    listOf("check", "test", "testAlerts").forEach {
      assertThat(project.tasks.getByName(it).taskDependencies.getDependencies(null)).describedAs(it).contains(project.tasks.getByName("checkTestSuites"))
    }
  }

  @Test
  fun `test excludes the separate test packages`() {
    evaluate(modelDomain("alerts", testPackageName = "alerts"), modelDomain("nomis-prisoner"), modelDomain("visit-balance", testPackageName = "visitbalances"))

    val test = project.tasks.getByName("test") as TestTask
    assertThat(test.filter.excludePatterns).containsExactlyInAnyOrder("com.example.alerts.*", "com.example.visitbalances.*")
  }
}
