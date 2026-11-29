package uk.gov.justice.digital.hmpps.testselection

import java.io.File

// Which suites use the code in a file, a package or a generated model, other than the suite the code belongs to.
data class ImportGraph(
  val fileConsumers: Map<String, Set<String>> = emptyMap(),
  val wildcardConsumers: Map<String, Set<String>> = emptyMap(),
  val unresolvedConsumers: Map<String, Set<String>> = emptyMap(),
  val specConsumers: Map<String, Set<String>> = emptyMap(),
  val indexedFiles: Set<String> = emptySet(),
) {
  fun consumersOf(path: String, models: List<ModelConfiguration>, packagePrefix: String): List<ExtraSuite> {
    val extras = sortedMapOf<String, String>()
    fun add(suites: Set<String>?, why: String) = suites.orEmpty().forEach { extras.putIfAbsent(it, why) }

    val relative = sourceRelativePath(path, packagePrefix)
    val spec = specName(path)
    when {
      relative != null && path.endsWith(".kt") && '/' in relative -> {
        val pkg = relative.substringBefore('/')
        if (pkg !in sharedPackages) {
          // a file that is no longer in the sources, such as a deleted one, is matched by package
          if (path in indexedFiles) add(fileConsumers[path], "imports $relative") else add(unresolvedConsumers[pkg], "imports package $pkg")
          add(wildcardConsumers[pkg], "imports package $pkg")
        }
      }
      spec != null && spec !in sharedSpecs -> models.firstOrNull { it.name == spec }?.let { model ->
        val consumers = specConsumers[spec].orEmpty()
        if (consumers.isEmpty() && model.testPackageName != null) add(setOf("test"), "no importers of the $spec model found") else add(consumers, "imports the $spec model")
      }
    }
    return extras.map { (suite, why) -> ExtraSuite(suite, why) }
  }

  companion object {
    val EMPTY = ImportGraph()
  }
}

private class SourceFile(val path: String, val featurePackage: String, val declaredPackage: String?, val imports: List<String>, val declarations: List<String>)

private const val NAME = "(`[^`]+`|\\w+)"
private const val ANNOTATIONS = "(?:@\\w+(?:\\([^)]*\\))?\\s+)*"
private const val MODIFIERS = "(?:(?:public|private|internal|protected|abstract|open|final|sealed|data|enum|annotation|inner|value|inline|const|lateinit|expect|actual|external|tailrec|suspend|operator|infix)\\s+)*"
private const val RECEIVER = "(?:<[^>]*>\\s*)?(?:[\\w.?<>, ]+\\.)?"
private val declarationRegexes = listOf(
  Regex("^$ANNOTATIONS$MODIFIERS(?:fun\\s+)?(?:class|interface|object|typealias)\\s+$NAME"),
  Regex("^$ANNOTATIONS${MODIFIERS}fun\\s+$RECEIVER$NAME\\s*\\("),
  Regex("^$ANNOTATIONS$MODIFIERS(?:val|var)\\s+$RECEIVER$NAME\\s*(?::|=|by\\b|$)"),
)
private val packageRegex = Regex("^package\\s+([\\w.]+)", RegexOption.MULTILINE)
private val importRegex = Regex("^import\\s+([^\\s;]+)", RegexOption.MULTILINE)

private fun parse(path: String, featurePackage: String, content: String) = SourceFile(
  path,
  featurePackage,
  packageRegex.find(content)?.groupValues?.get(1),
  importRegex.findAll(content).map { it.groupValues[1].replace("`", "") }.toList(),
  content.lineSequence().mapNotNull { line -> declarationRegexes.firstNotNullOfOrNull { it.find(line) }?.groupValues?.get(1)?.replace("`", "") }.toList(),
)

private fun featurePackageOf(path: String, packagePrefix: String) = sourceRelativePath(path, packagePrefix)?.takeIf { '/' in it }?.substringBefore('/')

fun buildImportGraph(sources: Map<String, String>, models: List<ModelConfiguration>, packagePrefix: String): ImportGraph {
  val files = sources.mapNotNull { (path, content) -> featurePackageOf(path, packagePrefix)?.let { parse(path, it, content) } }
  val featurePackages = files.associate { it.path to it.featurePackage }
  val index = files.flatMap { file -> file.declarations.map { (file.declaredPackage to it) to file.path } }
    .groupBy({ it.first }, { it.second })
  val generatedPackages = models.flatMap { model -> listOf("model", "api").map { "$packagePrefix.${model.packageName}.$it" to model.name } }

  val fileEdges = mutableMapOf<String, MutableSet<String>>()
  val wildcardEdges = mutableMapOf<String, MutableSet<String>>()
  val unresolvedEdges = mutableMapOf<String, MutableSet<String>>()
  val specEdges = mutableMapOf<String, MutableSet<String>>()
  fun MutableMap<String, MutableSet<String>>.edge(key: String, suite: String) = getOrPut(key) { sortedSetOf() }.add(suite)

  // the longest package prefix with a declaration of that name, so that Outer.Inner and Object.member resolve to Outer / Object
  fun resolve(segments: List<String>) = (segments.size - 1 downTo 1).firstNotNullOfOrNull { i ->
    index["$packagePrefix.${segments.take(i).joinToString(".")}" to segments[i]]
  }.orEmpty()

  files.filter { it.featurePackage !in sharedPackages }.forEach { consumer ->
    val suite = suiteOfPackage(consumer.featurePackage, models)
    consumer.imports.filter { it.startsWith("$packagePrefix.") }.forEach { import ->
      val wildcard = import.endsWith(".*")
      val target = import.removeSuffix(".*")
      val segments = target.removePrefix("$packagePrefix.").split('.')
      val resolved = resolve(segments)
      val generated = generatedPackages.filter { (pkg) -> target == pkg || target.startsWith("$pkg.") }
      val pkg = segments.first()
      when {
        resolved.isNotEmpty() ->
          resolved
            .filter { featurePackages.getValue(it) !in sharedPackages && suiteOfPackage(featurePackages.getValue(it), models) != suite }
            .forEach { fileEdges.edge(it, suite) }
        generated.isNotEmpty() -> generated.forEach { (_, modelName) -> specEdges.edge(modelName, suite) }
        pkg.first().isLowerCase() && (segments.size > 1 || wildcard) && pkg !in sharedPackages && suiteOfPackage(pkg, models) != suite ->
          (if (wildcard) wildcardEdges else unresolvedEdges).edge(pkg, suite)
      }
    }
  }
  return ImportGraph(fileEdges, wildcardEdges, unresolvedEdges, specEdges, featurePackages.keys)
}

// Reads every Kotlin source of the project, keyed by path relative to the project directory.
fun readKotlinSources(projectDir: File): Map<String, String> = listOf("src/main/kotlin", "src/test/kotlin")
  .map { File(projectDir, it) }
  .filter { it.isDirectory }
  .flatMap { dir -> dir.walk().filter { it.isFile && it.extension == "kt" }.toList() }
  .associate { it.relativeTo(projectDir).invariantSeparatorsPath to it.readText() }
