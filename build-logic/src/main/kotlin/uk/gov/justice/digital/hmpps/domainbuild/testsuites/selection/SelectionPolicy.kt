package uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection

import uk.gov.justice.digital.hmpps.domainbuild.FilePath
import uk.gov.justice.digital.hmpps.domainbuild.apimodel.Spec
import uk.gov.justice.digital.hmpps.domainbuild.apimodel.spec
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.TopLevelPackage

// What this repository's paths and packages mean for its tests. The path rules (PathRules.kt) apply them in order.

// the directories of the main and test Kotlin sources, relative to the project directory
internal val kotlinSourceRoots = listOf("src/main/kotlin", "src/test/kotlin")

internal val sharedPackages = topLevelPackages(
  "service",
  "helpers",
  "helper",
  "config",
  "data",
  "listeners",
  "integration",
  "persistence",
  "wiremock",
  "nomisprisoner",
  "nomismappings",
)

// the schemas of these specs are used by every domain, so a change to one is mapped to the test suites that import
// what changed in it (SpecDiff.kt)
internal val TopLevelPackage.isShared get() = this in sharedPackages

internal val sharedSpecs = specs("nomis-prisoner", "nomis-mapping-service")

internal val Spec.isShared get() = this in sharedSpecs

// the shared spec whose spec file this is: not its generator ignore file
internal fun sharedSpecWithFile(path: FilePath): Spec? = path.spec?.takeIf { it.isShared && path == it.specFile }

private val selectorWorkflows = filePaths(".github/workflows/setup_test_matrix.yml", ".github/workflows/pipeline.yml")
private val notUsedByTestsFiles = filePaths("LICENSE", ".snyk", "sonar-project.properties", "Dockerfile", ".gitignore")
private val buildFiles = filePaths("build.gradle.kts", "settings.gradle.kts", "gradle.properties", ".java-version")
private val applicationInsights = "applicationinsights.*\\.json".toRegex()

internal fun FilePath.isSelectorWorkflow() = this in selectorWorkflows

internal fun FilePath.isRepositoryConfiguration() = isUnder(".github/")

internal fun FilePath.isResource() = isUnder("src/main/resources/", "src/test/resources/")

internal fun FilePath.isDeploymentConfiguration() = isUnder("helm_deploy/")

internal fun FilePath.isDocumentation() = isUnder("doc/") || hasExtension("md")

internal fun FilePath.isNotUsedByTests() = this in notUsedByTestsFiles || (isRootFile && isLocalRunConfiguration())

private fun FilePath.isLocalRunConfiguration() = isDockerCompose() || applicationInsights.matches(fileName)

private fun FilePath.isDockerCompose() = fileName.startsWith("docker-compose")

internal fun FilePath.isScript() = hasExtension("sh", "bash")

internal fun FilePath.isBuildConfiguration() = this in buildFiles || isBuildDirectory() || isGradleWrapper()

private fun FilePath.isBuildDirectory() = isUnder("gradle/", "build-logic/")

private fun FilePath.isGradleWrapper() = isRootFile && fileName.startsWith("gradlew")

private fun filePaths(vararg values: String) = values.map(::FilePath).toSet()

private fun topLevelPackages(vararg names: String) = names.map(::TopLevelPackage).toSet()

private fun specs(vararg names: String) = names.map(::Spec).toSet()
