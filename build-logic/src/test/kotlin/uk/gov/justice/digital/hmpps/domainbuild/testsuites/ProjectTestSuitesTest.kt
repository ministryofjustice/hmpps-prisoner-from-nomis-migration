package uk.gov.justice.digital.hmpps.domainbuild.testsuites

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import uk.gov.justice.digital.hmpps.domainbuild.Domain
import uk.gov.justice.digital.hmpps.domainbuild.apimodel.Spec
import uk.gov.justice.digital.hmpps.domainbuild.domain
import uk.gov.justice.digital.hmpps.domainbuild.suites
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.TestSuite
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.TopLevelPackage
import uk.gov.justice.digital.hmpps.domainbuild.toProjectTestSuites

class ProjectTestSuitesTest {
  private fun model(name: String, testPackageName: String? = null) = domain(name = name, packageName = name, testPackageName = testPackageName, url = "http://localhost")

  private fun suiteOnly(name: String, testPackageName: String) = domain(name = name, packageName = name, testPackageName = testPackageName)

  private fun project(vararg domains: Domain) = domains.toList().toProjectTestSuites("prefix")

  private fun allTestSuites(vararg domains: Domain) = project(*domains).allTestSuites

  @Test
  fun `test task comes first then models with a test package in alphabetical order`() {
    assertThat(allTestSuites(model("b", "b"), model("none"), model("a-b-c", "abc"))).isEqualTo(suites("test", "testABC", "testB"))
  }

  @Test
  fun `only the default test task when no model has separate tests`() {
    assertThat(allTestSuites(model("none"))).isEqualTo(suites("test"))
  }

  @Test
  fun `task name is derived from model name not test package`() {
    val allTestSuites = allTestSuites(
      model("agency-registers", "agency"),
      model("sentencing-adjustments", "sentencing"),
      model("visit-balance", "visitbalances"),
    )

    assertThat(allTestSuites).isEqualTo(suites("test", "testAgencyRegisters", "testSentencingAdjustments", "testVisitBalance"))
  }

  @Test
  fun `a test suite without a model is one of the test suites`() {
    assertThat(allTestSuites(suiteOnly("appointments", "appointments"), model("alerts", "alerts"))).isEqualTo(suites("test", "testAlerts", "testAppointments"))
  }

  @Test
  fun `a project without models has the test suites of its test packages`() {
    val project = project(suiteOnly("appointments", "appointments"))

    assertThat(project.allTestSuites).isEqualTo(suites("test", "testAppointments"))
    assertThat(project.testSuiteOfPackage(TopLevelPackage("appointments"))).isEqualTo(TestSuite("testAppointments"))
    assertThat(project.testSuiteOfPackage(TopLevelPackage("visits"))).isEqualTo(TestSuite.DEFAULT)
  }

  @Test
  fun `the test suite of a spec is the one of the domain with that model, none when it has no test package`() {
    val project = project(model("agency-registers", "agency"), model("nomis-prisoner"), suiteOnly("appointments", "appointments"))

    assertThat(project.testSuiteOfSpec(Spec("agency-registers"))).isEqualTo(TestSuite("testAgencyRegisters"))
    assertThat(project.testSuiteOfSpec(Spec("nomis-prisoner"))).isNull()
    assertThat(project.testSuiteOfSpec(Spec("appointments"))).isNull()
  }

  @Test
  fun `two test suites on one test package are rejected`() {
    assertThatThrownBy { project(model("a", "same"), suiteOnly("b", "same")) }
      .isInstanceOf(IllegalArgumentException::class.java)
      .hasMessageContaining("same")
  }
}
