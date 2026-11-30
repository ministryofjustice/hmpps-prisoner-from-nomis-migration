package uk.gov.justice.digital.hmpps.testselection

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class ImportGraphTest {
  private val prefix = "uk.gov.justice.digital.hmpps.prisonerfromnomismigration"
  private val dir = "uk/gov/justice/digital/hmpps/prisonerfromnomismigration"
  private val models = listOf(
    ModelConfiguration(name = "alerts", packageName = "alerts", testPackageName = "alerts", url = "http://localhost"),
    ModelConfiguration(name = "movements", packageName = "movements", testPackageName = "movements", url = "http://localhost"),
    ModelConfiguration(name = "agency-registers", packageName = "agencyregisters", testPackageName = "agency", url = "http://localhost"),
    ModelConfiguration(name = "sentencing-adjustments", packageName = "sentencing.adjustments", testPackageName = "sentencing", url = "http://localhost"),
    ModelConfiguration(name = "court-scheduler", packageName = "courtscheduler", url = "http://localhost"),
    ModelConfiguration(name = "drug-testing", packageName = "drugtesting", url = "http://localhost"),
    ModelConfiguration(name = "nomis-prisoner", packageName = "nomisprisoner", url = "http://localhost"),
  )

  private fun path(pkg: String, name: String, root: String = "main") = "src/$root/kotlin/$dir/$pkg/$name.kt"

  private fun source(pkg: String, name: String, body: String = "", root: String = "main") = path(pkg, name, root) to "package $prefix.$pkg\n\n$body"

  private fun graph(vararg sources: Pair<String, String>) = buildImportGraph(mapOf(*sources), models, prefix)

  private fun ImportGraph.extras(path: String) = consumersOf(path, models, prefix).associate { it.suite to it.why }

  private val provider = source("courtsentencing", "CourtSentencingMappingApiService", "class CourtSentencingMappingApiService\nclass Sibling")

  @Test
  fun `a changed file selects the other suites that import it, but not its siblings`() {
    val graph = graph(
      provider,
      source("movements", "Consumer", "import $prefix.courtsentencing.CourtSentencingMappingApiService\n"),
      source("courtsentencing", "Sibling", "class Sibling"),
    )

    assertThat(graph.extras(provider.first)).containsOnlyKeys("testMovements")
    assertThat(graph.extras(provider.first)["testMovements"]).isEqualTo("imports courtsentencing/CourtSentencingMappingApiService.kt")
    assertThat(graph.extras(path("courtsentencing", "Sibling"))).isEmpty()
  }

  @Test
  fun `imports within the same suite add nothing, and neither do shared packages in either direction`() {
    val graph = graph(
      provider,
      source("courtsentencing", "SameSuite", "import $prefix.courtsentencing.CourtSentencingMappingApiService"),
      source("service", "SharedConsumer", "import $prefix.courtsentencing.CourtSentencingMappingApiService"),
      source("helpers", "SharedProvider", "class SharedProvider"),
      source("movements", "Consumer", "import $prefix.helpers.SharedProvider"),
    )

    assertThat(graph.extras(provider.first)).isEmpty()
    assertThat(graph.extras(path("helpers", "SharedProvider"))).isEmpty()
  }

  @Test
  fun `the root application class is neither a consumer nor a provider`() {
    val graph = graph(
      "src/main/kotlin/$dir/App.kt" to "package $prefix\n\nclass App",
      "src/main/kotlin/$dir/Other.kt" to "package $prefix\n\nimport $prefix.courtsentencing.CourtSentencingMappingApiService\nimport $prefix.App\n",
      provider,
      source("movements", "Consumer", "import $prefix.App"),
    )

    assertThat(graph.extras(provider.first)).isEmpty()
  }

  @Test
  fun `nested imports resolve to the outer declaration, and aliases are ignored`() {
    val graph = graph(
      source("courtsentencing", "Outer", "enum class Outer { A }"),
      source("alerts", "Consumer", "import $prefix.courtsentencing.Outer.A as Renamed\n"),
      source("courtsentencing", "Other", "class Other"),
    )

    assertThat(graph.extras(path("courtsentencing", "Outer"))).containsOnlyKeys("testAlerts")
    assertThat(graph.extras(path("courtsentencing", "Other"))).isEmpty()
  }

  @Test
  fun `top level functions, properties, type aliases and extension functions resolve to their file`() {
    val graph = graph(
      source("courtsentencing", "Functions", "fun helper() = 1\nfun <T> List<T>.extension() = this\ntypealias Alias = String\nval constant = 1\n@Suppress(\"x\") internal data class Data(val a: Int)"),
      source("alerts", "Consumer", listOf("helper", "extension", "Alias", "constant", "Data").joinToString("\n") { "import $prefix.courtsentencing.$it" }),
      source("courtsentencing", "Unrelated", "class Unrelated"),
    )

    assertThat(graph.extras(path("courtsentencing", "Functions"))).containsOnlyKeys("testAlerts")
    assertThat(graph.extras(path("courtsentencing", "Unrelated"))).isEmpty()
  }

  @Test
  fun `a wildcard import makes every file in the package select the importing suite`() {
    val graph = graph(
      provider,
      source("movements", "Consumer", "import $prefix.courtsentencing.*"),
    )

    assertThat(graph.extras(provider.first)["testMovements"]).isEqualTo("imports package courtsentencing")
    assertThat(graph.extras(path("courtsentencing", "Sibling"))).containsOnlyKeys("testMovements")
  }

  @Test
  fun `an unresolved import selects the importing suite for any changed file in the package, existing or deleted`() {
    val graph = graph(
      provider,
      source("courtsentencing", "Annotated", "@kotlin.Suppress(\"unused\") class Annotated"),
      source("movements", "Consumer", "import $prefix.courtsentencing.Deleted"),
      source("alerts", "Consumer", "import $prefix.courtsentencing.CourtSentencingMappingApiService"),
      source("agency", "Consumer", "import $prefix.courtsentencing.Annotated"),
    )

    assertThat(graph.extras(path("courtsentencing", "Deleted"))).containsOnlyKeys("testMovements", "testAgencyRegisters")
    assertThat(graph.extras(path("courtsentencing", "Annotated"))).containsOnlyKeys("testMovements", "testAgencyRegisters")
    assertThat(graph.extras(provider.first)).containsOnlyKeys("testAlerts", "testMovements", "testAgencyRegisters")
    assertThat(graph.extras(provider.first)["testMovements"]).isEqualTo("imports package courtsentencing")
  }

  @Test
  fun `unresolved imports of shared packages and of other libraries are ignored`() {
    val graph = graph(
      source("movements", "Consumer", "import $prefix.service.Gone\nimport org.springframework.stereotype.Service\nimport java.util.*"),
    )

    assertThat(graph.extras(path("service", "Gone"))).isEmpty()
    assertThat(graph.extras(path("courtsentencing", "Gone"))).isEmpty()
  }

  @Test
  fun `a changed non kotlin file is not looked up`() {
    val graph = graph(provider, source("movements", "Consumer", "import $prefix.courtsentencing.*"))

    assertThat(graph.extras("src/main/kotlin/$dir/courtsentencing/notes.txt")).isEmpty()
  }

  @Test
  fun `a spec selects the suites that import its generated models and apis`() {
    val graph = graph(
      source("movements", "Consumer", "import $prefix.courtscheduler.model.Appearance\nimport $prefix.courtscheduler.api.Api.Nested"),
      source("sentencing", "Adjustments", "import $prefix.sentencing.adjustments.model.Adjustment"),
      source("agency", "Agency", "import $prefix.agencyregisters.model.*"),
      source("courtsentencing", "Other", "import $prefix.agencyregisters.api.AgencyApi"),
    )

    assertThat(graph.extras("openapi-specs/court-scheduler-api-docs.json")).containsOnlyKeys("testMovements")
    assertThat(graph.extras("openapi-generator-ignore-court-scheduler")).containsOnlyKeys("testMovements")
    assertThat(graph.extras("openapi-specs/sentencing-adjustments-api-docs.json")).containsOnlyKeys("testSentencingAdjustments")
    assertThat(graph.extras("openapi-specs/agency-registers-api-docs.json")).containsOnlyKeys("testAgencyRegisters", "test")
  }

  @Test
  fun `a spec for a model with its own suite also selects its importers elsewhere`() {
    val graph = graph(
      source("agency", "Agency", "import $prefix.agencyregisters.model.Agency"),
      source("alerts", "Consumer", "import $prefix.agencyregisters.model.Agency"),
    )

    assertThat(graph.extras("openapi-specs/agency-registers-api-docs.json")).containsOnlyKeys("testAgencyRegisters", "testAlerts")
  }

  @Test
  fun `a spec whose models are used by code in the test suite selects test`() {
    val graph = graph(source("drugtesting", "Drugs", "import $prefix.drugtesting.model.Drug"))

    assertThat(graph.extras("openapi-specs/drug-testing-api-docs.json")).containsOnlyKeys("test")
  }

  @Test
  fun `a spec with no importers falls back to test, but only when it has its own suite`() {
    val graph = graph(source("alerts", "Consumer", "class Consumer"))

    assertThat(graph.extras("openapi-specs/agency-registers-api-docs.json")).containsOnlyKeys("test")
    assertThat(graph.extras("openapi-specs/court-scheduler-api-docs.json")).isEmpty()
  }

  @Test
  fun `shared specs and specs without a model add nothing`() {
    val graph = graph(source("movements", "Consumer", "import $prefix.nomisprisoner.model.Thing\nimport $prefix.unknown.model.Thing"))

    assertThat(graph.extras("openapi-specs/nomis-prisoner-api-docs.json")).isEmpty()
    assertThat(graph.extras("openapi-specs/unknown-api-docs.json")).isEmpty()
  }
}
