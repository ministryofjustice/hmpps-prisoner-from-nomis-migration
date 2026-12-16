package uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import uk.gov.justice.digital.hmpps.domainbuild.FilePath
import uk.gov.justice.digital.hmpps.domainbuild.apimodel.SchemaName
import uk.gov.justice.digital.hmpps.domainbuild.apimodel.Spec
import uk.gov.justice.digital.hmpps.domainbuild.apimodel.SpecChanges
import uk.gov.justice.digital.hmpps.domainbuild.domain
import uk.gov.justice.digital.hmpps.domainbuild.paths
import uk.gov.justice.digital.hmpps.domainbuild.sources
import uk.gov.justice.digital.hmpps.domainbuild.suites
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.TestSuite
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.ImportGraph
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.select
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.selectWithSources
import uk.gov.justice.digital.hmpps.domainbuild.toProjectTestSuites

class SelectionTest {
  private val prefix = "uk.gov.justice.digital.hmpps.prisonerfromnomismigration"
  private val base = "src/main/kotlin/uk/gov/justice/digital/hmpps/prisonerfromnomismigration"
  private val modelList = listOf(
    domain(name = "alerts", packageName = "alerts", testPackageName = "alerts", url = "http://localhost"),
    domain(name = "casenotes", packageName = "casenotes", testPackageName = "casenotes", url = "http://localhost"),
    domain(name = "agency-registers", packageName = "agencyregisters", testPackageName = "agency", url = "http://localhost"),
    domain(name = "nomis-prisoner", packageName = "nomisprisoner", url = "http://localhost"),
  )
  private val suites = modelList.toProjectTestSuites(prefix)
  private val allTestSuites = suites("test", "testAgencyRegisters", "testAlerts", "testCasenotes")

  private fun plan(vararg files: String, runAll: Boolean = false) = select(paths(*files), runAll, suites)

  @Test
  fun `domains are unioned and sorted with test first`() {
    val result = plan("$base/casenotes/A.kt", "$base/alerts/A.kt", "$base/health/A.kt", "$base/alerts/B.kt")

    assertThat(result.selectedTestSuites).isEqualTo(suites("test", "testAlerts", "testCasenotes"))
    assertThat(result.allTestSuites).isEqualTo(allTestSuites)
  }

  @Test
  fun `no test suites when nothing can affect the tests`() {
    assertThat(plan("README.md", "helm_deploy/values-dev.yaml").selectedTestSuites).isEmpty()
  }

  @Test
  fun `a shared file runs everything even alongside domains`() {
    assertThat(plan("$base/alerts/A.kt", "$base/service/S.kt").selectedTestSuites).isEqualTo(allTestSuites)
  }

  @Test
  fun `an unclassified file runs everything`() {
    assertThat(plan("$base/alerts/A.kt", "mystery.txt").selectedTestSuites).isEqualTo(allTestSuites)
  }

  @Test
  fun `an empty diff runs everything`() {
    assertThat(plan().selectedTestSuites).isEqualTo(allTestSuites)
  }

  @Test
  fun `run all runs everything even when files are irrelevant, and says why`() {
    val result = plan("README.md", runAll = true)

    assertThat(result.selectedTestSuites).isEqualTo(allTestSuites)
    assertThat(result.runEverythingReason).isEqualTo("run-all requested")
  }

