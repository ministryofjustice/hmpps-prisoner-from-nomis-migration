package uk.gov.justice.digital.hmpps.domainbuild.apimodel

import uk.gov.justice.digital.hmpps.domainbuild.FilePath

// A model's OpenAPI spec, named as in openapi-specs/<name>-api-docs.json and openapi-ignores/<name>.
@JvmInline
value class Spec(val name: String) {
  val specFile get() = FilePath("openapi-specs/$name-api-docs.json")

  // when it exists, it selects which files to generate; otherwise everything is generated
  val ignoreFile get() = FilePath("openapi-ignores/$name")

  override fun toString() = name

  companion object {
    // the spec whose spec file or generator ignore file this is, or null for any other file
    fun of(path: FilePath): Spec? {
      val match = specFileRegex.matchEntire(path.value) ?: ignoreFileRegex.matchEntire(path.value)
      return match?.groupValues?.get(1)?.let(::Spec)
    }
  }
}

// the spec whose spec file or generator ignore file this is
val FilePath.spec get() = Spec.of(this)

private val specFileRegex = "openapi-specs/(.+)-api-docs\\.json".toRegex()
private val ignoreFileRegex = "openapi-ignores/(.+)".toRegex()
