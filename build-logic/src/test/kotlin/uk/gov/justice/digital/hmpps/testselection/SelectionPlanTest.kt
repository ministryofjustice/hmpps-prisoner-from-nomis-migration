package uk.gov.justice.digital.hmpps.testselection

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class SelectionPlanTest {
  private val prefix = "uk.gov.justice.digital.hmpps.prisonerfromnomismigration"
  private val base = "src/main/kotlin/uk/gov/justice/digital/hmpps/prisonerfromnomismigration"
  private val models = listOf(
    ModelConfiguration(name = "alerts", packageName = "alerts", testPackageName = "alerts", url = "http://localhost"),
    ModelConfiguration(name = "casenotes", packageName = "casenotes", testPackageName = "casenotes", url = "http://localhost"),
    ModelConfiguration(name = "agency-registers", packageName = "agencyregisters", testPackageName = "agency", url = "http://localhost"),
  )
  private val allSuites = listOf("test", "testAgencyRegisters", "testAlerts", "testCasenotes")

  private fun plan(vararg files: String, runAll: Boolean = false) = select(files.toList(), runAll, models, prefix)

  @Test
  fun `features are unioned and sorted with test first`() {
    val result = plan("$base/casenotes/A.kt", "$base/alerts/A.kt", "$base/health/A.kt", "$base/alerts/B.kt")

    assertThat(result.suites).containsExactly("test", "testAlerts", "testCasenotes")
    assertThat(result.allSuites).isEqualTo(allSuites)
  }

  @Test
  fun `no suites when nothing can affect the tests`() {
    assertThat(plan("README.md", "helm_deploy/values-dev.yaml").suites).isEmpty()
  }

  @Test
  fun `a shared file runs everything even alongside features`() {
    assertThat(plan("$base/alerts/A.kt", "$base/service/S.kt").suites).isEqualTo(allSuites)
  }

  @Test
  fun `an unclassified file runs everything`() {
    assertThat(plan("$base/alerts/A.kt", "mystery.txt").suites).isEqualTo(allSuites)
  }

  @Test
  fun `an empty diff runs everything`() {
    assertThat(plan().suites).isEqualTo(allSuites)
  }

  @Test
  fun `run all runs everything even when files are irrelevant`() {
    assertThat(plan("README.md", runAll = true).suites).isEqualTo(allSuites)
  }

  @Test
  fun `summary lists suites and a row per file`() {
    val markdown = plan("$base/alerts/A.kt", "README.md").toMarkdown()

    assertThat(markdown).contains("1 of 4")
    assertThat(markdown).contains("`testAlerts`")
    assertThat(markdown).contains("| $base/alerts/A.kt |", "| README.md |")
  }

  @Test
  fun `terminal text aligns the table columns`() {
    val lines = plan("$base/alerts/A.kt", "README.md").toText().lines()

    assertThat(lines.first()).isEqualTo("Would run 1 of 4 suites: testAlerts")
    val header = lines.first { it.startsWith("File") }
    val rows = lines.filter { it.contains("A.kt") || it.contains("README.md") }
    assertThat(rows).hasSize(2)
    assertThat(rows.map { it.indexOf("feature package") }.filter { it >= 0 }).containsExactly(header.indexOf("Rule"))
    assertThat(rows.map { it.indexOf("documentation") }.filter { it >= 0 }).containsExactly(header.indexOf("Rule"))
    assertThat(rows.single { it.contains("README") }).endsWith("none")
  }

  @Test
  fun `terminal text explains why everything runs and caps long lists`() {
    assertThat(plan(runAll = true).toText()).contains("Would run 4 of 4", "Everything runs: run-all requested")
    assertThat(plan(*Array(60) { "README$it.md" }).toText(maxRows = 50)).contains("... and 10 more files")
  }

  @Test
  fun `summary escapes markdown in file names`() {
    val markdown = plan("docs/a|b <img src=x> [link](http://x) `code`.md").toMarkdown()

    assertThat(markdown).contains("docs/a\\|b &lt;img src=x&gt; \\[link\\]\\(http://x\\) \\`code\\`.md")
    assertThat(markdown).doesNotContain("<img")
  }

  @Test
  fun `summary explains why everything runs`() {
    assertThat(plan(runAll = true).toMarkdown()).contains("4 of 4", "run-all")
    assertThat(plan().toMarkdown()).contains("4 of 4", "no changed files")
  }

  @Test
  fun `summary caps long file lists`() {
    val files = (1..60).map { "doc/$it.md" }.toTypedArray()

    val markdown = plan(*files).toMarkdown(maxRows = 50)

    assertThat(markdown).contains("| doc/50.md |").doesNotContain("| doc/51.md |").contains("10 more")
  }

  @Nested
  inner class ImportGraphs {
    private val provider = "$base/alerts/AlertsMappingService.kt"
    private val graph = buildImportGraph(
      mapOf(
        provider to "package $prefix.alerts\n\nclass AlertsMappingService",
        "$base/casenotes/Consumer.kt" to "package $prefix.casenotes\n\nimport $prefix.alerts.AlertsMappingService",
        "$base/agency/Consumer.kt" to "package $prefix.agency\n\nimport $prefix.alerts.AlertsMappingService",
      ),
      models,
      prefix,
    )

    private fun planWithGraph(vararg files: String) = select(files.toList(), false, models, prefix, graph)

    @Test
    fun `importing suites are added to the sorted union`() {
      val result = planWithGraph(provider, "$base/health/A.kt")

      assertThat(result.suites).containsExactly("test", "testAgencyRegisters", "testAlerts", "testCasenotes")
      assertThat(result.reason).isNull()
    }

    @Test
    fun `the table shows the extra suites with the reason`() {
      val plan = planWithGraph(provider)

      assertThat(plan.toText()).contains("testAlerts, testAgencyRegisters (imports alerts/AlertsMappingService.kt), testCasenotes (imports alerts/AlertsMappingService.kt)")
      assertThat(plan.toMarkdown()).contains("`testAlerts`, `testAgencyRegisters` (imports alerts/AlertsMappingService.kt), `testCasenotes` (imports alerts/AlertsMappingService.kt)")
    }

    @Test
    fun `the reason keeps markdown in file names escaped`() {
      val odd = "$base/alerts/a|b.kt"
      val oddGraph = buildImportGraph(
        mapOf(odd to "package $prefix.alerts\n\nclass `a|b`", "$base/casenotes/C.kt" to "package $prefix.casenotes\n\nimport $prefix.alerts.`a|b`"),
        models,
        prefix,
      )

      val markdown = select(listOf(odd), false, models, prefix, oddGraph).toMarkdown()

      assertThat(markdown).contains("(imports alerts/a\\|b.kt)")
    }

    @Test
    fun `a spec selects its importers, and test when it has none`() {
      val specGraph = buildImportGraph(
        mapOf("$base/casenotes/C.kt" to "package $prefix.casenotes\n\nimport $prefix.alerts.model.Alert"),
        models,
        prefix,
      )

      assertThat(select(listOf("openapi-specs/alerts-api-docs.json"), false, models, prefix, specGraph).suites).containsExactly("testAlerts", "testCasenotes")
      assertThat(select(listOf("openapi-specs/agency-registers-api-docs.json"), false, models, prefix, specGraph).suites).containsExactly("test", "testAgencyRegisters")
    }

    @Test
    fun `a spec of a model without a suite selects only its importers, and test when it has none`() {
      val withScheduler = models + ModelConfiguration(name = "court-scheduler", packageName = "courtscheduler", url = "http://localhost")
      val specGraph = buildImportGraph(
        mapOf("$base/casenotes/C.kt" to "package $prefix.casenotes\n\nimport $prefix.courtscheduler.model.CourtEvent"),
        withScheduler,
        prefix,
      )

      val withImporters = select(listOf("openapi-specs/court-scheduler-api-docs.json"), false, withScheduler, prefix, specGraph)
      assertThat(withImporters.suites).containsExactly("testCasenotes")
      assertThat(withImporters.toText()).contains("testCasenotes (imports the court-scheduler model)").doesNotContain("none")
      assertThat(withImporters.toMarkdown()).contains("| `testCasenotes` (imports the court-scheduler model) |")

      assertThat(select(listOf("openapi-specs/court-scheduler-api-docs.json"), false, withScheduler, prefix, ImportGraph.EMPTY).suites).containsExactly("test")
    }

    @Test
    fun `a graph failure runs everything and says why`() {
      val plan = select(listOf(provider), false, models, prefix, ImportGraph.EMPTY, graphFailure = "boom")

      assertThat(plan.suites).isEqualTo(allSuites)
      assertThat(plan.reason).contains("import graph", "boom")
    }
  }
}
