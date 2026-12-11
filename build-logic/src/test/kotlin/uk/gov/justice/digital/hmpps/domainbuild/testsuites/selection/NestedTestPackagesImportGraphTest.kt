package uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import uk.gov.justice.digital.hmpps.domainbuild.FilePath
import uk.gov.justice.digital.hmpps.domainbuild.modelDomain
import uk.gov.justice.digital.hmpps.domainbuild.sources
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.TestSuite
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.SelectedTestSuite.Importing
import uk.gov.justice.digital.hmpps.domainbuild.toProjectTestSuites

// Test suites that are sub-packages of one top-level package, such as movements.taps.
class NestedTestPackagesImportGraphTest {
  private val prefix = "uk.gov.justice.digital.hmpps.prisonerfromnomismigration"
  private val dir = "uk/gov/justice/digital/hmpps/prisonerfromnomismigration"
  private val suites = listOf(
    modelDomain("court-scheduler", testPackageName = "movements.court"),
    modelDomain("person-location", testPackageName = "movements.personlocation"),
    modelDomain("taps", testPackageName = "movements.taps"),
  ).toProjectTestSuites(prefix)

  private fun path(pkg: String, name: String) = "src/main/kotlin/$dir/${pkg.replace('.', '/')}/$name.kt"

  private fun source(pkg: String, name: String, body: String = "") = path(pkg, name) to "package $prefix.$pkg\n\n$body"

  private fun graph(vararg sources: Pair<String, String>) = ImportGraph.build(sources(*sources), suites)

  private fun ImportGraph.importingTestSuites(path: String) = importingTestSuitesOf(FilePath(path), suites).associate { it.testSuite.taskName to it }

  private val courtService = source("movements.court", "CourtService", "class CourtService")
  private val tapService = source("movements.taps", "TapService", "class TapService")

  @Test
  fun `a file imported from another sub-package selects only the importing sub-package's test suite`() {
    val graph = graph(
      courtService,
      tapService,
      source("movements.personlocation", "Importer", "import $prefix.movements.court.CourtService\n"),
    )

    assertThat(graph.importingTestSuites(courtService.first)).containsOnlyKeys("testPersonLocation")
    assertThat(graph.importingTestSuites(courtService.first)["testPersonLocation"])
      .isEqualTo(Importing(TestSuite("testPersonLocation"), "imports movements/court/CourtService.kt"))
    assertThat(graph.importingTestSuites(tapService.first)).isEmpty()
  }

  @Test
  fun `a wildcard import covers only the sub-package it names`() {
    val graph = graph(
      courtService,
      tapService,
      source("movements.personlocation", "Importer", "import $prefix.movements.court.*"),
    )

    assertThat(graph.importingTestSuites(courtService.first)["testPersonLocation"])
      .isEqualTo(Importing(TestSuite("testPersonLocation"), "imports package movements.court"))
    assertThat(graph.importingTestSuites(tapService.first)).isEmpty()
  }

  @Test
  fun `an unresolved import covers only the sub-package it names`() {
    val graph = graph(
      courtService,
      tapService,
      source("movements.personlocation", "Importer", "import $prefix.movements.court.Deleted"),
    )

    assertThat(graph.importingTestSuites(path("movements.court", "Deleted"))).containsOnlyKeys("testPersonLocation")
    assertThat(graph.importingTestSuites(path("movements.taps", "Deleted"))).isEmpty()
  }

  @Test
  fun `a file in a sub-package without a test suite counts as part of the parent package`() {
    val graph = graph(
      source("movements.release", "ReleaseService", "class ReleaseService"),
      source("movements.taps", "Importer", "import $prefix.movements.release.ReleaseService"),
    )

    assertThat(graph.importingTestSuites(path("movements.release", "ReleaseService"))).containsOnlyKeys("testTaps")
  }

  @Test
  fun `a file in the parent package is selected by the test suites that import it`() {
    val base = source("movements", "IntegrationTestBase", "abstract class IntegrationTestBase")
    val graph = graph(
      base,
      source("movements.taps", "TapTest", "import $prefix.movements.IntegrationTestBase"),
      source("movements.court", "CourtTest", "import $prefix.movements.*"),
    )

    assertThat(graph.importingTestSuites(base.first)).containsOnlyKeys("testTaps", "testCourtScheduler")
  }

  @Test
  fun `a file in the default test suite that imports a parent-package file selects the default test suite`() {
    val base = source("movements", "IntegrationTestBase", "abstract class IntegrationTestBase")
    val graph = graph(base, source("health", "HealthTest", "import $prefix.movements.IntegrationTestBase"))

    assertThat(graph.importingTestSuites(base.first)).containsOnlyKeys("test")
  }

  @Test
  fun `what a file in the parent package imports selects no test suite when the imported file changes`() {
    val graph = graph(
      courtService,
      tapService,
      source("movements", "IntegrationTestBase", "import $prefix.movements.court.CourtService\nimport $prefix.movements.taps.*"),
    )

    assertThat(graph.importingTestSuites(courtService.first)).isEmpty()
    assertThat(graph.importingTestSuites(tapService.first)).isEmpty()
  }
}
