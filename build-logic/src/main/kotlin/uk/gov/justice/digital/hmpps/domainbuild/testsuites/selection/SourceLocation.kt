package uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection

import uk.gov.justice.digital.hmpps.domainbuild.FilePath

// Where a source file sits below the package prefix directory.
@JvmInline
value class SourceLocation(val relativePath: String) {
  // the package below the prefix, such as alerts.service, or null for a class in the prefix package itself
  val packageName: String?
    get() = relativePath.substringBeforeLast('/', "").takeIf { it.isNotEmpty() }?.replace('/', '.')

  companion object {
    // null for anything that is not a source file of the application with this package prefix
    fun of(path: FilePath, packagePrefix: String): SourceLocation? {
      val prefixDirectory = packagePrefix.replace('.', '/')
      return kotlinSourceRoots
        .map { root -> "$root/$prefixDirectory/" }
        .firstOrNull { path.value.startsWith(it) }
        ?.let { path.value.removePrefix(it) }
        ?.takeIf { it.isNotEmpty() }
        ?.let(::SourceLocation)
    }
  }
}
