package uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import uk.gov.justice.digital.hmpps.domainbuild.FilePath
import uk.gov.justice.digital.hmpps.domainbuild.apimodel.ChangedOperation
import uk.gov.justice.digital.hmpps.domainbuild.apimodel.Operation
import uk.gov.justice.digital.hmpps.domainbuild.apimodel.OperationTag
import uk.gov.justice.digital.hmpps.domainbuild.apimodel.SchemaName
import uk.gov.justice.digital.hmpps.domainbuild.apimodel.Spec
import uk.gov.justice.digital.hmpps.domainbuild.apimodel.SpecChanges
import uk.gov.justice.digital.hmpps.domainbuild.domain
import uk.gov.justice.digital.hmpps.domainbuild.sources
import uk.gov.justice.digital.hmpps.domainbuild.suites
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.TestSuite
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.ImportGraph
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.SelectedTestSuite.Fallback
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.SelectedTestSuite.Importing
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.select
import uk.gov.justice.digital.hmpps.domainbuild.toProjectTestSuites

class ImportGraphTest {
  private val prefix = "uk.gov.justice.digital.hmpps.prisonerfromnomismigration"
  private val dir = "uk/gov/justice/digital/hmpps/prisonerfromnomismigration"
  private val modelList = listOf(
    domain(name = "alerts", packageName = "alerts", testPackageName = "alerts", url = "http://localhost"),
    domain(name = "movements", packageName = "movements", testPackageName = "movements", url = "http://localhost"),
    domain(name = "agency-registers", packageName = "agencyregisters", testPackageName = "agency", url = "http://localhost"),
    domain(name = "sentencing-adjustments", packageName = "sentencing.adjustments", testPackageName = "sentencing", url = "http://localhost"),
    domain(name = "court-scheduler", packageName = "courtscheduler", url = "http://localhost"),
    domain(name = "nomis-prisoner", packageName = "nomisprisoner", url = "http://localhost"),
  )
  private val suites = modelList.toProjectTestSuites(prefix)

  private fun path(pkg: String, name: String, root: String = "main") = "src/$root/kotlin/$dir/$pkg/$name.kt"

  private fun source(pkg: String, name: String, body: String = "", root: String = "main") = path(pkg, name, root) to "package $prefix.$pkg\n\n$body"

  private fun graph(vararg sources: Pair<String, String>) = ImportGraph.build(sources(*sources), suites)

  private fun ImportGraph.importingTestSuites(path: String) = importingTestSuitesOf(FilePath(path), suites).associate { it.testSuite.taskName to it }

  private val provider = source("courtsentencing", "CourtSentencingMappingApiService", "class CourtSentencingMappingApiService\nclass Sibling")

  @Test
  fun `a changed file selects the other test suites that import it, but not its siblings`() {
    val graph = graph(
      provider,
      source("movements", "Importer", "import $prefix.courtsentencing.CourtSentencingMappingApiService\n"),
      source("courtsentencing", "Sibling", "class Sibling"),
    )

    assertThat(graph.importingTestSuites(provider.first)).containsOnlyKeys("testMovements")
    assertThat(graph.importingTestSuites(provider.first)["testMovements"]).isEqualTo(Importing(TestSuite("testMovements"), "imports courtsentencing/CourtSentencingMappingApiService.kt"))
    assertThat(graph.importingTestSuites(path("courtsentencing", "Sibling"))).isEmpty()
  }

  @Test
  fun `each importing test suite is listed once, in test suite order, with the reason for its first import`() {
    val graph = graph(
      provider,
      source("movements", "Importer", "import $prefix.courtsentencing.CourtSentencingMappingApiService\nimport $prefix.courtsentencing.*"),
      source("alerts", "Importer", "import $prefix.courtsentencing.*"),
    )

    assertThat(graph.importingTestSuitesOf(FilePath(provider.first), suites)).containsExactly(
      Importing(TestSuite("testAlerts"), "imports package courtsentencing"),
      Importing(TestSuite("testMovements"), "imports courtsentencing/CourtSentencingMappingApiService.kt"),
    )
  }

