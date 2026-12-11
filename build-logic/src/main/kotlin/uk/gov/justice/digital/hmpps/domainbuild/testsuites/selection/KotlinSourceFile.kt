package uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection

import uk.gov.justice.digital.hmpps.domainbuild.FilePath

/**
 * What the import analysis needs from a Kotlin source file, read with regular expressions rather than a compiler: its
 * package, the names it declares at the top level (unindented lines) and the names it imports, without backticks or
 * aliases.
 */
data class KotlinSourceFile(
  val path: FilePath,
  val packageName: String?,
  val declarations: List<String>,
  val imports: List<String>,
) {
  // the imports of code below [packagePrefix], such as the application's own code
  fun importsBelow(packagePrefix: String) = imports.mapNotNull { KotlinImport.of(it, packagePrefix) }

  companion object {
    fun parse(path: FilePath, content: String) = KotlinSourceFile(
      path,
      packageRegex.find(content)?.groupValues?.get(1),
      content.lineSequence().mapNotNull(::declaredName).toList(),
      importRegex.findAll(content).map { it.groupValues[1].withoutBackticks() }.toList(),
    )
  }
}

private const val NAME = "(`[^`]+`|\\w+)"
private const val ANNOTATIONS = "(?:@\\w+(?:\\([^)]*\\))?\\s+)*"
private const val VISIBILITY = "public|private|internal|protected"
private const val CLASS_MODIFIERS = "abstract|open|final|sealed|data|enum|annotation|inner|value|inline"
private const val MEMBER_MODIFIERS = "const|lateinit|expect|actual|external|tailrec|suspend|operator|infix"
private const val MODIFIERS = "(?:(?:$VISIBILITY|$CLASS_MODIFIERS|$MEMBER_MODIFIERS)\\s+)*"
private const val RECEIVER = "(?:<[^>]*>\\s*)?(?:[\\w.?<>, ]+\\.)?"
private val declarationRegexes = listOf(
  Regex("^$ANNOTATIONS$MODIFIERS(?:fun\\s+)?(?:class|interface|object|typealias)\\s+$NAME"),
  Regex("^$ANNOTATIONS${MODIFIERS}fun\\s+$RECEIVER$NAME\\s*\\("),
  Regex("^$ANNOTATIONS$MODIFIERS(?:val|var)\\s+$RECEIVER$NAME\\s*(?::|=|by\\b|get\\b|$)"),
)
private val packageRegex = Regex("^package\\s+([\\w.]+)", RegexOption.MULTILINE)
private val importRegex = Regex("^import\\s+((?:`[^`]+`|[^\\s;`])+)", RegexOption.MULTILINE)

private fun declaredName(line: String): String? {
  val match = declarationRegexes.firstNotNullOfOrNull { it.find(line) }
  return match?.groupValues?.get(1)?.withoutBackticks()
}

private fun String.withoutBackticks() = replace("`", "")

// An import of code below a package prefix, such as <prefix>.alerts.AlertsService or <prefix>.alerts.*
class KotlinImport private constructor(qualifiedName: String, private val packagePrefix: String) {
  val isWildcard = qualifiedName.endsWith(".*")
  val target = qualifiedName.removeSuffix(".*")

  // the target below the package prefix, such as [alerts, AlertsService]
  val segments = target.removePrefix("$packagePrefix.").split('.')

  // a lower-case first segment that is either a wildcard or contains a further name, rather than a class in the prefix
  // package
  val looksLikePackage = segments.first().first().isLowerCase() && (segments.size > 1 || isWildcard)

  // each split of the target into a package and a declared name, longest package first, so that Outer.Inner and
  // Object.member resolve to the file declaring Outer / Object
  val declarationCandidates get() = (segments.size - 1 downTo 1).map { i -> packageOf(segments.take(i)) to segments[i] }

  // the package this import is of: all of a wildcard's segments, else all but the last
  val packageName get() = (if (isWildcard) segments else segments.dropLast(1)).joinToString(".")

  private fun packageOf(packageSegments: List<String>) = "$packagePrefix.${packageSegments.joinToString(".")}"

  companion object {
    // null for an import of anything other than code below the package prefix
    fun of(qualifiedName: String, packagePrefix: String): KotlinImport? {
      val isBelowPrefix = qualifiedName.startsWith("$packagePrefix.")
      return if (isBelowPrefix) KotlinImport(qualifiedName, packagePrefix) else null
    }
  }
}
