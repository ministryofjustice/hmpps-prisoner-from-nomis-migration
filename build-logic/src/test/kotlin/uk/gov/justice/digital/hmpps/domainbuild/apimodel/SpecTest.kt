package uk.gov.justice.digital.hmpps.domainbuild.apimodel

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import uk.gov.justice.digital.hmpps.domainbuild.FilePath

class SpecTest {
  @Test
  fun `a spec has its spec file and ignore file in their own places`() {
    assertThat(Spec("alerts").specFile).isEqualTo(FilePath("openapi-specs/alerts-api-docs.json"))
    assertThat(Spec("alerts").ignoreFile).isEqualTo(FilePath("openapi-ignores/alerts"))
  }

  @Test
  fun `the spec of a path is found from its spec file or ignore file only`() {
    assertThat(Spec.of(FilePath("openapi-specs/nomis-prisoner-api-docs.json"))).isEqualTo(Spec("nomis-prisoner"))
    assertThat(Spec.of(FilePath("openapi-ignores/nomis-prisoner"))).isEqualTo(Spec("nomis-prisoner"))
    assertThat(Spec.of(FilePath("openapi-generator-ignore-nomis-prisoner"))).isNull()
    assertThat(Spec.of(FilePath("build.gradle.kts"))).isNull()
  }
}
