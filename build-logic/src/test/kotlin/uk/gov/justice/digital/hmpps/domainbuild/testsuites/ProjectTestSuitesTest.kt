package uk.gov.justice.digital.hmpps.domainbuild.testsuites

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import uk.gov.justice.digital.hmpps.domainbuild.Domain
import uk.gov.justice.digital.hmpps.domainbuild.apimodel.Spec
import uk.gov.justice.digital.hmpps.domainbuild.domain
import uk.gov.justice.digital.hmpps.domainbuild.suites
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
    assertThat(project.testSuiteOfPackage(DomainPackage("appointments"))).isEqualTo(TestSuite("testAppointments"))
    assertThat(project.testSuiteOfPackage(DomainPackage("visits"))).isEqualTo(TestSuite.DEFAULT)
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

  @Test
  fun `a test package inside another test package is rejected`() {
    assertThatThrownBy { project(suiteOnly("movements", "movements"), suiteOnly("movements-taps", "movements.taps")) }
      .isInstanceOf(IllegalArgumentException::class.java)
      .hasMessageContaining("movements.taps")
      .hasMessageContaining("movements")
  }

  @Test
  fun `a domain package is the longest test package containing the package, else its top-level package`() {
    val project = project(suiteOnly("movements-taps", "movements.taps"), suiteOnly("movements-court", "movements.court"), suiteOnly("alerts", "alerts"))

    assertThat(project.domainPackageOf("movements.taps")).isEqualTo(DomainPackage("movements.taps"))
    assertThat(project.domainPackageOf("movements.taps.nested.deeper")).isEqualTo(DomainPackage("movements.taps"))
    assertThat(project.domainPackageOf("movements")).isEqualTo(DomainPackage("movements"))
    assertThat(project.domainPackageOf("movements.other")).isEqualTo(DomainPackage("movements"))
    assertThat(project.domainPackageOf("alerts.service")).isEqualTo(DomainPackage("alerts"))
    assertThat(project.domainPackageOf("health.a.b")).isEqualTo(DomainPackage("health"))
  }

  @Test
  fun `a test suite of a nested test package is found by its domain package`() {
    val project = project(suiteOnly("movements-taps", "movements.taps"))

    assertThat(project.testSuiteOfPackage(DomainPackage("movements.taps"))).isEqualTo(TestSuite("testMovementsTaps"))
    assertThat(project.testSuiteOfPackage(DomainPackage("movements"))).isEqualTo(TestSuite.DEFAULT)
  }

  @Test
  fun `the test suite running a package is that of the longest test package containing it, else test`() {
    val project = project(suiteOnly("movements-taps", "movements.taps"), suiteOnly("alerts", "alerts"))

    assertThat(project.testSuiteRunning("prefix.alerts")).isEqualTo(TestSuite("testAlerts"))
    assertThat(project.testSuiteRunning("prefix.movements.taps.nested")).isEqualTo(TestSuite("testMovementsTaps"))
    assertThat(project.testSuiteRunning("prefix.movements")).isEqualTo(TestSuite.DEFAULT)
    assertThat(project.testSuiteRunning("prefix.movements.court")).isEqualTo(TestSuite.DEFAULT)
    assertThat(project.testSuiteRunning("other.alerts")).isEqualTo(TestSuite.DEFAULT)
    assertThat(project.testSuiteRunning("prefix")).isEqualTo(TestSuite.DEFAULT)
    assertThat(project.testSuiteRunning(null)).isEqualTo(TestSuite.DEFAULT)
  }

  @Test
  fun `the test suites below a package are those of the test packages inside it, in order`() {
    val project = project(suiteOnly("movements-taps", "movements.taps"), suiteOnly("movements-court", "movements.court"), suiteOnly("alerts", "alerts"))

    assertThat(project.testSuitesBelow(DomainPackage("movements"))).isEqualTo(suites("testMovementsCourt", "testMovementsTaps"))
    assertThat(project.testSuitesBelow(DomainPackage("movements.taps"))).isEmpty()
    assertThat(project.testSuitesBelow(DomainPackage("alerts"))).isEmpty()
    assertThat(project.testSuitesBelow(DomainPackage("move"))).isEmpty()
  }
}