  @Nested
  inner class ImportGraphs {
    private val provider = "$base/alerts/AlertsMappingService.kt"
    private val graph = ImportGraph.build(
      sources(
        provider to "package $prefix.alerts\n\nclass AlertsMappingService",
        "$base/casenotes/Importer.kt" to "package $prefix.casenotes\n\nimport $prefix.alerts.AlertsMappingService",
        "$base/agency/Importer.kt" to "package $prefix.agency\n\nimport $prefix.alerts.AlertsMappingService",
      ),
      suites,
    )

    @Test
    fun `importing test suites are added to the sorted union`() {
      val result = select(paths(provider, "$base/health/A.kt"), false, suites, Result.success(graph))

      assertThat(result.selectedTestSuites).isEqualTo(suites("test", "testAgencyRegisters", "testAlerts", "testCasenotes"))
      assertThat(result.runEverythingReason).isNull()
    }

    @Test
    fun `a spec of a model without a test suite selects only its importers, and test when it has none`() {
      val withScheduler = (modelList + domain(name = "court-scheduler", packageName = "courtscheduler", url = "http://localhost")).toProjectTestSuites(prefix)
      val specGraph = ImportGraph.build(
        sources("$base/casenotes/C.kt" to "package $prefix.casenotes\n\nimport $prefix.courtscheduler.model.CourtEvent"),
        withScheduler,
      )

      assertThat(select(paths("openapi-specs/court-scheduler-api-docs.json"), false, withScheduler, Result.success(specGraph)).selectedTestSuites).isEqualTo(suites("testCasenotes"))
      assertThat(select(paths("openapi-specs/court-scheduler-api-docs.json"), false, withScheduler).selectedTestSuites).isEqualTo(suites("test"))
    }

    @Test
    fun `a graph with no imports runs everything and says why, as it points to a parsing failure`() {
      val noImports = sources(provider to "package $prefix.alerts\n\nclass AlertsMappingService")

      val plan = selectWithSources(paths(provider), false, suites, { noImports }) { null }

      assertThat(plan.selectedTestSuites).isEqualTo(allTestSuites)
      assertThat(plan.runEverythingReason).contains("import graph", "had no imports (1 files read)", "import parsing has probably broken")
    }

    @Test
    fun `no Kotlin sources runs everything`() {
      val plan = selectWithSources(paths(provider), false, suites, { emptyMap() }) { null }

      assertThat(plan.selectedTestSuites).isEqualTo(allTestSuites)
      assertThat(plan.runEverythingReason).contains("had no imports (0 files read)")
    }

    @Test
    fun `a graph with imports selects narrowly`() {
      val withImports = sources(
        provider to "package $prefix.alerts\n\nclass AlertsMappingService",
        "$base/casenotes/Importer.kt" to "package $prefix.casenotes\n\nimport $prefix.alerts.AlertsMappingService",
      )

      val plan = selectWithSources(paths(provider), false, suites, { withImports }) { null }

      assertThat(plan.selectedTestSuites).isEqualTo(suites("testAlerts", "testCasenotes"))
      assertThat(plan.runEverythingReason).isNull()
    }

    @Test
    fun `a graph failure runs everything and says why`() {
      val plan = select(paths(provider), false, suites, Result.failure(IllegalStateException("boom")))

      assertThat(plan.selectedTestSuites).isEqualTo(allTestSuites)
      assertThat(plan.runEverythingReason).contains("import graph", "boom")
    }

    @Test
    fun `the plan has the tests not selected by their test suite, from the same sources`() {
      val testInWrongPackage = "${base.replace("src/main", "src/test")}/alerts/CasenotesIntTest.kt"
      val withTests = sources(
        provider to "package $prefix.alerts\n\nclass AlertsMappingService",
        testInWrongPackage to "package $prefix.casenotes\n\nimport $prefix.alerts.AlertsMappingService\n\nclass CasenotesIntTest {\n  @Test\n  fun a() {}\n}",
      )

      val plan = selectWithSources(paths(provider), false, suites, { withTests }) { null }

      assertThat(plan.unselectableTests.map { it.path to it.runningTestSuite }).containsExactly(FilePath(testInWrongPackage) to TestSuite("testCasenotes"))
    }

    @Test
    fun `sources that cannot be read run everything and find no unselectable tests`() {
      val plan = selectWithSources(paths(provider), false, suites, { error("unreadable") }) { null }

      assertThat(plan.selectedTestSuites).isEqualTo(allTestSuites)
      assertThat(plan.runEverythingReason).contains("import graph", "unreadable")
      assertThat(plan.unselectableTests).isEmpty()
    }
  }

  @Nested
  inner class SharedSpecs {
    private val sharedSpec = "openapi-specs/nomis-prisoner-api-docs.json"
    private val graph = ImportGraph.build(
      sources("$base/casenotes/C.kt" to "package $prefix.casenotes\n\nimport $prefix.nomisprisoner.model.Changed"),
      suites,
    )
    private val changed = SpecChanges(Spec("nomis-prisoner"), setOf(SchemaName("Changed")), emptyList())

    private fun planWith(file: String, specChanges: SpecChanges?) = select(paths(file), false, suites, Result.success(graph)) { specChanges }

    @Test
    fun `a shared spec selects only the test suites using what changed in it`() {
      val result = planWith(sharedSpec, changed)

      assertThat(result.selectedTestSuites).isEqualTo(suites("testCasenotes"))
      assertThat(result.runEverythingReason).isNull()
      assertThat(result.files.single().impact.rule).isEqualTo("shared spec nomis-prisoner, changed schemas: 1, operations: 0")
    }

    @Test
    fun `a shared spec whose schemas and operations did not change needs no test suites`() {
      assertThat(planWith(sharedSpec, SpecChanges(Spec("nomis-prisoner"), emptySet(), emptyList())).selectedTestSuites).isEmpty()
    }

    @Test
    fun `a shared spec runs everything when what changed in it is unknown`() {
      assertThat(planWith(sharedSpec, null).selectedTestSuites).isEqualTo(allTestSuites)
    }

    @Test
    fun `the generator ignore file of a shared spec runs everything`() {
      assertThat(planWith("openapi-ignores/nomis-prisoner", changed).selectedTestSuites).isEqualTo(allTestSuites)
    }
  }
}
