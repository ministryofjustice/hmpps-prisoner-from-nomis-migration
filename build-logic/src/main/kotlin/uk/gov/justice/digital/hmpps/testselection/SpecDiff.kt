package uk.gov.justice.digital.hmpps.testselection

import tools.jackson.databind.json.JsonMapper

// An operation of a spec: an HTTP method on a path.
data class Operation(val method: String, val path: String) {
  override fun toString() = "$method $path"
}

// An operation that changed or was removed, with the tags it had before and after, as each tag has an api class.
data class ChangedOperation(val operation: Operation, val tags: Set<OperationTag>)

// The schemas and operations of a spec that changed or were removed: those the test suites using the spec may notice.
data class SpecChanges(val schemas: Set<SchemaName>, val operations: List<ChangedOperation>) {
  val isEmpty get() = schemas.isEmpty() && operations.isEmpty()

  // the model of each changed schema, then the api of each tag of a changed operation
  val generatedClasses = (schemas.map { it.generatedClass } + operations.flatMap { it.tags }.map { it.generatedClass })
    .distinct()

  val summary get() = "changed schemas: ${schemas.size}, operations: ${operations.size}"
}

/**
 * What changed in [spec]: [readBaseFile] gives the file as it was before the change, [readCurrentFile] as it is now.
 * Null if either can't be read or parsed, in which case what changed is unknown.
 */
fun readSpecChanges(
  spec: Spec,
  readBaseFile: (FilePath) -> String?,
  readCurrentFile: (FilePath) -> String?,
): SpecChanges? {
  return runCatching {
    val oldSpec = readBaseFile(spec.specFile) ?: return null
    val newSpec = readCurrentFile(spec.specFile) ?: return null
    diffSpecs(oldSpec, newSpec)
  }.getOrNull()
}

/**
 * Compares two versions of a spec's JSON, schema by schema and operation by operation, ignoring descriptions and
 * examples. Reports the changed and removed schemas, adding the schemas that refer to one, and the changed and removed
 * operations. Added schemas and operations can't affect code that doesn't use them yet, so they are left out.
 * Throws if either spec isn't a JSON object.
 */
fun diffSpecs(oldSpec: String, newSpec: String): SpecChanges {
  val old = ParsedSpec.parse(oldSpec)
  val new = ParsedSpec.parse(newSpec)
  val changedSchemas = old.schemas.keys.filter { old.schemas[it] != new.schemas[it] }
  return SpecChanges(
    new.schemasReferringTo(changedSchemas),
    old.operations.keys.filter { old.operations[it]?.content != new.operations[it]?.content }
      .map { ChangedOperation(it, old.tagsOf(it) + new.tagsOf(it)) },
  )
}

private class ParsedSpec(val schemas: Map<SchemaName, Any?>, val operations: Map<Operation, SpecOperation>) {
  private val referrers = schemas
    .flatMap { (schema, content) -> content.referencedSchemas().map { it to schema } }
    .groupBy({ it.first }, { it.second })

  fun tagsOf(operation: Operation) = operations[operation]?.tags.orEmpty()

  // the schemas and every schema that refers to one of them, directly or through others
  fun schemasReferringTo(changed: List<SchemaName>): Set<SchemaName> {
    val reached = linkedSetOf<SchemaName>()
    val queue = ArrayDeque(changed)
    while (queue.isNotEmpty()) {
      val schema = queue.removeFirst()
      if (reached.add(schema)) queue.addAll(referrers[schema].orEmpty())
    }
    return reached
  }

  companion object {
    fun parse(json: String): ParsedSpec {
      val spec = mapper.readValue(json, Map::class.java)
      val inherited = listOf(spec["security"], spec.objectAt("components", "securitySchemes"))
        .map { it.withoutDocumentation() }
      return ParsedSpec(
        spec.objectAt("components", "schemas").entries.associate { (name, schema) ->
          SchemaName(name) to schema.withoutDocumentation()
        },
        spec.objectAt("paths").entries.flatMap { (path, item) -> operationsOf(path, item, inherited) }.toMap(),
      )
    }

    // an operation also depends on what it inherits: the spec's security and the parameters of its path
    private fun operationsOf(path: String, pathItem: Any?, specInherited: List<Any?>) = pathItem.asObject().let { item ->
      val inherited = specInherited + item["parameters"].withoutDocumentation()
      item.filterKeys { it in httpMethods }
        .map { (method, operation) -> Operation(method.uppercase(), path) to SpecOperation.of(operation, inherited) }
    }
  }
}

private class SpecOperation(val tags: Set<OperationTag>, val content: Any?) {
  companion object {
    fun of(operation: Any?, inherited: List<Any?>): SpecOperation {
      val tags = operation.asObject()["tags"].asList().map { OperationTag(it.toString()) }
      val content = listOf(operation.withoutDocumentation()) + inherited
      return SpecOperation(tags.ifEmpty { listOf(OperationTag.DEFAULT) }.toSet(), content)
    }
  }
}

private val mapper = JsonMapper()
private val httpMethods = setOf("get", "put", "post", "delete", "options", "head", "patch", "trace")
private val documentation = setOf("description", "example", "examples")
private const val SCHEMA_REFERENCE_PREFIX = "#/components/schemas/"

private fun Any?.asObject() = (this as? Map<*, *>).orEmpty().mapKeys { it.key.toString() }

private fun Any?.asList() = this as? List<*> ?: emptyList<Any?>()

private fun Any?.objectAt(vararg keys: String) = keys.fold(this) { node, key -> node.asObject()[key] }.asObject()

// Drops what documents rather than defines. In a map of property names to schemas, a property called description stays.
private fun Any?.withoutDocumentation(isPropertyMap: Boolean = false): Any? = when (this) {
  is Map<*, *> -> entries.filterNot { (key, _) -> key in documentation && !isPropertyMap }.associate { (key, value) ->
    key to value.withoutDocumentation(isPropertyMap = key == "properties" && !isPropertyMap)
  }
  is List<*> -> map { it.withoutDocumentation() }
  else -> this
}

private fun Any?.referencedSchemas(): List<SchemaName> = when (this) {
  is Map<*, *> -> entries.flatMap { (key, value) -> value.referencedSchemaOf(key) }
  is List<*> -> flatMap { it.referencedSchemas() }
  else -> emptyList()
}

private fun Any?.referencedSchemaOf(key: Any?): List<SchemaName> {
  val reference = (this as? String)?.takeIf { key == "\$ref" && it.startsWith(SCHEMA_REFERENCE_PREFIX) }
  return reference?.let { listOf(SchemaName(it.removePrefix(SCHEMA_REFERENCE_PREFIX))) } ?: referencedSchemas()
}
