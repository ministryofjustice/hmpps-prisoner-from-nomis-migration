package uk.gov.justice.digital.hmpps.domainbuild

import uk.gov.justice.digital.hmpps.domainbuild.Impact.AllTestSuites
import uk.gov.justice.digital.hmpps.domainbuild.Impact.NoTestSuites
import uk.gov.justice.digital.hmpps.domainbuild.Impact.SelectedTestSuites
import uk.gov.justice.digital.hmpps.domainbuild.model.spec

/**
 * Works out a changed file's [Impact] from its path alone: no test suite, every test suite (including for a path no
 * rule matches), or its domain's test suite. A shared spec is every test suite here; [select] narrows it by what
 * changed in it.
 */
fun classify(path: FilePath, models: ProjectModels) = ClassifiedFile(path, impactOf(path, models))

private fun impactOf(path: FilePath, models: ProjectModels): Impact = when {
  path.isSelectorWorkflow() -> AllTestSuites("selector workflow")
  path.isRepositoryConfiguration() -> NoTestSuites(".github: workflows and repository config")
  path.isResource() -> AllTestSuites("resources")
  path.isDeploymentConfiguration() -> NoTestSuites("helm_deploy: deployment config")
  path.isDocumentation() -> NoTestSuites("documentation")
  path.isNotUsedByTests() -> NoTestSuites("not used by the tests")
  path.isScript() -> NoTestSuites("script")
  path.isBuildConfiguration() -> AllTestSuites("build configuration")
  else -> sourceImpact(path, models) ?: specImpact(path, models) ?: AllTestSuites("unclassified, runs everything")
}

private fun sourceImpact(path: FilePath, models: ProjectModels): Impact? {
  val location = SourceLocation.of(path, models.packagePrefix) ?: return null
  return when (val pkg = location.topLevelPackage) {
    null -> AllTestSuites("application root class")
    in sharedPackages -> AllTestSuites("shared package $pkg")
    else -> SelectedTestSuites("domain package $pkg", models.testSuiteOfPackage(pkg))
  }
}

private fun specImpact(path: FilePath, models: ProjectModels): Impact? {
  val spec = path.spec ?: return null
  return when {
    spec.isShared -> AllTestSuites("shared spec $spec")
    models.modelOf(spec) == null -> NoTestSuites("spec $spec has no model")
    else -> SelectedTestSuites("spec $spec", models.testSuiteOfSpec(spec) ?: TestSuite.DEFAULT)
  }
}