  @Test
  fun `imports within the same test suite add nothing, and neither do shared packages in either direction`() {
    val graph = graph(
      provider,
      source("courtsentencing", "SameSuite", "import $prefix.courtsentencing.CourtSentencingMappingApiService"),
      source("service", "SharedImporter", "import $prefix.courtsentencing.CourtSentencingMappingApiService\nimport $prefix.alerts.AlertsService"),
      source("alerts", "AlertsService", "class AlertsService"),
      source("helpers", "SharedProvider", "class SharedProvider"),
      source("movements", "Importer", "import $prefix.helpers.SharedProvider"),
    )

    assertThat(graph.importingTestSuites(provider.first)).isEmpty()
    assertThat(graph.importingTestSuites(path("alerts", "AlertsService"))).isEmpty()
    assertThat(graph.importingTestSuites(path("helpers", "SharedProvider"))).isEmpty()
  }

  @Test
  fun `the root application class is neither an importer nor imported`() {
    val graph = graph(
      "src/main/kotlin/$dir/App.kt" to "package $prefix\n\nclass App",
      "src/main/kotlin/$dir/Other.kt" to "package $prefix\n\nimport $prefix.courtsentencing.CourtSentencingMappingApiService\nimport $prefix.App\n",
      provider,
      source("movements", "Importer", "import $prefix.App"),
    )

    assertThat(graph.importingTestSuites(provider.first)).isEmpty()
  }

  @Test
  fun `nested imports resolve to the outer declaration`() {
    val graph = graph(
      source("courtsentencing", "Outer", "enum class Outer { A }"),
      source("alerts", "Importer", "import $prefix.courtsentencing.Outer.A\n"),
      source("courtsentencing", "Other", "class Other"),
    )

    assertThat(graph.importingTestSuites(path("courtsentencing", "Outer"))).containsOnlyKeys("testAlerts")
    assertThat(graph.importingTestSuites(path("courtsentencing", "Other"))).isEmpty()
  }

  @Test
  fun `a wildcard import makes every file in the package select the importing test suite`() {
    val graph = graph(
      provider,
      source("movements", "Importer", "import $prefix.courtsentencing.*"),
    )

    assertThat(graph.importingTestSuites(provider.first)["testMovements"]).isEqualTo(Importing(TestSuite("testMovements"), "imports package courtsentencing"))
    assertThat(graph.importingTestSuites(path("courtsentencing", "Sibling"))).containsOnlyKeys("testMovements")
  }

  @Test
  fun `an unresolved import selects the importing test suite for any changed file in the package, existing or deleted`() {
    val graph = graph(
      provider,
      // the declaration regexes miss an annotation with a qualified name
      source("courtsentencing", "Annotated", "@kotlin.Suppress(\"unused\") class Annotated"),
      source("movements", "Importer", "import $prefix.courtsentencing.Deleted"),
      source("alerts", "Importer", "import $prefix.courtsentencing.CourtSentencingMappingApiService"),
      source("agency", "Importer", "import $prefix.courtsentencing.Annotated"),
    )

    assertThat(graph.importingTestSuites(path("courtsentencing", "Deleted"))).containsOnlyKeys("testMovements", "testAgencyRegisters")
    assertThat(graph.importingTestSuites(path("courtsentencing", "Annotated"))).containsOnlyKeys("testMovements", "testAgencyRegisters")
    assertThat(graph.importingTestSuites(provider.first)).containsOnlyKeys("testAlerts", "testMovements", "testAgencyRegisters")
    assertThat(graph.importingTestSuites(provider.first)["testMovements"]).isEqualTo(Importing(TestSuite("testMovements"), "imports package courtsentencing"))
  }

  @Test
  fun `imports between different packages of the same test suite add nothing`() {
    val graph = graph(
      source("health", "Provider", "class Provider"),
      source("incentives", "Importer", "import $prefix.health.Provider\nimport $prefix.health.Deleted\nimport $prefix.health.*"),
    )

    assertThat(graph.importingTestSuites(path("health", "Provider"))).isEmpty()
    assertThat(graph.importingTestSuites(path("health", "Deleted"))).isEmpty()
  }

  @Test
  fun `unresolved imports of shared packages and of other libraries are ignored`() {
    val graph = graph(
      source("movements", "Importer", "import $prefix.service.Gone\nimport org.springframework.stereotype.Service\nimport java.util.*"),
    )

    assertThat(graph.importingTestSuites(path("service", "Gone"))).isEmpty()
    assertThat(graph.importingTestSuites(path("courtsentencing", "Gone"))).isEmpty()
  }

