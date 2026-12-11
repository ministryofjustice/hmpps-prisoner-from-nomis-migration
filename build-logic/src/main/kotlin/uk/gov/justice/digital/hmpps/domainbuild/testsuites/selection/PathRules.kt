package uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection

import uk.gov.justice.digital.hmpps.domainbuild.FilePath
import uk.gov.justice.digital.hmpps.domainbuild.apimodel.spec
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.ProjectTestSuites
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.TestSuite
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.Impact.AllTestSuites
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.Impact.NoTestSuites
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.Impact.SelectedTestSuites
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.SelectedTestSuite.Own

/**
 * Works out a changed file's [Impact] from its path alone: no test suite, every test suite (including for a path no
 * rule matches), or its domain's test suite. A shared spec is every test suite here; [select] narrows it by what
 * changed in it.
 */
fun classify(path: FilePath, suites: ProjectTestSuites) = ClassifiedFile(path, impactOf(path, suites))

private fun impactOf(path: FilePath, suites: ProjectTestSuites): Impact = when {
  path.isSelectorWorkflow() -> AllTestSuites("selector workflow")
  path.isRepositoryConfiguration() -> NoTestSuites(".github: workflows and repository config")
  path.isResource() -> AllTestSuites("resources")
  path.isDeploymentConfiguration() -> NoTestSuites("helm_deploy: deployment config")
  path.isDocumentation() -> NoTestSuites("documentation")
  path.isNotUsedByTests() -> NoTestSuites("not used by the tests")
  path.isScript() -> NoTestSuites("script")
  path.isBuildConfiguration() -> AllTestSuites("build configuration")
  else -> sourceImpact(path, suites) ?: specImpact(path, suites) ?: AllTestSuites("unclassified, runs everything")
}

private fun sourceImpact(path: FilePath, suites: ProjectTestSuites): Impact? {
  val location = SourceLocation.of(path, suites.packagePrefix) ?: return null
  val packageName = location.packageName ?: return AllTestSuites("application root class")
  val pkg = suites.domainPackageOf(packageName)
  val suitesBelow = suites.testSuitesBelow(pkg)
  return when {
    pkg.isShared -> AllTestSuites("shared package $pkg")
    suitesBelow.isNotEmpty() -> SelectedTestSuites("package $pkg has test suites below it", suitesBelow.map(::Own))
    else -> SelectedTestSuites("domain package $pkg", suites.testSuiteOfPackage(pkg))
  }
}

private fun specImpact(path: FilePath, suites: ProjectTestSuites): Impact? {
  val spec = path.spec ?: return null
  return when {
    spec.isShared -> AllTestSuites("shared spec $spec")
    suites.models.modelOf(spec) == null -> NoTestSuites("spec $spec has no model")
    else -> SelectedTestSuites("spec $spec", suites.testSuiteOfSpec(spec) ?: TestSuite.DEFAULT)
  }
}
