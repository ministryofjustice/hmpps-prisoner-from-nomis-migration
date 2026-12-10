package uk.gov.justice.digital.hmpps.domainbuild.model

import uk.gov.justice.digital.hmpps.domainbuild.FilePath
import uk.gov.justice.digital.hmpps.domainbuild.sharedSpecs

// A model's OpenAPI spec, named as in openapi-specs/<name>-api-docs.json and openapi-generator-ignore-<name>.
@JvmInline
value class Spec(val name: String) {
  val isShared get() = this in sharedSpecs

  val specFile get() = FilePath("openapi-specs/$name-api-docs.json")

  // when it exists, it replaces the model's list of models to generate
  val ignoreFile get() = FilePath("openapi-generator-ignore-$name")

  override fun toString() = name

  companion object {
    // the shared spec whose spec file this is: not its generator ignore file
    fun sharedSpecWithFile(path: FilePath): Spec? = of(path)?.takeIf { it.isShared && path == it.specFile }

    // the spec whose spec file or generator ignore file this is, or null for any other file
    fun of(path: FilePath): Spec? {
      val match = specFileRegex.matchEntire(path.value) ?: ignoreFileRegex.matchEntire(path.value)
      return match?.groupValues?.get(1)?.let(::Spec)
    }
  }
}

private val specFileRegex = "openapi-specs/(.+)-api-docs\\.json".toRegex()
private val ignoreFileRegex = "openapi-generator-ignore-(.+)".toRegex()