  @Test
  fun `a changed non kotlin file is not looked up`() {
    val graph = graph(provider, source("movements", "Importer", "import $prefix.courtsentencing.*"))

    assertThat(graph.importingTestSuites("src/main/kotlin/$dir/courtsentencing/notes.txt")).isEmpty()
  }

  @Test
  fun `a spec selects the test suites that import its generated models and apis`() {
    val graph = graph(
      source("movements", "Importer", "import $prefix.courtscheduler.model.Appearance\nimport $prefix.courtscheduler.api.Api.Nested"),
      source("sentencing", "Adjustments", "import $prefix.sentencing.adjustments.model.Adjustment"),
      source("agency", "Agency", "import $prefix.agencyregisters.model.*"),
      source("courtsentencing", "Other", "import $prefix.agencyregisters.api.AgencyApi"),
    )

    assertThat(graph.importingTestSuites("openapi-specs/court-scheduler-api-docs.json")).containsOnlyKeys("testMovements")
    assertThat(graph.importingTestSuites("openapi-generator-ignore-court-scheduler")).containsOnlyKeys("testMovements")
    assertThat(graph.importingTestSuites("openapi-specs/sentencing-adjustments-api-docs.json")).containsOnlyKeys("testSentencingAdjustments")
    assertThat(graph.importingTestSuites("openapi-specs/agency-registers-api-docs.json")).containsOnlyKeys("testAgencyRegisters", "test")
  }

  @Test
  fun `a package whose name only starts with a generated package name is not the generated package`() {
    val graph = graph(source("movements", "Importer", "import $prefix.courtscheduler.modelling.Thing"))

    assertThat(graph.importingTestSuites("openapi-specs/court-scheduler-api-docs.json")).isEmpty()
  }

  @Test
  fun `a name declared by a source file in a generated package is resolved to that file, not the spec`() {
    val extra = path("courtscheduler/model", "Extra")
    val graph = graph(
      extra to "package $prefix.courtscheduler.model\n\nclass Extra",
      source("movements", "Importer", "import $prefix.courtscheduler.model.Extra"),
    )

    assertThat(graph.importingTestSuites(extra)).containsOnlyKeys("testMovements")
    assertThat(graph.importingTestSuites("openapi-specs/court-scheduler-api-docs.json")).isEmpty()
  }

  @Test
  fun `a wildcard import of a generated package selects the importing test suite for the spec and for source files in the package`() {
    val extra = path("courtscheduler/model", "Extra")
    val graph = graph(
      extra to "package $prefix.courtscheduler.model\n\nclass Extra",
      source("movements", "Importer", "import $prefix.courtscheduler.model.*"),
    )

    assertThat(graph.importingTestSuites(extra)).containsOnlyKeys("testMovements")
    assertThat(graph.importingTestSuites("openapi-specs/court-scheduler-api-docs.json")).containsOnlyKeys("testMovements")
  }

  @Test
  fun `a spec for a model with its own test suite also selects its importers elsewhere`() {
    val graph = graph(
      source("agency", "Agency", "import $prefix.agencyregisters.model.Agency"),
      source("alerts", "Importer", "import $prefix.agencyregisters.model.Agency"),
    )

    assertThat(graph.importingTestSuites("openapi-specs/agency-registers-api-docs.json")).containsOnlyKeys("testAgencyRegisters", "testAlerts")
  }

  @Test
  fun `a spec with no importers falls back to test, but only when it has its own test suite`() {
    val graph = graph(source("alerts", "Importer", "class Importer"))

    assertThat(graph.importingTestSuites("openapi-specs/agency-registers-api-docs.json")).containsOnlyKeys("test")
    assertThat(graph.importingTestSuites("openapi-specs/court-scheduler-api-docs.json")).isEmpty()
  }

  @Test
  fun `shared specs and specs without a model add nothing`() {
    val graph = graph(source("movements", "Importer", "import $prefix.nomisprisoner.model.Thing\nimport $prefix.unknown.model.Thing"))

    assertThat(graph.importingTestSuites("openapi-specs/nomis-prisoner-api-docs.json")).isEmpty()
    assertThat(graph.importingTestSuites("openapi-specs/unknown-api-docs.json")).isEmpty()
  }

