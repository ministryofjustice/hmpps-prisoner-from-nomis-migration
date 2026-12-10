package uk.gov.justice.digital.hmpps.domainbuild

import uk.gov.justice.digital.hmpps.domainbuild.model.Spec

// A file's path relative to the project directory, as git reports it.
@JvmInline
value class FilePath(val value: String) {
  val fileName get() = value.substringAfterLast('/')

  val isRootFile get() = '/' !in value

  val spec get() = Spec.of(this)

  fun isUnder(vararg dirs: String) = dirs.any { value.startsWith(it) }

  fun hasExtension(vararg extensions: String) = extensions.any { value.endsWith(".$it") }

  override fun toString() = value
}

// a list of changed files, ignoring blank lines and surrounding spaces
fun List<String>.toFilePaths() = filter { it.isNotBlank() }.map { FilePath(it.trim()) }
