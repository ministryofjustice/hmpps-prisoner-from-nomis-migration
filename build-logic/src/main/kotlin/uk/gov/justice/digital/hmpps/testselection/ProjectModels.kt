package uk.gov.justice.digital.hmpps.testselection

import uk.gov.justice.digital.hmpps.testselection.GeneratedCodeKind.API
import uk.gov.justice.digital.hmpps.testselection.GeneratedCodeKind.MODEL

// The models and the package prefix their code lives under: what the selection needs to know about the project.
class ProjectModels(private val models: List<ModelConfiguration>, val packagePrefix: String) {
  // test first, then the test suite of every model with its own test package
  val allTestSuites: List<TestSuite> =
    listOf(TestSuite.DEFAULT) + models.filter { it.hasOwnTestSuite }.map { it.testSuite }.sorted()

  val generatedPackages: List<GeneratedPackage> = models.flatMap { model ->
    listOf(
      GeneratedPackage(model.generatedModelPackage(packagePrefix), model.spec, MODEL),
      GeneratedPackage(model.generatedApiPackage(packagePrefix), model.spec, API),
    )
  }

  fun testSuiteOfPackage(pkg: TopLevelPackage): TestSuite {
    val model = models.firstOrNull { it.testPackageName == pkg.name }
    return model?.testSuite ?: TestSuite.DEFAULT
  }

  fun modelOf(spec: Spec) = models.firstOrNull { it.spec == spec }
}

// A package of code generated from a model's spec.
data class GeneratedPackage(val packageName: String, val spec: Spec, val kind: GeneratedCodeKind) {
  fun contains(name: String) = name == packageName || name.startsWith("$packageName.")
}
