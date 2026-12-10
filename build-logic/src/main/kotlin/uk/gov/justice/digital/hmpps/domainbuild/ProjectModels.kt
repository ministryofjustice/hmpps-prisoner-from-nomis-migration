package uk.gov.justice.digital.hmpps.domainbuild

import uk.gov.justice.digital.hmpps.domainbuild.model.GeneratedCodeKind
import uk.gov.justice.digital.hmpps.domainbuild.model.GeneratedCodeKind.API
import uk.gov.justice.digital.hmpps.domainbuild.model.GeneratedCodeKind.MODEL
import uk.gov.justice.digital.hmpps.domainbuild.model.ModelConfiguration
import uk.gov.justice.digital.hmpps.domainbuild.model.Spec

// The domains' models and test suites, and the package prefix their code lives under: what the selection needs to know
// about the project.
class ProjectModels(domains: List<Domain>, val packagePrefix: String) {
  val models: List<ModelConfiguration> = domains.mapNotNull { it.model }
  val tests: List<TestConfiguration> = domains.mapNotNull { it.test }.also(::requireOneSuitePerTestPackage)

  // test first, then the test suite of every domain with its own test package
  val allTestSuites: List<TestSuite> = listOf(TestSuite.DEFAULT) + tests.map { it.testSuite }.sorted()

  val generatedPackages: List<GeneratedPackage> = models.flatMap { model ->
    listOf(
      GeneratedPackage(model.generatedModelPackage(packagePrefix), model.spec, MODEL),
      GeneratedPackage(model.generatedApiPackage(packagePrefix), model.spec, API),
    )
  }

  fun testSuiteOfPackage(pkg: TopLevelPackage): TestSuite = tests.firstOrNull { it.testPackageName == pkg.name }?.testSuite ?: TestSuite.DEFAULT

  // null when the spec's model, if it has one, has no test suite of its own
  fun testSuiteOfSpec(spec: Spec): TestSuite? = tests.firstOrNull { it.spec == spec }?.testSuite

  fun modelOf(spec: Spec) = models.firstOrNull { it.spec == spec }

  private fun requireOneSuitePerTestPackage(tests: List<TestConfiguration>) {
    val duplicates = tests.groupBy { it.testPackageName }.filterValues { it.size > 1 }.keys
    require(duplicates.isEmpty()) { "more than one test suite for the test packages: ${duplicates.joinToString()}" }
  }
}

// A package of code generated from a model's spec.
data class GeneratedPackage(val packageName: String, val spec: Spec, val kind: GeneratedCodeKind) {
  fun contains(name: String) = name == packageName || name.startsWith("$packageName.")
}
