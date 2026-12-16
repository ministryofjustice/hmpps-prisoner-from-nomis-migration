package uk.gov.justice.digital.hmpps.domainbuild.testsuites

import uk.gov.justice.digital.hmpps.domainbuild.apimodel.ProjectModels
import uk.gov.justice.digital.hmpps.domainbuild.apimodel.Spec
import uk.gov.justice.digital.hmpps.domainbuild.apimodel.spec

// The project's test suites, and its [models], which selection needs to know how the code under test is generated.
class ProjectTestSuites(val tests: List<TestConfiguration>, val models: ProjectModels) {
  init {
    requireOneSuitePerTestPackage()
    requireNoNestedTestPackages()
  }

  val packagePrefix: String get() = models.packagePrefix

  // test first, then the test suite of every domain with its own test package
  val allTestSuites: List<TestSuite> = listOf(TestSuite.DEFAULT) + tests.map { it.testSuite }.sorted()

  /** The longest test package that is, or contains, [packageName] (relative to the prefix), else its top-level package. */
  fun domainPackageOf(packageName: String): DomainPackage = tests
    .map { it.testPackageName }
    .filter { packageName == it || packageName.startsWith("$it.") }
    .maxByOrNull { it.length }
    .let { DomainPackage(it ?: packageName.substringBefore('.')) }

  /**
   * The test suite whose task runs the classes of the fully qualified [packageName]: that of the longest test package
   * that is, or contains, it, else `test`. Mirrors the filters in TestTasks.kt.
   */
  fun testSuiteRunning(packageName: String?): TestSuite {
    val relativePackage = packageName?.takeIf { it.startsWith("$packagePrefix.") }?.removePrefix("$packagePrefix.")
      ?: return TestSuite.DEFAULT
    return tests
      .filter { relativePackage == it.testPackageName || relativePackage.startsWith("${it.testPackageName}.") }
      .maxByOrNull { it.testPackageName.length }
      ?.testSuite ?: TestSuite.DEFAULT
  }

  fun testSuiteOfPackage(pkg: DomainPackage): TestSuite = tests.firstOrNull { it.testPackageName == pkg.name }?.testSuite ?: TestSuite.DEFAULT

  // the test suites of the test packages inside [pkg], for a package such as movements that has none of its own
  fun testSuitesBelow(pkg: DomainPackage): List<TestSuite> = tests
    .filter { it.testPackageName.startsWith("${pkg.name}.") }
    .map { it.testSuite }
    .sorted()

  // null when the spec's model, if it has one, has no test suite of its own
  fun testSuiteOfSpec(spec: Spec): TestSuite? = tests.firstOrNull { it.spec == spec }?.testSuite

  private fun requireOneSuitePerTestPackage() {
    val duplicates = tests.groupBy { it.testPackageName }.filterValues { it.size > 1 }.keys
    require(duplicates.isEmpty()) { "more than one test suite for the test packages: ${duplicates.joinToString()}" }
  }

  private fun requireNoNestedTestPackages() {
    val packages = tests.map { it.testPackageName }
    packages.forEach { inner ->
      val outer = packages.firstOrNull { inner.startsWith("$it.") }
      require(outer == null) { "test package $inner is inside the test package $outer, so tests in both would overlap" }
    }
  }
}
