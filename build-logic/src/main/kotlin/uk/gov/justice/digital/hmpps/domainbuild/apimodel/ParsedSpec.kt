package uk.gov.justice.digital.hmpps.domainbuild.apimodel

import tools.jackson.databind.json.JsonMapper

// A spec's schemas and operations, each as what defines it, so two versions can be compared.
internal class ParsedSpec(val schemas: Map<SchemaName, SpecDefinition>, val operations: Map<Operation, SpecOperation>) {
  private val referrers = schemas
    .flatMap { (schema, definition) -> definition.referencedSchemas().map { it to schema } }
    .groupBy({ it.first }, { it.second })

  fun tagsOf(operation: Operation) = operations[operation]?.tags.orEmpty()

  // the schemas and every schema that refers to one of them, directly or through others
  fun schemasReferringTo(changed: Collection<SchemaName>): Set<SchemaName> {
    val reached = linkedSetOf<SchemaName>()
    val queue = ArrayDeque(changed)
    while (queue.isNotEmpty()) {
      val schema = queue.removeFirst()
      if (reached.add(schema)) queue.addAll(referrers[schema].orEmpty())
    }
    return reached
  }

  companion object {
    /** Throws if [json] isn't a JSON object. */
    fun parse(json: String): ParsedSpec {
      val spec = mapper.readValue(json, Map::class.java)
      val inherited = listOf(spec["security"], spec.objectAt("components", "securitySchemes"))
      return ParsedSpec(
        spec.objectAt("components", "schemas").entries.associate { (name, schema) ->
          SchemaName(name) to SpecDefinition.of(schema)
        },
        spec.objectAt("paths").entries.flatMap { (urlPath, item) -> operationsOf(urlPath, item, inherited) }.toMap(),
      )
    }

    // an operation also depends on what it inherits: the spec's security and the parameters of its path
    private fun operationsOf(urlPath: String, pathItem: Any?, specInherited: List<Any?>) = pathItem.asObject().let { item ->
      val inherited = specInherited + item["parameters"]
      item.filterKeys { it in httpMethods }
        .map { (method, operation) -> Operation(method.uppercase(), urlPath) to SpecOperation.of(operation, inherited) }
    }
  }
}

internal class SpecOperation(val tags: Set<OperationTag>, val definition: SpecDefinition) {
  companion object {
    fun of(operation: Any?, inherited: List<Any?>): SpecOperation {
      val tags = operation.asObject()["tags"].asList().map { OperationTag(it.toString()) }
      return SpecOperation(
        tags.ifEmpty { listOf(OperationTag.DEFAULT) }.toSet(),
        SpecDefinition.of(listOf(operation) + inherited),
      )
    }
  }
}

// The JSON that defines a schema or an operation, without what only documents it: equal when they define the same.
@JvmInline
internal value class SpecDefinition private constructor(private val json: Any?) {
  fun referencedSchemas() = json.referencedSchemas()

  companion object {
    fun of(json: Any?) = SpecDefinition(json.withoutDocumentation())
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
