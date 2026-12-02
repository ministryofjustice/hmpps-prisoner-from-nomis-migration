package uk.gov.justice.digital.hmpps.testselection

import uk.gov.justice.digital.hmpps.testselection.ImportGraph.ImportTarget.DeclaringFiles
import uk.gov.justice.digital.hmpps.testselection.ImportGraph.ImportTarget.ImportedGeneratedClass
import uk.gov.justice.digital.hmpps.testselection.ImportGraph.ImportTarget.ImportedGeneratedCode
import uk.gov.justice.digital.hmpps.testselection.ImportGraph.ImportTarget.ImportedGeneratedPackage
import uk.gov.justice.digital.hmpps.testselection.ImportGraph.ImportTarget.UndeclaredName
import uk.gov.justice.digital.hmpps.testselection.ImportGraph.ImportTarget.WholePackage
import uk.gov.justice.digital.hmpps.testselection.SelectedTestSuite.Fallback
import uk.gov.justice.digital.hmpps.testselection.SelectedTestSuite.Importing
import java.io.File

// Which test suites use the code in a file, a package or generated code, other than the test suite the code belongs to.
class ImportGraph private constructor(
  private val imports: List<ResolvedImport>,
  private val sharedPackageImports: List<ImportTarget>,
) {
  /**
   * The test suites that import [path]. For a source file, the other test suites that import it or its package; for
   * a spec, the test suites that import its generated code, or `test` if nothing does and the model has its own test
   * suite. Each test suite is listed once, with the reason for its first import. Empty for shared packages, shared
   * specs (see [importingTestSuitesOfChanges]) and any other file.
   */
  fun importingTestSuitesOf(path: FilePath, models: ProjectModels): List<SelectedTestSuite> {
    val location = SourceLocation.of(path, models.packagePrefix)
    val spec = path.spec
    return when {
      location != null && path.hasExtension("kt") -> importingSuitesOfSource(path, location, models)
      spec != null -> importingSuitesOfSpec(spec, models)
      else -> emptyList()
    }.firstReasonForEachSuite()
  }

  /**
   * The test suites that use what [changes] to a shared spec touch: those importing the generated class of a changed
   * schema or the api of a changed operation's tag, or all of a generated package. `test` is added if a shared package
   * imports one, or if nothing does.
   */
  fun importingTestSuitesOfChanges(changes: SpecChanges): List<SelectedTestSuite> {
    val importing = testSuitesImportingChanged(changes)
    val fallback = fallbackForChanges(changes, importing)
    return (importing + listOfNotNull(fallback)).firstReasonForEachSuite()
  }

  private fun testSuitesImportingChanged(changes: SpecChanges) = imports
    .groupBy({ it.testSuite }, { it.target })
    .mapNotNull { (testSuite, targets) ->
      changedClassesImportedBy(targets, changes).takeIf { it.isNotEmpty() }
        ?.let { Importing(testSuite, "imports ${it.describe()}") }
    }

  // `test`, if a shared package imports a changed class, or if no test suite does
  private fun fallbackForChanges(changes: SpecChanges, importing: List<SelectedTestSuite>): Fallback? {
    val importedByShared = changedClassesImportedBy(sharedPackageImports, changes)
    return when {
      importedByShared.isNotEmpty() -> "a shared package imports ${importedByShared.describe()}"
      importing.isEmpty() -> "no importers of ${changes.generatedClasses.describe()} found"
      else -> null
    }?.let { Fallback(TestSuite.DEFAULT, it) }
  }

  private fun changedClassesImportedBy(targets: List<ImportTarget>, changes: SpecChanges): List<GeneratedClass> {
    val importedCode = targets.filterIsInstance<ImportedGeneratedCode>().filter { it.spec == changes.spec }
    return changes.generatedClasses.filter { changed -> importedCode.any { it.includes(changed) } }
  }

  private fun List<GeneratedClass>.describe() = take(MAX_DESCRIBED).joinToString(", ") { it.describe() } +
    if (size > MAX_DESCRIBED) " and ${size - MAX_DESCRIBED} more" else ""

  private fun importingSuitesOfSource(
    path: FilePath,
    location: SourceLocation,
    models: ProjectModels,
  ): List<SelectedTestSuite> {
    val pkg = location.topLevelPackage
    if (pkg == null || pkg.isShared) return emptyList()
    val importsPackage = "imports package $pkg"
    val importersOfFile = importersOf { it is DeclaringFiles && path in it.paths }
      .importingBecause("imports ${location.relativePath}")
    val importersOfUndeclaredNames = importersOf { it == UndeclaredName(pkg) }.importingBecause(importsPackage)
    val importersOfPackage = importersOf { it == WholePackage(pkg) }.importingBecause(importsPackage)
    val ownTestSuite = models.testSuiteOfPackage(pkg)
    return (importersOfFile + importersOfUndeclaredNames + importersOfPackage).filter { it.testSuite != ownTestSuite }
  }

  private fun importingSuitesOfSpec(spec: Spec, models: ProjectModels): List<SelectedTestSuite> {
    val model = models.modelOf(spec)
    if (spec.isShared || model == null) return emptyList()
    val importers = importersOf { it is ImportedGeneratedCode && it.spec == spec }
    return when {
      importers.isNotEmpty() -> importers.importingBecause("imports the $spec model")
      model.hasOwnTestSuite -> listOf(Fallback(TestSuite.DEFAULT, "no importers of the $spec model found"))
      else -> emptyList()
    }
  }

  private fun importersOf(importsTarget: (ImportTarget) -> Boolean) = imports
    .filter { importsTarget(it.target) }
    .map { it.testSuite }
    .distinct()

  private fun List<TestSuite>.importingBecause(reason: String) = map { Importing(it, reason) }

  private fun List<SelectedTestSuite>.firstReasonForEachSuite() = distinctBy { it.testSuite }.sortedBy { it.testSuite }

  // An import of another file, generated code or a package below the prefix, by a file in a domain package.
  private data class ResolvedImport(val testSuite: TestSuite, val target: ImportTarget)

  private sealed interface ImportTarget {
    data class DeclaringFiles(val paths: List<FilePath>) : ImportTarget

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

    // a wildcard import of a package
    data class WholePackage(val pkg: TopLevelPackage) : ImportTarget

    // a name in the package that no parsed declaration matches: one the regexes missed, or one from a deleted file, so
    // it may be in any file of the package
    data class UndeclaredName(val pkg: TopLevelPackage) : ImportTarget
  }

  // Finds what an import names: the source files declaring it, else the generated packages containing it (and, for a
  // wildcard, the source files in that package too), else its package.
  private class ImportResolver(files: List<KotlinSourceFile>, private val generatedPackages: List<GeneratedPackage>) {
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

    private val KotlinImport.wholePackage get() = WholePackage(topLevelPackage).takeIf { looksLikePackage && isWildcard }

    private val KotlinImport.undeclaredName get() = UndeclaredName(topLevelPackage).takeIf { looksLikePackage }

    private fun filesDeclaring(import: KotlinImport): List<KotlinSourceFile> {
      val declaringFiles = import.declarationCandidates.firstNotNullOfOrNull { filesByDeclaration[it] }
      return declaringFiles.orEmpty()
    }
  }

  companion object {
    val EMPTY = ImportGraph(emptyList(), emptyList())

    private const val MAX_DESCRIBED = 3

    /**
     * Builds the [ImportGraph] from the project's Kotlin sources, recording what each import of a file in a domain
     * package names, with its test suite. Imports by files in shared packages are recorded without one: they only
     * matter for changes to a shared spec.
     */
    fun build(sources: Map<FilePath, String>, models: ProjectModels): ImportGraph {
      val domainPackages = domainPackagesOf(sources.keys, models)
      val files = sources
        .filterKeys { it in domainPackages }
        .map { (path, content) -> KotlinSourceFile.parse(path, content) }
      val resolver = ImportResolver(files, models.generatedPackages)
      val (sharedFiles, domainFiles) = files.partition { domainPackages.getValue(it.path).isShared }
      val imports = domainFiles.flatMap { file ->
        val testSuite = models.testSuiteOfPackage(domainPackages.getValue(file.path))
        file.importsBelow(models.packagePrefix).flatMap(resolver::targetsOf).map { ResolvedImport(testSuite, it) }
      }
      val sharedPackageImports = sharedFiles.flatMap { file ->
        file.importsBelow(models.packagePrefix).flatMap(resolver::targetsOf)
      }
      return ImportGraph(imports, sharedPackageImports)
    }

    // the top-level package of each source file; classes in the prefix package itself are left out: they belong to no
    // domain
    private fun domainPackagesOf(paths: Set<FilePath>, models: ProjectModels) = paths
      .mapNotNull { path -> SourceLocation.of(path, models.packagePrefix)?.topLevelPackage?.let { path to it } }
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
