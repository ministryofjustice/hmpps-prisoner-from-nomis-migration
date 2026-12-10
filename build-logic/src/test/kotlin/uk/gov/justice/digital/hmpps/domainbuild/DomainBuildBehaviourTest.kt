package uk.gov.justice.digital.hmpps.domainbuild

import org.assertj.core.api.Assertions.assertThat
import org.gradle.testkit.runner.GradleRunner
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import uk.gov.justice.digital.hmpps.domainbuild.model.spec
import java.io.File

// Runs the tasks the way the workflows do, in a real build of a small project, and checks only what they print and write.
// These fix the behaviour while the code underneath is refactored, so they must not change unless the behaviour does.
class DomainBuildBehaviourTest {
  @TempDir
  lateinit var dir: File

  private val prefix = "uk.gov.justice.digital.hmpps.prisonerfromnomismigration"
  private val main = "src/main/kotlin/uk/gov/justice/digital/hmpps/prisonerfromnomismigration"
  private val test = "src/test/kotlin/uk/gov/justice/digital/hmpps/prisonerfromnomismigration"
  private val everyTestSuite = """{"tests":["test","testAgencyRegisters","testVisitBalance"]}"""

  @BeforeEach
  fun setUp() {
    write("settings.gradle.kts", """rootProject.name = "fixture"""")
    writeBuild(
      """domain(name = "agency-registers", packageName = "agency", testPackageName = "agency", url = "http://localhost")""",
      """domain(name = "visit-balance", packageName = "visitbalances", testPackageName = "visitbalances", url = "http://localhost")""",
      """domain(name = "nomis-prisoner", packageName = "nomisprisoner", url = "http://localhost")""",
      """domain(name = "person-location", packageName = "personlocation", url = "http://localhost")""",
      """domain(name = "unused-api", packageName = "unused", url = "http://localhost")""",
    )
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

  private fun write(path: String, content: String) = File(dir, path).apply { parentFile.mkdirs() }.writeText(content)

  private fun writeBuild(vararg domains: String) = write(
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

  private fun changed(vararg paths: String) = write("changed.txt", paths.joinToString("\n"))

  private fun runner(vararg args: String) = GradleRunner.create().withProjectDir(dir).withPluginClasspath().withArguments("-q", *args)

  private fun gradle(vararg args: String) = runner(*args).build().output.trim()

  private fun git(vararg args: String) = check(ProcessBuilder(listOf("git") + args).directory(dir).inheritIO().start().waitFor() == 0)

  private fun summary() = File(dir, "summary.md").readText().trimEnd()

  @Nested
  inner class SelectTestsOff {
    @Test
    fun `off is the default and prints every test suite, ignoring the changes and writing no summary`() {
      changed("README.md")

      assertThat(gradle("selectTests", "--changed-files=changed.txt", "--summary-file=summary.md")).isEqualTo(everyTestSuite)
      assertThat(File(dir, "summary.md")).doesNotExist()
    }
  }

  @Nested
  inner class SelectTestsOn {
    private fun selectTestsOn() = gradle("selectTests", "--mode=on", "--changed-files=changed.txt")

    @Test
    fun `on prints the test suite of a changed file and the test suites that import it`() {
      changed("$main/agency/AgencyService.kt")

      assertThat(selectTestsOn()).isEqualTo("""{"tests":["testAgencyRegisters","testVisitBalance"]}""")
    }

    @Test
    fun `on prints only the own test suite of a changed file nobody else imports`() {
      changed("$main/incentives/IncentivesService.kt")

      assertThat(selectTestsOn()).isEqualTo("""{"tests":["test"]}""")
    }

    @Test
    fun `on prints no test suites when nothing relevant changed`() {
      changed("README.md", ".github/workflows/other.yml", "helm_deploy/values.yaml")

      assertThat(selectTestsOn()).isEqualTo("""{"tests":[]}""")
    }

    @Test
    fun `a project without test sources still selects`() {
      File(dir, "src/test").deleteRecursively()
      changed("$main/agency/AgencyService.kt")

      assertThat(selectTestsOn()).isEqualTo("""{"tests":["testAgencyRegisters"]}""")
    }

    @Test
    fun `on writes a summary of what it runs`() {
      changed("$main/agency/AgencyService.kt", "README.md")

      assertThat(gradle("selectTests", "--mode=on", "--changed-files=changed.txt", "--summary-file=summary.md"))
        .isEqualTo("""{"tests":["testAgencyRegisters","testVisitBalance"]}""")
      assertThat(summary()).isEqualTo(
        """
        ## Test selection (running 2 of 3 test suites)

        `testAgencyRegisters`, `testVisitBalance`

        | File | Rule | Test suites |
        | --- | --- | --- |
        | $main/agency/AgencyService.kt | domain package agency | `testAgencyRegisters`, `testVisitBalance` (imports agency/AgencyService.kt) |
        | README.md | documentation | none |
        """.trimIndent(),
      )
    }

    @Test
    fun `on summary explains why everything runs`() {
      changed("build.gradle.kts")

      gradle("selectTests", "--mode=on", "--changed-files=changed.txt", "--summary-file=summary.md")

      assertThat(summary()).contains("## Test selection (running 3 of 3 test suites)", "Everything runs: ")
    }

    @Test
    fun `on prints every test suite when a changed file affects them all`() {
      changed("$main/agency/AgencySibling.kt", "build.gradle.kts")

      assertThat(selectTestsOn()).isEqualTo(everyTestSuite)
    }

    @Test
    fun `on prints every test suite when run all is requested, there is no changes list or it does not exist`() {
      changed("README.md")

      assertThat(gradle("selectTests", "--mode=on", "--changed-files=changed.txt", "--run-all")).isEqualTo(everyTestSuite)
      assertThat(gradle("selectTests", "--mode=on")).isEqualTo(everyTestSuite)
      assertThat(gradle("selectTests", "--mode=on", "--changed-files=missing.txt")).isEqualTo(everyTestSuite)
    }

    @Test
    fun `on selects a spec with its own test suite and no importers by its test suite and test`() {
      changed("openapi-specs/agency-registers-api-docs.json")

      assertThat(selectTestsOn()).isEqualTo("""{"tests":["test","testAgencyRegisters"]}""")
    }

    @Test
    fun `on selects a spec without its own test suite by the test suites importing its models`() {
      changed("openapi-generator-ignore-person-location")

      assertThat(selectTestsOn()).isEqualTo("""{"tests":["test"]}""")
    }

    @Test
    fun `on selects test for a spec without a test suite or importers, and nothing for a spec without a model`() {
      changed("openapi-specs/unused-api-api-docs.json", "openapi-specs/unknown-api-docs.json")

      assertThat(selectTestsOn()).isEqualTo("""{"tests":["test"]}""")
    }

    @Test
    fun `blank lines and surrounding spaces in the changes list are ignored`() {
      write("changed.txt", "\n  README.md  \n\n$test/agency/AgencyIntTest.kt\n")

      assertThat(selectTestsOn()).isEqualTo("""{"tests":["testAgencyRegisters","testVisitBalance"]}""")
    }
  }

  @Nested
  inner class SelectTestsShadow {
    @Test
    fun `shadow prints every test suite and writes the would run summary`() {
      changed("$main/agency/AgencyService.kt", "doc/<b>|notes`.md", "openapi-specs/person-location-api-docs.json")

      assertThat(gradle("selectTests", "--mode=shadow", "--changed-files=changed.txt", "--summary-file=summary.md")).isEqualTo(everyTestSuite)
      assertThat(summary()).isEqualTo(
        """
        ## Test selection (would run 3 of 3 test suites)

        `test`, `testAgencyRegisters`, `testVisitBalance`

        | File | Rule | Test suites |
        | --- | --- | --- |
        | $main/agency/AgencyService.kt | domain package agency | `testAgencyRegisters`, `testVisitBalance` (imports agency/AgencyService.kt) |
        | doc/&lt;b&gt;\|notes\`.md | documentation | none |
        | openapi-specs/person-location-api-docs.json | spec person-location | `test` (imports the person-location model) |
        """.trimIndent(),
      )
    }

    @Test
    fun `shadow summary explains why everything runs and caps long file lists`() {
      changed(*(1..101).map { "doc/$it.md" }.toTypedArray(), "unknown.txt")

      gradle("selectTests", "--mode=shadow", "--changed-files=changed.txt", "--summary-file=summary.md")

      assertThat(summary()).isEqualTo(
        listOf(
          "## Test selection (would run 3 of 3 test suites)",
          "",
          "`test`, `testAgencyRegisters`, `testVisitBalance`",
          "",
          "Everything runs: a changed file affects every test suite",
          "",
          "| File | Rule | Test suites |",
          "| --- | --- | --- |",
          *(1..100).map { "| doc/$it.md | documentation | none |" }.toTypedArray(),
          "",
          "... and 2 more files",
        ).joinToString("\n"),
      )
    }

    @Test
    fun `shadow without a summary file only prints`() {
      changed("README.md")

      assertThat(gradle("selectTests", "--mode=shadow", "--changed-files=changed.txt")).isEqualTo(everyTestSuite)
      assertThat(dir.list()).doesNotContain("summary.md")
    }

    @Test
    fun `shadow summary says when there is nothing to run`() {
      changed("README.md")

      gradle("selectTests", "--mode=shadow", "--changed-files=changed.txt", "--summary-file=summary.md")

      assertThat(summary()).isEqualTo(
        """
        ## Test selection (would run 0 of 3 test suites)

        No test suites needed.

        | File | Rule | Test suites |
        | --- | --- | --- |
        | README.md | documentation | none |
        """.trimIndent(),
      )
    }
  }

  @Nested
  inner class UnreadableSources {
    @Test
    fun `sources that cannot be read run everything, but only when the changes are looked at`() {
      File(dir, "$main/agency/AgencySibling.kt").setReadable(false)
      changed("README.md")

      assertThat(gradle("selectTests", "--changed-files=changed.txt")).isEqualTo(everyTestSuite)
      assertThat(gradle("selectTests", "--mode=on", "--changed-files=changed.txt", "--summary-file=summary.md")).isEqualTo(everyTestSuite)
      gradle("selectTests", "--mode=shadow", "--changed-files=changed.txt", "--summary-file=summary.md")
      assertThat(summary().replace(dir.canonicalPath, "<dir>")).isEqualTo(
        """
        ## Test selection (would run 3 of 3 test suites)

        `test`, `testAgencyRegisters`, `testVisitBalance`

        Everything runs: the import graph could not be built: <dir>/$main/agency/AgencySibling.kt (Permission denied)

        | File | Rule | Test suites |
        | --- | --- | --- |
        | README.md | documentation | none |
        """.trimIndent(),
      )
    }

    @Test
    fun `an unreadable source directory runs everything`() {
      val unreadable = File(dir, "$test/agency")
      changed("$main/visitbalances/VisitBalanceService.kt")

      unreadable.setReadable(false)
      try {
        assertThat(gradle("selectTests", "--mode=on", "--changed-files=changed.txt")).isEqualTo(everyTestSuite)
        gradle("selectTests", "--mode=shadow", "--changed-files=changed.txt", "--summary-file=summary.md")
      } finally {
        unreadable.setReadable(true)
      }

      assertThat(summary().replace(dir.canonicalPath, "<dir>")).isEqualTo(
        """
        ## Test selection (would run 3 of 3 test suites)

        `test`, `testAgencyRegisters`, `testVisitBalance`

        Everything runs: the import graph could not be built: <dir>/$test/agency: Cannot list files in a directory

        | File | Rule | Test suites |
        | --- | --- | --- |
        | $main/visitbalances/VisitBalanceService.kt | domain package visitbalances | `testVisitBalance` |
        """.trimIndent(),
      )
    }

    @Test
    fun `a source directory whose files can't be reached runs everything`() {
      val unsearchable = File(dir, "$test/agency")
      changed("$main/visitbalances/VisitBalanceService.kt")

      unsearchable.setExecutable(false)
      try {
        assertThat(gradle("selectTests", "--mode=on", "--changed-files=changed.txt")).isEqualTo(everyTestSuite)
        gradle("selectTests", "--mode=shadow", "--changed-files=changed.txt", "--summary-file=summary.md")
      } finally {
        unsearchable.setExecutable(true)
      }

      assertThat(summary().replace(dir.canonicalPath, "<dir>"))
        .contains("Everything runs: the import graph could not be built: <dir>/$test/agency/AgencyIntTest.kt: Cannot read")
    }
  }

  @Nested
  inner class SelectionFailure {
    private fun changedFilesThatCannotBeRead() = File(dir, "changed.txt").mkdirs()

    @Test
    fun `on prints every test suite and writes a warning when the selection fails`() {
      changedFilesThatCannotBeRead()

      assertThat(gradle("selectTests", "--mode=on", "--changed-files=changed.txt", "--summary-file=summary.md"))
        .isEqualTo(everyTestSuite)

      assertThat(summary()).startsWith("## Test selection failed, running every test suite")
    }

    @Test
    fun `shadow prints every test suite and writes a warning when the selection fails`() {
      changedFilesThatCannotBeRead()

      assertThat(gradle("selectTests", "--mode=shadow", "--changed-files=changed.txt", "--summary-file=summary.md"))
        .isEqualTo(everyTestSuite)

      assertThat(summary()).startsWith("## Test selection failed, running every test suite")
    }

    @Test
    fun `a failed selection without a summary file only prints`() {
      changedFilesThatCannotBeRead()

      assertThat(gradle("selectTests", "--mode=on", "--changed-files=changed.txt")).isEqualTo(everyTestSuite)
    }

    @Test
    fun `off ignores the changes list, so it cannot fail`() {
      changedFilesThatCannotBeRead()

      assertThat(gradle("selectTests", "--mode=off", "--changed-files=changed.txt", "--summary-file=summary.md"))
        .isEqualTo(everyTestSuite)
      assertThat(File(dir, "summary.md")).doesNotExist()
    }
  }

  @Nested
  inner class ExplainSelectTests {
    private fun explainChangedFiles() = gradle("explainSelectTests", "--changed-files=changed.txt")

    @Test
    fun `explainSelectTests prints the rule and test suites for every changed file`() {
      changed(
        ".github/workflows/pipeline.yml",
        ".github/workflows/setup_test_matrix.yml",
        ".github/workflows/other.yml",
        "src/main/resources/application.yml",
        "src/test/resources/application-test.yml",
        "helm_deploy/values.yaml",
        "doc/guide.txt",
        "README.md",
        "LICENSE",
        "docker-compose-test.yml",
        "applicationinsights.dev.json",
        "scripts/run.sh",
        "build.gradle.kts",
        "gradle/libs.versions.toml",
        "gradlew",
        "build-logic/build.gradle.kts",
        "$main/PrisonerFromNomisMigration.kt",
        "$main/service/SharedService.kt",
        "$main/agency/AgencyService.kt",
        "$main/agency/AgencySibling.kt",
        "$main/agency/Deleted.kt",
        "$main/visitbalances/VisitBalanceService.kt",
        "$test/visitbalances/VisitBalanceIntTest.kt",
        "$main/incentives/IncentivesService.kt",
        "openapi-specs/nomis-prisoner-api-docs.json",
        "openapi-specs/agency-registers-api-docs.json",
        "openapi-specs/person-location-api-docs.json",
        "openapi-specs/unknown-api-docs.json",
        "openapi-generator-ignore-person-location",
        "unknown.txt",
      )

      assertThat(explainChangedFiles()).isEqualTo(
        """
        Would run 3 of 3 test suites: test, testAgencyRegisters, testVisitBalance
        Everything runs: a changed file affects every test suite

        File                                                                                                          Rule                                      Test suites
        ------------------------------------------------------------------------------------------------------------  ----------------------------------------  -----------
        .github/workflows/pipeline.yml                                                                                selector workflow                         all
        .github/workflows/setup_test_matrix.yml                                                                       selector workflow                         all
        .github/workflows/other.yml                                                                                   .github: workflows and repository config  none
        src/main/resources/application.yml                                                                            resources                                 all
        src/test/resources/application-test.yml                                                                       resources                                 all
        helm_deploy/values.yaml                                                                                       helm_deploy: deployment config            none
        doc/guide.txt                                                                                                 documentation                             none
        README.md                                                                                                     documentation                             none
        LICENSE                                                                                                       not used by the tests                     none
        docker-compose-test.yml                                                                                       not used by the tests                     none
        applicationinsights.dev.json                                                                                  not used by the tests                     none
        scripts/run.sh                                                                                                script                                    none
        build.gradle.kts                                                                                              build configuration                       all
        gradle/libs.versions.toml                                                                                     build configuration                       all
        gradlew                                                                                                       build configuration                       all
        build-logic/build.gradle.kts                                                                                  build configuration                       all
        src/main/kotlin/uk/gov/justice/digital/hmpps/prisonerfromnomismigration/PrisonerFromNomisMigration.kt         application root class                    all
        src/main/kotlin/uk/gov/justice/digital/hmpps/prisonerfromnomismigration/service/SharedService.kt              shared package service                    all
        src/main/kotlin/uk/gov/justice/digital/hmpps/prisonerfromnomismigration/agency/AgencyService.kt               domain package agency                     testAgencyRegisters, testVisitBalance (imports agency/AgencyService.kt)
        src/main/kotlin/uk/gov/justice/digital/hmpps/prisonerfromnomismigration/agency/AgencySibling.kt               domain package agency                     testAgencyRegisters, test (imports agency/AgencySibling.kt), testVisitBalance (imports package agency)
        src/main/kotlin/uk/gov/justice/digital/hmpps/prisonerfromnomismigration/agency/Deleted.kt                     domain package agency                     testAgencyRegisters, testVisitBalance (imports package agency)
        src/main/kotlin/uk/gov/justice/digital/hmpps/prisonerfromnomismigration/visitbalances/VisitBalanceService.kt  domain package visitbalances              testVisitBalance, test (imports package visitbalances)
        src/test/kotlin/uk/gov/justice/digital/hmpps/prisonerfromnomismigration/visitbalances/VisitBalanceIntTest.kt  domain package visitbalances              testVisitBalance, test (imports package visitbalances)
        src/main/kotlin/uk/gov/justice/digital/hmpps/prisonerfromnomismigration/incentives/IncentivesService.kt       domain package incentives                 test
        openapi-specs/nomis-prisoner-api-docs.json                                                                    shared spec nomis-prisoner                all
        openapi-specs/agency-registers-api-docs.json                                                                  spec agency-registers                     testAgencyRegisters, test (no importers of the agency-registers model found)
        openapi-specs/person-location-api-docs.json                                                                   spec person-location                      test (imports the person-location model)
        openapi-specs/unknown-api-docs.json                                                                           spec unknown has no model                 none
        openapi-generator-ignore-person-location                                                                      spec person-location                      test (imports the person-location model)
        unknown.txt                                                                                                   unclassified, runs everything             all
        """.trimIndent(),
      )
    }

    @Test
    fun `explainSelectTests defaults to the changes on this branch since it left the base`() {
      write(".gitignore", ".gradle/\nchanged.txt\n")
      git("init", "-q", "-b", "main")
      git("add", ".")
      git("-c", "user.name=t", "-c", "user.email=t@t", "commit", "-q", "-m", "base")
      git("checkout", "-q", "-b", "feature")
      write("$main/visitbalances/VisitBalanceService.kt", "package $prefix.visitbalances\n\nclass VisitBalanceService\n\nclass Added")
      git("-c", "user.name=t", "-c", "user.email=t@t", "commit", "-q", "-am", "committed change")
      write("$main/agency/AgencyService.kt", "package $prefix.agency\n\nclass AgencyService")
      write("$main/agency/NewFile.kt", "package $prefix.agency\n\nclass NewFile")

      assertThat(gradle("explainSelectTests", "--base=main")).isEqualTo(
        """
        Would run 3 of 3 test suites: test, testAgencyRegisters, testVisitBalance

        File                                                                                                          Rule                          Test suites
        ------------------------------------------------------------------------------------------------------------  ----------------------------  -----------
        src/main/kotlin/uk/gov/justice/digital/hmpps/prisonerfromnomismigration/agency/AgencyService.kt               domain package agency         testAgencyRegisters, testVisitBalance (imports agency/AgencyService.kt)
        src/main/kotlin/uk/gov/justice/digital/hmpps/prisonerfromnomismigration/visitbalances/VisitBalanceService.kt  domain package visitbalances  testVisitBalance, test (imports package visitbalances)
        src/main/kotlin/uk/gov/justice/digital/hmpps/prisonerfromnomismigration/agency/NewFile.kt                     domain package agency         testAgencyRegisters, testVisitBalance (imports package agency)
        """.trimIndent(),
      )
    }

    @Test
    fun `explainSelectTests compares against origin main by default`() {
      write(".gitignore", ".gradle/\nchanged.txt\n")
      git("init", "-q", "-b", "main")
      git("add", ".")
      git("-c", "user.name=t", "-c", "user.email=t@t", "commit", "-q", "-m", "base")
      git("update-ref", "refs/remotes/origin/main", "main")
      git("checkout", "-q", "-b", "feature")
      git("branch", "-q", "-D", "main")
      write("README.md", "changed")
      git("add", "README.md")
      git("-c", "user.name=t", "-c", "user.email=t@t", "commit", "-q", "-m", "committed change")

      assertThat(gradle("explainSelectTests")).isEqualTo(
        """
        Would run 0 of 3 test suites: none

        File       Rule           Test suites
        ---------  -------------  -----------
        README.md  documentation  none
        """.trimIndent(),
      )
    }

    @Test
    fun `explainSelectTests says when there is nothing to run`() {
      changed("README.md")

      assertThat(explainChangedFiles()).isEqualTo(
        """
        Would run 0 of 3 test suites: none

        File       Rule           Test suites
        ---------  -------------  -----------
        README.md  documentation  none
        """.trimIndent(),
      )
    }

    @Test
    fun `explainSelectTests with no changes runs everything`() {
      changed()

      assertThat(explainChangedFiles()).isEqualTo(
        """
        Would run 3 of 3 test suites: test, testAgencyRegisters, testVisitBalance
        Everything runs: no changed files
        """.trimIndent(),
      )
      assertThat(gradle("explainSelectTests", "--changed-files=missing.txt")).isEqualTo(
        """
        Would run 3 of 3 test suites: test, testAgencyRegisters, testVisitBalance
        Everything runs: no changed files
        """.trimIndent(),
      )
    }

    @Test
    fun `a spec imported by its own test suite and others lists its own test suite once`() {
      write("$test/agency/AgencyModelTest.kt", "package $prefix.agency\n\nimport $prefix.agency.model.Agency")
      write("$main/incentives/AgencyModelUser.kt", "package $prefix.incentives\n\nimport $prefix.agency.model.Agency")
      changed("openapi-specs/agency-registers-api-docs.json")

      assertThat(explainChangedFiles()).isEqualTo(
        """
        Would run 2 of 3 test suites: test, testAgencyRegisters

        File                                          Rule                   Test suites
        --------------------------------------------  ---------------------  -----------
        openapi-specs/agency-registers-api-docs.json  spec agency-registers  testAgencyRegisters, test (imports the agency-registers model)
        """.trimIndent(),
      )
    }
  }

  @Nested
  inner class SharedSpecs {
    private val sharedSpec = "openapi-specs/nomis-prisoner-api-docs.json"
    private val committer = arrayOf("-c", "user.name=t", "-c", "user.email=t@t")

    private fun commitBaseWithSpec(spec: String?) {
      write(".gitignore", ".gradle/\nchanged.txt\nsummary.md\n")
      write("$main/visitbalances/UsesChanged.kt", "package $prefix.visitbalances\n\nimport $prefix.nomisprisoner.model.Changed\n\nclass UsesChanged")
      write("$main/incentives/UsesApi.kt", "package $prefix.incentives\n\nimport $prefix.nomisprisoner.api.VisitsResourceApi.Nested\n\nclass UsesApi")
      write("$main/agency/UsesSame.kt", "package $prefix.agency\n\nimport $prefix.nomisprisoner.model.Same\n\nclass UsesSame")
      spec?.let { write(sharedSpec, it) }
      git("init", "-q", "-b", "main")
      git("add", ".")
      git(*committer, "commit", "-q", "-m", "base")
      git("checkout", "-q", "-b", "feature")
    }

    private val baseSpec = specJson(
      schemaJson("Changed", "a") + "," + schemaJson("Same", "a"),
      operationJson("/visits", "get", "visits-resource"),
    )

    private val newSpec = specJson(
      schemaJson("Changed", "a", "b") + "," + schemaJson("Same", "a").replace("\"type\":\"object\"", "\"type\":\"object\",\"description\":\"new\""),
      operationJson("/visits", "get", "visits-resource", "201"),
    )

    @Test
    fun `a changed shared spec selects the test suites using what changed in it, compared with the merge base`() {
      commitBaseWithSpec(baseSpec)
      write(sharedSpec, newSpec)
      changed(sharedSpec)

      assertThat(gradle("selectTests", "--mode=on", "--changed-files=changed.txt", "--base=main")).isEqualTo("""{"tests":["test","testVisitBalance"]}""")
      gradle("selectTests", "--mode=shadow", "--changed-files=changed.txt", "--base=main", "--summary-file=summary.md")
      assertThat(summary()).isEqualTo(
        """
        ## Test selection (would run 2 of 3 test suites)

        `test`, `testVisitBalance`

        | File | Rule | Test suites |
        | --- | --- | --- |
        | $sharedSpec | shared spec nomis-prisoner, changed schemas: 1, operations: 1 | `test` (imports API VisitsResourceApi), `testVisitBalance` (imports schema Changed) |
        """.trimIndent(),
      )
    }

    @Test
    fun `a shared spec with no base version, such as a new file, runs everything`() {
      commitBaseWithSpec(null)
      write(sharedSpec, newSpec)
      changed(sharedSpec)

      assertThat(gradle("selectTests", "--mode=on", "--changed-files=changed.txt", "--base=main")).isEqualTo(everyTestSuite)
    }

    @Test
    fun `explainSelectTests explains the test suites of a changed shared spec`() {
      commitBaseWithSpec(baseSpec)
      write(sharedSpec, newSpec)

      assertThat(gradle("explainSelectTests", "--base=main")).isEqualTo(
        """
        Would run 2 of 3 test suites: test, testVisitBalance

        File                                        Rule                                                           Test suites
        ------------------------------------------  -------------------------------------------------------------  -----------
        $sharedSpec  shared spec nomis-prisoner, changed schemas: 1, operations: 1  test (imports API VisitsResourceApi), testVisitBalance (imports schema Changed)
        """.trimIndent(),
      )
    }
  }

  @Nested
  inner class ProjectWithoutModels {
    @BeforeEach
    fun setUpSuitesOnly() {
      writeBuild(
        """domain(name = "appointments", packageName = "appointments", testPackageName = "appointments")""",
        """domain(name = "alerts", packageName = "alerts", testPackageName = "alerts")""",
      )
      write("$main/appointments/AppointmentsService.kt", "package $prefix.appointments\n\nclass AppointmentsService")
      write("$main/visits/VisitsService.kt", "package $prefix.visits\n\nimport $prefix.alerts.AlertsService\n\nclass VisitsService")
      write("$main/alerts/AlertsService.kt", "package $prefix.alerts\n\nclass AlertsService")
    }

    @Test
    fun `off prints the test suites declared without any model`() {
      assertThat(gradle("selectTests")).isEqualTo("""{"tests":["test","testAlerts","testAppointments"]}""")
    }

    @Test
    fun `on selects the suite of the package that changed, and the suites that import it`() {
      changed("$main/appointments/AppointmentsService.kt")
      assertThat(gradle("selectTests", "--mode=on", "--changed-files=changed.txt")).isEqualTo("""{"tests":["testAppointments"]}""")

      changed("$main/alerts/AlertsService.kt")
      assertThat(gradle("selectTests", "--mode=on", "--changed-files=changed.txt")).isEqualTo("""{"tests":["test","testAlerts"]}""")
    }
  }

  @Nested
  inner class BuildConfiguration {
    @Test
    fun `models with the same test task name fail the build`() {
      writeBuild(
        """domain(name = "agency-registers", packageName = "agency", testPackageName = "agency", url = "http://localhost")""",
        """domain(name = "agencyRegisters", packageName = "agency2", testPackageName = "agency2", url = "http://localhost")""",
      )

      assertThat(runner("selectTests").buildAndFail().output).contains("Cannot add task 'writeAgencyRegistersJson' as a task with that name already exists")
    }
  }
}