  private fun changes(schemas: List<String> = emptyList(), tags: List<String> = emptyList()) = SpecChanges(
    Spec("nomis-prisoner"),
    schemas.map(::SchemaName).toSet(),
    tags.mapIndexed { i, tag -> ChangedOperation(Operation("GET", "/$i"), setOf(OperationTag(tag))) },
  )

  @Test
  fun `a changed schema selects the test suites importing its generated model, or the whole model package`() {
    val graph = graph(
      source("movements", "Importer", "import $prefix.nomisprisoner.model.Changed"),
      source("alerts", "Importer", "import $prefix.nomisprisoner.model.Unchanged\nimport $prefix.courtscheduler.model.Changed"),
      source("agency", "Importer", "import $prefix.nomisprisoner.model.Changed.Nested"),
      source("sentencing", "Importer", "import $prefix.nomisprisoner.model.*"),
    )

    assertThat(graph.importingTestSuitesOfChanges(changes(schemas = listOf("Changed")))).containsExactly(
      Importing(TestSuite("testAgencyRegisters"), "imports schema Changed"),
      Importing(TestSuite("testMovements"), "imports schema Changed"),
      Importing(TestSuite("testSentencingAdjustments"), "imports schema Changed"),
    )
  }

  @Test
  fun `a changed operation selects the test suites importing the api of its tag, including nested imports`() {
    val graph = graph(
      source("movements", "Importer", "import $prefix.nomisprisoner.api.PrisonersResourceApi.NomisType"),
      source("alerts", "Importer", "import $prefix.nomisprisoner.api.OtherResourceApi\nimport $prefix.courtscheduler.api.PrisonersResourceApi"),
    )

    assertThat(graph.importingTestSuitesOfChanges(changes(tags = listOf("prisoners-resource")))).containsExactly(
      Importing(TestSuite("testMovements"), "imports API PrisonersResourceApi"),
    )
  }

  @Test
  fun `a test suite importing several changed classes lists the first few in its reason`() {
    val graph = graph(
      source("movements", "Importer", "import $prefix.nomisprisoner.model.A\nimport $prefix.nomisprisoner.model.B\nimport $prefix.nomisprisoner.model.C\nimport $prefix.nomisprisoner.model.D"),
    )

    assertThat(graph.importingTestSuitesOfChanges(changes(schemas = listOf("A", "B", "C", "D")))).containsExactly(
      Importing(TestSuite("testMovements"), "imports schema A, schema B, schema C and 1 more"),
    )
  }

  @Test
  fun `a shared package importing a changed schema or api selects test, and not every test suite`() {
    val graph = graph(
      source("service", "Mapper", "import $prefix.nomisprisoner.model.Changed\nimport $prefix.nomisprisoner.api.ChangedApi\nimport $prefix.nomisprisoner.model.Other"),
      source("movements", "Importer", "import $prefix.nomisprisoner.model.Unrelated"),
    )

    assertThat(graph.importingTestSuitesOfChanges(changes(schemas = listOf("Changed"), tags = listOf("changed")))).containsExactly(
      Fallback(TestSuite.DEFAULT, "a shared package imports schema Changed, API ChangedApi"),
    )
  }

  @Test
  fun `test is listed once, as an importer, when the default test suite and a shared package both import a change`() {
    val graph = graph(
      source("service", "Mapper", "import $prefix.nomisprisoner.model.Changed"),
      source("incentives", "Importer", "import $prefix.nomisprisoner.model.Changed"),
    )

    assertThat(graph.importingTestSuitesOfChanges(changes(schemas = listOf("Changed")))).containsExactly(
      Importing(TestSuite.DEFAULT, "imports schema Changed"),
    )
  }

  @Test
  fun `changes that nothing imports select test`() {
    val graph = graph(source("movements", "Importer", "import $prefix.nomisprisoner.model.Unrelated"))

    assertThat(graph.importingTestSuitesOfChanges(changes(schemas = listOf("Changed"), tags = listOf("changed")))).containsExactly(
      Fallback(TestSuite.DEFAULT, "no importers of schema Changed, API ChangedApi found"),
    )
  }
}
