package uk.gov.justice.digital.hmpps.domainbuild.apimodel

import uk.gov.justice.digital.hmpps.domainbuild.FilePath

/**
 * What changed in [spec]: [readBaseFile] gives the file as it was before the change, [readCurrentFile] as it is now.
 * Null if either can't be read or parsed, in which case what changed is unknown.
 */
fun readSpecChanges(
  spec: Spec,
  readBaseFile: (FilePath) -> String?,
  readCurrentFile: (FilePath) -> String?,
): SpecChanges? = runCatching {
  readBaseFile(spec.specFile)?.let { oldSpec ->
    readCurrentFile(spec.specFile)?.let { newSpec -> diffSpecs(spec, oldSpec, newSpec) }
  }
}.getOrNull()

/**
 * Compares two versions of [spec]'s JSON, schema by schema and operation by operation, ignoring descriptions and
 * examples. Reports the changed and removed schemas, adding the schemas that refer to one, and the changed and removed
 * operations. Added schemas and operations can't affect code that doesn't use them yet, so they are left out.
 * Throws if either spec isn't a JSON object.
 */
fun diffSpecs(spec: Spec, oldSpec: String, newSpec: String): SpecChanges {
  val old = ParsedSpec.parse(oldSpec)
  val new = ParsedSpec.parse(newSpec)
  return SpecChanges(spec, new.schemasReferringTo(changedSchemas(old, new)), changedOperations(old, new))
}

private fun changedSchemas(old: ParsedSpec, new: ParsedSpec) = old.schemas
  .filter { (name, definition) -> new.schemas[name] != definition }
  .keys

private fun changedOperations(old: ParsedSpec, new: ParsedSpec) = old.operations
  .filter { (operation, oldOperation) -> new.operations[operation]?.definition != oldOperation.definition }
  .keys
  .map { ChangedOperation(it, old.tagsOf(it) + new.tagsOf(it)) }
