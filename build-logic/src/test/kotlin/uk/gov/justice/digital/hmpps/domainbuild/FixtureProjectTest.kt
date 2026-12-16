package uk.gov.justice.digital.hmpps.domainbuild

import org.gradle.testkit.runner.GradleRunner
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.io.TempDir
import java.io.File

// A real build of a small project in a temporary directory, which the behaviour tests run Gradle tasks against.
abstract class FixtureProjectTest {
  @TempDir
  protected lateinit var dir: File

  protected val prefix = "uk.gov.justice.digital.hmpps.prisonerfromnomismigration"
  protected val main = "src/main/kotlin/uk/gov/justice/digital/hmpps/prisonerfromnomismigration"
  protected val test = "src/test/kotlin/uk/gov/justice/digital/hmpps/prisonerfromnomismigration"
  protected val everyTestSuite = """{"tests":["test","testAgencyRegisters","testVisitBalance"]}"""
  private val fixtureDomains = arrayOf(
    """domain(name = "agency-registers", packageName = "agency", testPackageName = "agency", url = "http://localhost")""",
    """domain(name = "visit-balance", packageName = "visitbalances", testPackageName = "visitbalances", url = "http://localhost")""",
    """domain(name = "nomis-prisoner", packageName = "nomisprisoner", url = "http://localhost")""",
    """domain(name = "person-location", packageName = "personlocation", url = "http://localhost")""",
    """domain(name = "unused-api", packageName = "unused", url = "http://localhost")""",
  )

  @BeforeEach
  fun setUp() {
    write("settings.gradle.kts", """rootProject.name = "fixture"""")
    writeBuild(*fixtureDomains)
    write("$main/PrisonerFromNomisMigration.kt", "package $prefix\n\nclass PrisonerFromNomisMigration")
    write("$main/agency/AgencyService.kt", "package $prefix.agency\n\nclass AgencyService {\n  class Nested\n}\n\nfun agencyHelper() = 1")
    write("$main/agency/AgencySibling.kt", "package $prefix.agency\n\nclass AgencySibling")
    write("$main/visitbalances/VisitBalanceService.kt", "package $prefix.visitbalances\n\nclass VisitBalanceService")
    write(
      "$test/visitbalances/VisitBalanceIntTest.kt",
      "package $prefix.visitbalances\n\nimport $prefix.agency.AgencyService.Nested\nimport $prefix.agency.agencyHelper\nimport $prefix.agency.Deleted\n\nclass VisitBalanceIntTest",
    )
    write(
      "$main/incentives/IncentivesService.kt",
      "package $prefix.incentives\n\nimport $prefix.visitbalances.*\nimport $prefix.personlocation.model.PersonLocation\nimport $prefix.agency.AgencySibling\n\nclass IncentivesService",
    )
    write("$test/agency/AgencyIntTest.kt", "package $prefix.agency\n\nclass AgencyIntTest")
    write("$main/service/SharedService.kt", "package $prefix.service\n\nimport $prefix.visitbalances.VisitBalanceService\n\nclass SharedService")
  }

  protected fun write(path: String, content: String) = File(dir, path).apply { parentFile.mkdirs() }.writeText(content)

  protected fun writeBuild(vararg domains: String) = write(
    "build.gradle.kts",
    """
    import uk.gov.justice.digital.hmpps.domainbuild.domain

    plugins { id("uk.gov.justice.digital.hmpps.domain-build") }

    domainBuild {
      domains.set(listOf(${domains.joinToString(",\n")}))
      packagePrefix.set("$prefix")
    }
    """.trimIndent(),
  )

  // a test directly in movements, which only has test suites below it: test runs it, but a change to it selects
  // testMovementsTaps
  protected fun addTestInPackageWithTestSuitesBelowIt(): String {
    writeBuild(*fixtureDomains, """domain(name = "movements-taps", packageName = "movements.taps", testPackageName = "movements.taps")""")
    val path = "$test/movements/MovementsIntTest.kt"
    write(path, "package $prefix.movements\n\nclass MovementsIntTest {\n  @Test\n  fun `a test`() {}\n}")
    return path
  }

  protected fun changed(vararg paths: String) = write("changed.txt", paths.joinToString("\n"))

  protected fun runner(vararg args: String) = GradleRunner.create().withProjectDir(dir).withPluginClasspath().withArguments("-q", *args)

  protected fun gradle(vararg args: String) = runner(*args).build().output.trim()

  protected fun git(vararg args: String) = check(ProcessBuilder(listOf("git") + args).directory(dir).inheritIO().start().waitFor() == 0)

  protected fun summary() = File(dir, "summary.md").readText().trimEnd()
}
