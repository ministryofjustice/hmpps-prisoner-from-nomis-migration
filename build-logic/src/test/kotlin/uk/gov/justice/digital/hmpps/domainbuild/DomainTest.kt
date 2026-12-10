package uk.gov.justice.digital.hmpps.domainbuild

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import uk.gov.justice.digital.hmpps.domainbuild.apimodel.ModelConfiguration
import uk.gov.justice.digital.hmpps.domainbuild.apimodel.Spec
import uk.gov.justice.digital.hmpps.domainbuild.apimodel.spec
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.TestConfiguration
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.TestSuite

class DomainTest {
  @Test
  fun `a url alone declares a model and no test suite`() {
    val domain = domain(name = "nomis-prisoner", packageName = "nomisprisoner", url = "http://localhost", models = "A,B", hasProductionVersion = false)

    assertThat(domain.model).isEqualTo(
      ModelConfiguration(name = "nomis-prisoner", packageName = "nomisprisoner", url = "http://localhost", models = "A,B", hasProductionVersion = false),
    )
    assertThat(domain.test).isNull()
  }

  @Test
  fun `a test package alone declares a test suite that owns no spec`() {
    val domain = domain(name = "appointments", packageName = "appointments", testPackageName = "appointments")

    assertThat(domain.model).isNull()
    assertThat(domain.test).isEqualTo(TestConfiguration(name = "appointments", testPackageName = "appointments"))
    assertThat(domain.test?.spec).isNull()
  }

  @Test
  fun `a url and a test package declare a model and a test suite that owns the model's spec`() {
    val domain = domain(name = "agency-registers", packageName = "agencyregisters", testPackageName = "agency", url = "http://localhost")

    assertThat(domain.model?.name).isEqualTo("agency-registers")
    assertThat(domain.test).isEqualTo(TestConfiguration(name = "agency-registers", testPackageName = "agency", modelName = "agency-registers"))
    assertThat(domain.test?.spec).isEqualTo(Spec("agency-registers"))
  }

  @Test
  fun `the test task is named after the domain, not its test package`() {
    val test = domain(name = "agency-registers", packageName = "agencyregisters", testPackageName = "agency").test

    assertThat(test?.toTestTaskName()).isEqualTo("testAgencyRegisters")
    assertThat(test?.testSuite).isEqualTo(TestSuite("testAgencyRegisters"))
  }

  @Test
  fun `a domain with neither a url nor a test package does nothing so is rejected`() {
    assertThatThrownBy { domain(name = "nothing", packageName = "nothing") }
      .isInstanceOf(IllegalArgumentException::class.java)
      .hasMessageContaining("nothing")
      .hasMessageContaining("url")
      .hasMessageContaining("testPackageName")
  }
}
