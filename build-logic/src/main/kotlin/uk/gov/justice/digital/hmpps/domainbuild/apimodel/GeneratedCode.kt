package uk.gov.justice.digital.hmpps.domainbuild.apimodel

import uk.gov.justice.digital.hmpps.domainbuild.apimodel.GeneratedCodeKind.API
import uk.gov.justice.digital.hmpps.domainbuild.apimodel.GeneratedCodeKind.MODEL

// What the generator makes from a spec: a class for each schema (in the model package) and for each operation tag (in
// the api package).
enum class GeneratedCodeKind(val label: String) {
  MODEL("schema"),
  API("API"),
}

// A class the generator makes, such as the model of a schema or the api of an operation tag.
data class GeneratedClass(val kind: GeneratedCodeKind, val name: String) {
  fun describe() = "${kind.label} $name"
}

// A schema's name in a spec's components.schemas.
@JvmInline
value class SchemaName(val value: String) {
  val generatedClass get() = GeneratedClass(MODEL, className(value))

  override fun toString() = value
}

// An operation's tag, which the generator turns into an api class.
@JvmInline
value class OperationTag(val value: String) {
  val generatedClass get() = GeneratedClass(API, className(value) + "Api")

  companion object {
    // the tag the generator uses for an operation without one
    val DEFAULT = OperationTag("default")
  }

  override fun toString() = value
}

// Like the generator: each run of letters and digits is capitalised and the runs are joined, so
// "NOMIS / DPS Mapping lookup" becomes NOMISDPSMappingLookup
private fun className(name: String) = name
  .split(nonAlphanumeric)
  .filter { it.isNotEmpty() }
  .joinToString("") { it.replaceFirstChar(Char::uppercase) }

private val nonAlphanumeric = Regex("[^A-Za-z0-9]+")

// A package of code generated from a model's spec.
data class GeneratedPackage(val packageName: String, val spec: Spec, val kind: GeneratedCodeKind) {
  fun contains(name: String) = name == packageName || name.startsWith("$packageName.")
}
