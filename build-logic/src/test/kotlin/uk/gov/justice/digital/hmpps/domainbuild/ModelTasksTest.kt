package uk.gov.justice.digital.hmpps.domainbuild

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.gradle.api.Project
import org.gradle.api.internal.project.ProjectInternal
import org.gradle.testfixtures.ProjectBuilder
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension
import org.jlleitschuh.gradle.ktlint.tasks.KtLintCheckTask
import org.jlleitschuh.gradle.ktlint.tasks.KtLintFormatTask
import org.junit.jupiter.api.Test
import org.openapitools.generator.gradle.plugin.tasks.GenerateTask
import uk.gov.justice.digital.hmpps.domainbuild.model.ReadProductionVersionTask
import uk.gov.justice.digital.hmpps.domainbuild.model.WriteJsonTask
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import org.gradle.api.tasks.testing.Test as TestTask

class ModelTasksTest {
  private val project: Project = ProjectBuilder.builder().build()

  private fun model(name: String, testPackageName: String? = null, hasProductionVersion: Boolean = true) = domain(
    name = name,
    packageName = name.replace("-", "."),
    testPackageName = testPackageName,
    url = "http://localhost/$name",
    models = "ModelA,ModelB",
    hasProductionVersion = hasProductionVersion,
  )

  private fun evaluate(vararg domains: Domain, plugins: List<String> = emptyList()) = with(project) {
    (listOf("java", "org.openapi.generator") + plugins).forEach { pluginManager.apply(it) }
    pluginManager.apply(DomainBuildPlugin::class.java)
    extensions.configure(DomainBuildExtension::class.java) {
      this.domains.set(domains.toList())
      packagePrefix.set("com.example")
    }
    (this as ProjectInternal).evaluate()
  }

  @Test
  fun `registers generate, write and read tasks for each model`() {
    evaluate(model("alerts"), model("core-person"))

    listOf("Alerts" to "alerts", "CorePerson" to "core-person").forEach { (camel, name) ->
      with(project.tasks.getByName("build${camel}ApiModel")) {
        assertThat(this).isInstanceOf(GenerateTask::class.java)
        assertThat(group).isEqualTo("Generate model from API JSON definition")
        assertThat(description).isEqualTo("Generate model from API JSON definition for $name")
      }
      with(project.tasks.getByName("write${camel}Json")) {
        assertThat(this).isInstanceOf(WriteJsonTask::class.java)
        assertThat(group).isEqualTo("Write JSON")
        assertThat(description).isEqualTo("Write JSON for $name")
      }
      with(project.tasks.getByName("read${camel}ProductionVersion")) {
        assertThat(this).isInstanceOf(ReadProductionVersionTask::class.java)
        assertThat(group).isEqualTo("Read current production version")
        assertThat(description).isEqualTo("Read current production version for $name")
      }
    }
  }

  @Test
  fun `read task prints no production version when the model has none`() {
    evaluate(model("staff", hasProductionVersion = false))
    val task = project.tasks.getByName("readStaffProductionVersion")
    assertThat(task).isNotInstanceOf(ReadProductionVersionTask::class.java)

    val output = ByteArrayOutputStream()
    val originalOut = System.out
    System.setOut(PrintStream(output))
    try {
      task.actions.forEach { it.execute(task) }
    } finally {
      System.setOut(originalOut)
    }
    assertThat(output.toString().trim()).isEqualTo("no production version")
  }

  @Test
  fun `only models with a test package get a test task which check depends on`() {
    evaluate(model("alerts", testPackageName = "alertstests"), model("nomis-prisoner"))

    val testAlerts = project.tasks.getByName("testAlerts") as TestTask
    assertThat(testAlerts.group).isEqualTo("Run tests")
    assertThat(testAlerts.filter.includePatterns).containsExactly("com.example.alertstests.*")
    assertThat(project.tasks.names).doesNotContain("testNomisPrisoner")
    assertThat(project.tasks.getByName("check").taskDependencies.getDependencies(null)).contains(testAlerts)
  }

  @Test
  fun `a test suite without a model gets a test task and no model tasks`() {
    evaluate(domain(name = "appointments", packageName = "appointments", testPackageName = "appointments"), model("alerts", testPackageName = "alerts"))

    val testAppointments = project.tasks.getByName("testAppointments") as TestTask
    assertThat(testAppointments.group).isEqualTo("Run tests")
    assertThat(testAppointments.filter.includePatterns).containsExactly("com.example.appointments.*")
    assertThat(project.tasks.getByName("check").taskDependencies.getDependencies(null)).contains(testAppointments)
    assertThat(project.tasks.names).doesNotContain("buildAppointmentsApiModel", "writeAppointmentsJson")
    assertThat((project.tasks.getByName("test") as TestTask).filter.excludePatterns).contains("com.example.appointments.*")
  }

