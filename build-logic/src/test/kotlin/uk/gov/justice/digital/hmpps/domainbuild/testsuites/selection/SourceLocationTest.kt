package uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import uk.gov.justice.digital.hmpps.domainbuild.FilePath
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.TopLevelPackage
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.SourceLocation

class SourceLocationTest {
  private val prefix = "uk.gov.justice.digital.hmpps.app"

  private fun locationOf(path: String) = SourceLocation.of(FilePath(path), prefix)

  @Test
  fun `a main or test source below the prefix is located relative to the prefix directory`() {
    assertThat(locationOf("src/main/kotlin/uk/gov/justice/digital/hmpps/app/alerts/Alert.kt")).isEqualTo(SourceLocation("alerts/Alert.kt"))
    assertThat(locationOf("src/test/kotlin/uk/gov/justice/digital/hmpps/app/alerts/AlertTest.kt")).isEqualTo(SourceLocation("alerts/AlertTest.kt"))
  }

  @Test
  fun `a path outside the source roots or the prefix directory has no location`() {
    assertThat(locationOf("README.md")).isNull()
    assertThat(locationOf("src/main/resources/uk/gov/justice/digital/hmpps/app/alerts/a.json")).isNull()
    assertThat(locationOf("src/main/kotlin/uk/gov/justice/digital/hmpps/other/alerts/Alert.kt")).isNull()
    assertThat(locationOf("src/main/kotlin/uk/gov/justice/digital/hmpps/app/")).isNull()
    assertThat(locationOf("build/src/main/kotlin/uk/gov/justice/digital/hmpps/app/alerts/Alert.kt")).isNull()
  }

  @Test
  fun `the top-level package is the first directory below the prefix, and null for the prefix package itself`() {
    assertThat(SourceLocation("alerts/service/AlertService.kt").topLevelPackage).isEqualTo(TopLevelPackage("alerts"))
    assertThat(SourceLocation("App.kt").topLevelPackage).isNull()
  }
}
