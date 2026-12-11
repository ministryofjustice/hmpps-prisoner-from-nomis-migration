package uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection

import uk.gov.justice.digital.hmpps.domainbuild.FilePath
import uk.gov.justice.digital.hmpps.domainbuild.apimodel.GeneratedClass
import uk.gov.justice.digital.hmpps.domainbuild.apimodel.GeneratedPackage
import uk.gov.justice.digital.hmpps.domainbuild.apimodel.Spec
import uk.gov.justice.digital.hmpps.domainbuild.apimodel.SpecChanges
import uk.gov.justice.digital.hmpps.domainbuild.apimodel.spec
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.DomainPackage
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.ProjectTestSuites
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.TestSuite
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.ImportTarget.DeclaringFiles
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.ImportTarget.ImportedGeneratedClass
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.ImportTarget.ImportedGeneratedCode
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.ImportTarget.ImportedGeneratedPackage
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.ImportTarget.UndeclaredName
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.ImportTarget.WholePackage
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.SelectedTestSuite.Fallback
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.SelectedTestSuite.Importing
import java.io.File

// Which test suites use the code in a file, a package or generated code, other than the test suite the code belongs to.
class ImportGraph private constructor(
  private val imports: List<ResolvedImport>,
  private val generatedCodeImports: GeneratedCodeImports,
) {
  /** False when no import was recorded, which a real project never has: the parsing must have failed. */
  val hasImports get() = imports.isNotEmpty()

  /**
   * The test suites that import [path]. For a source file, the other test suites that import it or its package; for
   * a spec, the test suites that import its generated code, or `test` if nothing does and the model has its own test
   * suite. Each test suite is listed once, with the reason for its first import. Empty for shared packages, shared
   * specs (see [importingTestSuitesOfChanges]) and any other file.
   */
  fun importingTestSuitesOf(path: FilePath, suites: ProjectTestSuites): List<SelectedTestSuite> {
    val location = SourceLocation.of(path, suites.packagePrefix)
    val spec = path.spec
    return when {
      location != null && path.hasExtension("kt") -> importingSuitesOfSource(path, location, suites)
      spec != null -> importingSuitesOfSpec(spec, suites)
      else -> emptyList()
    }.firstReasonForEachSuite()
  }

  /**
   * The test suites that use what [changes] to a shared spec touch (see [GeneratedCodeImports]), each listed once.
   */
  fun importingTestSuitesOfChanges(changes: SpecChanges) = generatedCodeImports.importingTestSuitesOfChanges(changes).firstReasonForEachSuite()

  private fun importingSuitesOfSource(
    path: FilePath,
    location: SourceLocation,
    suites: ProjectTestSuites,
  ): List<SelectedTestSuite> {
    val pkg = location.packageName?.let(suites::domainPackageOf)
    if (pkg == null || pkg.isShared) return emptyList()
    val importsPackage = "imports package $pkg"
    val importersOfFile = importersOf { it is DeclaringFiles && path in it.paths }
      .importingBecause("imports ${location.relativePath}")
    val importersOfUndeclaredNames = importersOf { it == UndeclaredName(pkg) }.importingBecause(importsPackage)
    val importersOfPackage = importersOf { it == WholePackage(pkg) }.importingBecause(importsPackage)
    // a package that only has test suites below it has no test suite of its own to leave out
    val ownTestSuite = suites.testSuiteOfPackage(pkg).takeIf { suites.testSuitesBelow(pkg).isEmpty() }
    return (importersOfFile + importersOfUndeclaredNames + importersOfPackage).filter { it.testSuite != ownTestSuite }
  }

  private fun importingSuitesOfSpec(spec: Spec, suites: ProjectTestSuites): List<SelectedTestSuite> {
    val model = suites.models.modelOf(spec)
    if (spec.isShared || model == null) return emptyList()
    val importers = generatedCodeImports.testSuitesImporting(spec)
    return when {
      importers.isNotEmpty() -> importers.importingBecause("imports the $spec model")
      suites.testSuiteOfSpec(spec) != null -> listOf(Fallback(TestSuite.DEFAULT, "no importers of the $spec model found"))
      else -> emptyList()
    }
  }

  private fun importersOf(importsTarget: (ImportTarget) -> Boolean) = imports
    .filter { importsTarget(it.target) }
    .map { it.testSuite }
    .distinct()

  private fun List<TestSuite>.importingBecause(reason: String) = map { Importing(it, reason) }

  private fun List<SelectedTestSuite>.firstReasonForEachSuite() = distinctBy { it.testSuite }.sortedBy { it.testSuite }

  // Finds what an import names: the source files declaring it, else the generated packages containing it (and, for a
  // wildcard, the source files in that package too), else its package.
  private class ImportResolver(
    files: List<KotlinSourceFile>,
    private val generatedPackages: List<GeneratedPackage>,
    private val domainPackageOf: (String) -> DomainPackage,
  ) {
    private val filesByDeclaration = files
      .flatMap { file -> file.declarations.map { name -> (file.packageName to name) to file } }
      .groupBy({ it.first }, { it.second })

    fun targetsOf(import: KotlinImport): List<ImportTarget> {
      val declaringFiles = filesDeclaring(import)
      val generatedPackagesOfImport = generatedPackages.filter { it.contains(import.target) }
      return when {
        declaringFiles.isNotEmpty() -> listOf(DeclaringFiles(declaringFiles.map { it.path }))
        generatedPackagesOfImport.isNotEmpty() ->
          generatedPackagesOfImport.map { it.codeImportedAs(import) } + listOfNotNull(import.wholePackage)
        else -> listOfNotNull(import.wholePackage ?: import.undeclaredName)
      }
    }

    private fun GeneratedPackage.codeImportedAs(import: KotlinImport): ImportedGeneratedCode {
      val className = import.target.removePrefix(packageName).removePrefix(".").substringBefore('.')
      return when {
        className.isEmpty() -> ImportedGeneratedPackage(spec, kind)
        else -> ImportedGeneratedClass(spec, GeneratedClass(kind, className))
      }
    }

    private val KotlinImport.wholePackage get() = WholePackage(domainPackageOf(packageName)).takeIf { looksLikePackage && isWildcard }

    private val KotlinImport.undeclaredName get() = UndeclaredName(domainPackageOf(packageName)).takeIf { looksLikePackage }

    private fun filesDeclaring(import: KotlinImport): List<KotlinSourceFile> {
      val declaringFiles = import.declarationCandidates.firstNotNullOfOrNull { filesByDeclaration[it] }
      return declaringFiles.orEmpty()
    }
  }

  companion object {
    val EMPTY = ImportGraph(emptyList(), GeneratedCodeImports.NONE)

    /**
     * Builds the [ImportGraph] from the project's Kotlin sources, recording what each import of a file in a domain
     * package names, with its test suite. Imports by files in shared packages are recorded without one: they only
     * matter for changes to a shared spec.
     */
    fun build(sources: Map<FilePath, String>, suites: ProjectTestSuites): ImportGraph {
      val domainPackages = domainPackagesOf(sources.keys, suites)
      val files = sources
        .filterKeys { it in domainPackages }
        .map { (path, content) -> KotlinSourceFile.parse(path, content) }
      val resolver = ImportResolver(files, suites.models.generatedPackages, suites::domainPackageOf)
      val (sharedFiles, domainFiles) = files.partition { suites.hasNoTestSuite(domainPackages.getValue(it.path)) }
      val imports = domainFiles.flatMap { file ->
        val testSuite = suites.testSuiteOfPackage(domainPackages.getValue(file.path))
        file.importsBelow(suites.packagePrefix).flatMap(resolver::targetsOf).map { ResolvedImport(testSuite, it) }
      }
      val sharedPackageImports = sharedFiles.flatMap { file ->
        file.importsBelow(suites.packagePrefix).flatMap(resolver::targetsOf)
      }
      return ImportGraph(imports, GeneratedCodeImports.of(imports, sharedPackageImports))
    }

    // a shared package, or one such as movements that only has test suites below it, has no test suite for its imports
    private fun ProjectTestSuites.hasNoTestSuite(pkg: DomainPackage) = pkg.isShared || testSuitesBelow(pkg).isNotEmpty()

    // the domain package of each source file; classes in the prefix package itself are left out: they belong to no
    // domain
    private fun domainPackagesOf(paths: Set<FilePath>, suites: ProjectTestSuites) = paths
      .mapNotNull { path ->
        SourceLocation.of(path, suites.packagePrefix)?.packageName?.let { path to suites.domainPackageOf(it) }
      }
      .toMap()
  }
}

// Reads every Kotlin source of the project, keyed by path relative to the project directory. Fails if a directory or an
// entry in it can't be read, rather than skipping its importers.
fun readKotlinSources(projectDir: File): Map<FilePath, String> = kotlinSourceRoots
  .map { File(projectDir, it) }
  .filter { it.isDirectory }
  .flatMap(::kotlinFilesIn)
  .associate { FilePath(it.relativeTo(projectDir).invariantSeparatorsPath) to it.readText() }

private fun kotlinFilesIn(dir: File) = dir.walk()
  .onFail { _, e -> throw e }
  .onEach(::failIfUnreachable)
  .filter { it.isFile && it.extension == "kt" }
  .toList()

// an entry in a directory without execute permission is listed, but is neither a file nor a directory
private fun failIfUnreachable(entry: File) {
  if (!entry.isFile && !entry.isDirectory) throw AccessDeniedException(entry, reason = "Cannot read")
}
