package uk.gov.justice.digital.hmpps.domainbuild.testsuites

import uk.gov.justice.digital.hmpps.domainbuild.apimodel.ProjectModels
import uk.gov.justice.digital.hmpps.domainbuild.apimodel.Spec
import uk.gov.justice.digital.hmpps.domainbuild.apimodel.spec

// The project's test suites, and its [models], which selection needs to know how the code under test is generated.
class ProjectTestSuites(val tests: List<TestConfiguration>, val models: ProjectModels) {
  init {
    requireOneSuitePerTestPackage()
  }

  val packagePrefix: String get() = models.packagePrefix

  // test first, then the test suite of every domain with its own test package
  val allTestSuites: List<TestSuite> = listOf(TestSuite.DEFAULT) + tests.map { it.testSuite }.sorted()

  fun testSuiteOfPackage(pkg: TopLevelPackage): TestSuite = tests.firstOrNull { it.testPackageName == pkg.name }?.testSuite ?: TestSuite.DEFAULT

  // null when the spec's model, if it has one, has no test suite of its own
  fun testSuiteOfSpec(spec: Spec): TestSuite? = tests.firstOrNull { it.spec == spec }?.testSuite

  private fun requireOneSuitePerTestPackage() {
    val duplicates = tests.groupBy { it.testPackageName }.filterValues { it.size > 1 }.keys
    require(duplicates.isEmpty()) { "more than one test suite for the test packages: ${duplicates.joinToString()}" }
  }
}
