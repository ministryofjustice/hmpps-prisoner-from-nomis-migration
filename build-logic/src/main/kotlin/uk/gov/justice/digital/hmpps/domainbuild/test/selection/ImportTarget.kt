package uk.gov.justice.digital.hmpps.domainbuild.test.selection

import uk.gov.justice.digital.hmpps.domainbuild.FilePath
import uk.gov.justice.digital.hmpps.domainbuild.model.GeneratedClass
import uk.gov.justice.digital.hmpps.domainbuild.model.GeneratedCodeKind
import uk.gov.justice.digital.hmpps.domainbuild.model.Spec
import uk.gov.justice.digital.hmpps.domainbuild.test.TestSuite
import uk.gov.justice.digital.hmpps.domainbuild.test.TopLevelPackage

// An import of another file, generated code or a package below the prefix, by a file in a domain package.
internal data class ResolvedImport(val testSuite: TestSuite, val target: ImportTarget)

// What an import names.
internal sealed interface ImportTarget {
  data class DeclaringFiles(val paths: List<FilePath>) : ImportTarget

  // a wildcard import of a package
  data class WholePackage(val pkg: TopLevelPackage) : ImportTarget

  // a name in the package that no parsed declaration matches: one the regexes missed, or one from a deleted file, so
  // it may be in any file of the package
  data class UndeclaredName(val pkg: TopLevelPackage) : ImportTarget

  sealed interface ImportedGeneratedCode : ImportTarget {
    val spec: Spec

    fun includes(changed: GeneratedClass): Boolean
  }

  data class ImportedGeneratedClass(override val spec: Spec, val generatedClass: GeneratedClass) : ImportedGeneratedCode {
    override fun includes(changed: GeneratedClass) = generatedClass == changed
  }

  // a wildcard import of a generated package
  data class ImportedGeneratedPackage(override val spec: Spec, val kind: GeneratedCodeKind) : ImportedGeneratedCode {
    override fun includes(changed: GeneratedClass) = kind == changed.kind
  }
}