  @Test
  fun `a project with no models still gets its test tasks`() {
    evaluate(domain(name = "appointments", packageName = "appointments", testPackageName = "appointments"))

    assertThat(project.tasks.names).contains("testAppointments")
    assertThat(project.tasks.names).noneMatch { it.startsWith("build") && it.endsWith("ApiModel") }
  }

  @Test
  fun `two test suites on one test package fail the build configuration`() {
    assertThatThrownBy { evaluate(model("alerts", testPackageName = "same"), domain(name = "appointments", packageName = "appointments", testPackageName = "same")) }
      .hasStackTraceContaining("same")
  }

  @Test
  fun `test excludes the separate test packages`() {
    evaluate(model("alerts", testPackageName = "alerts"), model("nomis-prisoner"), model("visit-balance", testPackageName = "visitbalances"))

    val test = project.tasks.getByName("test") as TestTask
    assertThat(test.filter.excludePatterns).containsExactlyInAnyOrder("com.example.alerts.*", "com.example.visitbalances.*")
  }

  @Test
  fun `write and generate tasks use the model's spec file in openapi-specs`() {
    evaluate(model("core-person"))

    val specFile = project.file("openapi-specs/core-person-api-docs.json")
    assertThat((project.tasks.getByName("writeCorePersonJson") as WriteJsonTask).outputFile.get().asFile).isEqualTo(specFile)
    assertThat((project.tasks.getByName("buildCorePersonApiModel") as GenerateTask).inputSpec.get().toString()).isEqualTo(specFile.path)
  }

  @Test
  fun `generate tasks use the package prefix, run one at a time and honour ignore file overrides`() {
    project.file("openapi-generator-ignore-visit-balance").writeText("")
    evaluate(model("alerts"), model("visit-balance"))

    val alerts = project.tasks.getByName("buildAlertsApiModel") as GenerateTask
    val visitBalance = project.tasks.getByName("buildVisitBalanceApiModel") as GenerateTask

    assertThat(visitBalance.modelPackage.get()).isEqualTo("com.example.visit.balance.model")
    assertThat(visitBalance.apiPackage.get()).isEqualTo("com.example.visit.balance.api")
    assertThat(alerts.mustRunAfter.getDependencies(alerts)).containsExactly(project.tasks.getByName("writeAlertsJson"))
    assertThat(visitBalance.mustRunAfter.getDependencies(visitBalance))
      .containsExactlyInAnyOrder(project.tasks.getByName("writeVisitBalanceJson"), alerts)

    assertThat(alerts.globalProperties.get()).isEqualTo(mapOf("models" to "ModelA,ModelB"))
    assertThat(alerts.ignoreFileOverride.isPresent).isFalse()
    assertThat(visitBalance.ignoreFileOverride.get().asFile).isEqualTo(project.file("openapi-generator-ignore-visit-balance"))
    assertThat(visitBalance.globalProperties.get()).isEmpty()
  }

  @Test
  fun `kotlin compiles generated sources after building the models`() {
    evaluate(model("alerts"), model("core-person"), plugins = listOf("org.jetbrains.kotlin.jvm"))
    val buildModelTasks = listOf("buildAlertsApiModel", "buildCorePersonApiModel").map { project.tasks.getByName(it) }

    val srcDirs = project.extensions.getByType(KotlinJvmProjectExtension::class.java).sourceSets.getByName("main").kotlin.srcDirs
    assertThat(srcDirs).contains(
      project.file("build/generated/alerts/src/main/kotlin"),
      project.file("build/generated/core-person/src/main/kotlin"),
    )
    listOf("compileKotlin", "compileTestKotlin").map { project.tasks.getByName(it) }.forEach { task ->
      assertThat(task.taskDependencies.getDependencies(task)).containsAll(buildModelTasks)
    }
  }

  @Test
  fun `ktlint runs after building the models and ignores generated sources`() {
    val handwritten = project.file("src/main/kotlin/Handwritten.kt").apply {
      parentFile.mkdirs()
      writeText("")
    }
    val generated = project.file("build/generated/alerts/src/main/kotlin/Generated.kt").apply {
      parentFile.mkdirs()
      writeText("")
    }
    evaluate(model("alerts"), model("core-person"), plugins = listOf("org.jetbrains.kotlin.jvm", "org.jlleitschuh.gradle.ktlint"))
    val buildModelTasks = listOf("buildAlertsApiModel", "buildCorePersonApiModel").map { project.tasks.getByName(it) }

    val ktlintTasks = project.tasks.withType(KtLintCheckTask::class.java) + project.tasks.withType(KtLintFormatTask::class.java)
    assertThat(ktlintTasks.map { it.name }).contains("runKtlintCheckOverMainSourceSet", "runKtlintFormatOverMainSourceSet")
    ktlintTasks.forEach { assertThat(it.mustRunAfter.getDependencies(it)).containsAll(buildModelTasks) }

    val mainSources = (project.tasks.getByName("runKtlintCheckOverMainSourceSet") as KtLintCheckTask).source.files
    assertThat(mainSources).contains(handwritten).doesNotContain(generated)
  }
}
