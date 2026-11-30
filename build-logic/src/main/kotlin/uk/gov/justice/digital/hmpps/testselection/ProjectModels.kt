package uk.gov.justice.digital.hmpps.testselection

// The models and the package prefix their code lives under: what the selection needs to know about the project.
class ProjectModels(private val models: List<ModelConfiguration>, val packagePrefix: String) {
  // test first, then the test suite of every model with its own test package
  val allTestSuites: List<TestSuite> =
    listOf(TestSuite.DEFAULT) + models.filter { it.hasOwnTestSuite }.map { it.testSuite }.sorted()

  fun testSuiteOfPackage(pkg: TopLevelPackage): TestSuite {
    val model = models.firstOrNull { it.testPackageName == pkg.name }
    return model?.testSuite ?: TestSuite.DEFAULT
  }

  fun modelOf(spec: Spec) = models.firstOrNull { it.spec == spec }
}
