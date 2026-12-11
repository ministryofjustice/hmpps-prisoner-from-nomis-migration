package uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import uk.gov.justice.digital.hmpps.domainbuild.FilePath
import uk.gov.justice.digital.hmpps.domainbuild.domain
import uk.gov.justice.digital.hmpps.domainbuild.modelDomain
import uk.gov.justice.digital.hmpps.domainbuild.suites
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.TestSuite
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.Impact.AllTestSuites
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.Impact.NoTestSuites
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.Impact.SelectedTestSuites
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.SelectedTestSuite.Own
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.classify
import uk.gov.justice.digital.hmpps.domainbuild.toProjectTestSuites

class PathRulesTest {
  private val prefix = "uk.gov.justice.digital.hmpps.prisonerfromnomismigration"
  private val base = "uk/gov/justice/digital/hmpps/prisonerfromnomismigration"
  private val modelList = listOf(
    domain(name = "agency-registers", packageName = "agencyregisters", testPackageName = "agency", url = "http://localhost"),
    domain(name = "sentencing-adjustments", packageName = "sentencing.adjustments", testPackageName = "sentencing", url = "http://localhost"),
    domain(name = "visit-balance", packageName = "visit.balance", testPackageName = "visitbalances", url = "http://localhost"),
    domain(name = "alerts", packageName = "alerts", testPackageName = "alerts", url = "http://localhost"),
    domain(name = "property", packageName = "property", url = "http://localhost"),
    domain(name = "nomis-prisoner", packageName = "nomisprisoner", url = "http://localhost"),
    domain(name = "nomis-mapping-service", packageName = "nomismappings", url = "http://localhost"),
    modelDomain("taps", testPackageName = "movements.taps"),
    modelDomain("court-scheduler", testPackageName = "movements.court"),
  )
  private val suites = modelList.toProjectTestSuites(prefix)

  private val unclassified = AllTestSuites("unclassified, runs everything")

  private fun impact(path: String) = classify(FilePath(path.replace("<base>", base)), suites).impact

  @ParameterizedTest
  @CsvSource(
    ".github/workflows/nightly_tests.yml",
    ".github/dependabot.yml",
    "helm_deploy/values-dev.yaml",
    "doc/design.puml",
    "README.md",
    "src/main/kotlin/<base>/alerts/README.md",
    "LICENSE",
    ".snyk",
    "sonar-project.properties",
    "Dockerfile",
    "applicationinsights.dev.json",
    "check-api-docs.bash",
    "setup-test-executor.sh",
    ".gitignore",
    "docker-compose-test.yml",
    "openapi-specs/nomis-sync-api-docs.json",
    "openapi-generator-ignore-nomis-sync",
  )
  fun `paths that cannot affect the tests`(path: String) {
    assertThat(impact(path)).isInstanceOf(NoTestSuites::class.java)
  }

  @ParameterizedTest
  @CsvSource(
    ".github/workflows/setup_test_matrix.yml",
    ".github/workflows/pipeline.yml",
    "src/main/kotlin/<base>/service/Thing.kt",
    "src/test/kotlin/<base>/helpers/Thing.kt",
    "src/test/kotlin/<base>/helper/Thing.kt",
    "src/main/kotlin/<base>/config/Thing.kt",
    "src/main/kotlin/<base>/data/Thing.kt",
    "src/main/kotlin/<base>/listeners/Thing.kt",
    "src/test/kotlin/<base>/integration/Thing.kt",
    "src/main/kotlin/<base>/persistence/Thing.kt",
    "src/test/kotlin/<base>/wiremock/Thing.kt",
    "src/main/kotlin/<base>/nomisprisoner/Thing.kt",
    "src/main/kotlin/<base>/nomismappings/Thing.kt",
    "src/main/kotlin/<base>/HmppsPrisonerFromNomisMigration.kt",
    "src/main/resources/application.yml",
    "src/main/resources/README.md",
    "src/test/resources/logback-test.xml",
    "build.gradle.kts",
    "settings.gradle.kts",
    "gradle/libs.versions.toml",
    "gradle.properties",
    "gradlew",
    "gradlew.bat",
    ".java-version",
    "build-logic/build.gradle.kts",
    "openapi-specs/nomis-prisoner-api-docs.json",
    "openapi-specs/nomis-mapping-service-api-docs.json",
    "openapi-generator-ignore-nomis-prisoner",
    "openapi-generator-ignore-nomis-mapping-service",
  )
  fun `paths that affect every test suite`(path: String) {
    assertThat(impact(path)).isInstanceOf(AllTestSuites::class.java).isNotEqualTo(unclassified)
  }

  @ParameterizedTest
  @CsvSource(
    "src/main/kotlin/<base>/alerts/AlertsService.kt,testAlerts",
    "src/test/kotlin/<base>/alerts/AlertsTest.kt,testAlerts",
    "src/test/kotlin/<base>/agency/AgencyTest.kt,testAgencyRegisters",
    "src/main/kotlin/<base>/sentencing/Thing.kt,testSentencingAdjustments",
    "src/main/kotlin/<base>/visitbalances/Thing.kt,testVisitBalance",
    "src/main/kotlin/<base>/health/Thing.kt,test",
    "src/main/kotlin/<base>/movements/taps/TapService.kt,testTaps",
    "src/test/kotlin/<base>/movements/court/nested/CourtTest.kt,testCourtScheduler",
    "openapi-specs/alerts-api-docs.json,testAlerts",
    "openapi-generator-ignore-alerts,testAlerts",
    "openapi-specs/agency-registers-api-docs.json,testAgencyRegisters",
    "openapi-generator-ignore-visit-balance,testVisitBalance",
    "openapi-specs/property-api-docs.json,test",
  )
  fun `paths that affect one test suite`(path: String, task: String) {
    assertThat(impact(path)).isInstanceOfSatisfying(SelectedTestSuites::class.java) {
      assertThat(it.testSuites).containsExactly(Own(TestSuite(task)))
    }
  }

  @ParameterizedTest
  @CsvSource(
    "src/main/kotlin/<base>/movements/MovementHelpers.kt",
    "src/test/kotlin/<base>/movements/MovementsIntegrationTestBase.kt",
    "src/main/kotlin/<base>/movements/release/Thing.kt",
  )
  fun `a file in a package with test suites below it but none of its own affects all of them`(path: String) {
    assertThat(impact(path)).isInstanceOfSatisfying(SelectedTestSuites::class.java) {
      assertThat(it.testSuites).containsExactly(Own(TestSuite("testCourtScheduler")), Own(TestSuite("testTaps")))
    }
  }

  @ParameterizedTest
  @CsvSource(
    "src/main/kotlin/org/openapitools/client/infrastructure/ApiClient.kt",
    "src/main/kotlin/other/Thing.kt",
    "dps-gradle-spring-boot-suppressions.xml",
  )
  fun `anything else is unclassified`(path: String) {
    assertThat(impact(path)).isEqualTo(unclassified)
  }

  @ParameterizedTest
  @CsvSource(
    "helm_deploy/values-dev.yaml,helm_deploy",
    "src/main/kotlin/<base>/alerts/AlertsService.kt,alerts",
    "something-new.txt,unclassified",
  )
  fun `every file gets a reason`(path: String, expected: String) {
    assertThat(impact(path).rule).containsIgnoringCase(expected)
  }
}
