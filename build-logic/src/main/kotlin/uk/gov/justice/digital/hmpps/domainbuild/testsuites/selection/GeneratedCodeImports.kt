package uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection

import uk.gov.justice.digital.hmpps.domainbuild.apimodel.GeneratedClass
import uk.gov.justice.digital.hmpps.domainbuild.apimodel.Spec
import uk.gov.justice.digital.hmpps.domainbuild.apimodel.SpecChanges
import uk.gov.justice.digital.hmpps.domainbuild.apimodel.spec
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.TestSuite
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.ImportTarget.ImportedGeneratedCode
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.SelectedTestSuite.Fallback
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.SelectedTestSuite.Importing

// Which test suites, and which shared packages, import the code the generator makes from a spec.
internal class GeneratedCodeImports private constructor(
  private val byTestSuite: Map<TestSuite, List<ImportedGeneratedCode>>,
  private val bySharedPackages: List<ImportedGeneratedCode>,
) {
  fun testSuitesImporting(spec: Spec) = byTestSuite.filterValues { codes -> codes.any { it.spec == spec } }.keys.toList()

  /**
   * The test suites that use what [changes] to a shared spec touch: those importing the generated class of a changed
   * schema or the api of a changed operation's tag, or all of a generated package. `test` is added if a shared package
   * imports one, or if nothing does.
   */
  fun importingTestSuitesOfChanges(changes: SpecChanges): List<SelectedTestSuite> {
    val importing = testSuitesImportingChanged(changes)
    return importing + listOfNotNull(fallbackForChanges(changes, importing))
  }

  private fun testSuitesImportingChanged(changes: SpecChanges) = byTestSuite.mapNotNull { (testSuite, codes) ->
    changedClassesImportedBy(codes, changes).takeIf { it.isNotEmpty() }
      ?.let { Importing(testSuite, "imports ${it.describe()}") }
  }

  // `test`, if a shared package imports a changed class, or if no test suite does
  private fun fallbackForChanges(changes: SpecChanges, importing: List<SelectedTestSuite>): Fallback? {
    val importedByShared = changedClassesImportedBy(bySharedPackages, changes)
    return when {
      importedByShared.isNotEmpty() -> "a shared package imports ${importedByShared.describe()}"
      importing.isEmpty() -> "no importers of ${changes.generatedClasses.describe()} found"
      else -> null
    }?.let { Fallback(TestSuite.DEFAULT, it) }
  }

  private fun changedClassesImportedBy(codes: List<ImportedGeneratedCode>, changes: SpecChanges) = changes.generatedClasses.filter { changed ->
    codes.any { it.spec == changes.spec && it.includes(changed) }
  }

  private fun List<GeneratedClass>.describe() = take(MAX_DESCRIBED).joinToString(", ") { it.describe() } +
    if (size > MAX_DESCRIBED) " and ${size - MAX_DESCRIBED} more" else ""

  companion object {
    val NONE = GeneratedCodeImports(emptyMap(), emptyList())

    private const val MAX_DESCRIBED = 3

    fun of(imports: List<ResolvedImport>, sharedPackageImports: List<ImportTarget>) = GeneratedCodeImports(
      imports.groupBy({ it.testSuite }, { it.target }).mapValues { (_, targets) -> targets.generatedCode() },
      sharedPackageImports.generatedCode(),
    )

    private fun List<ImportTarget>.generatedCode() = filterIsInstance<ImportedGeneratedCode>()
  }
}
