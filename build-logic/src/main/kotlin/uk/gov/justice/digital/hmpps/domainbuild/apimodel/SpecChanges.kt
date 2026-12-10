package uk.gov.justice.digital.hmpps.domainbuild.apimodel

// The schemas and operations of a spec that changed or were removed: those the test suites using the spec may notice.
data class SpecChanges(val spec: Spec, val schemas: Set<SchemaName>, val operations: List<ChangedOperation>) {
  val isEmpty get() = schemas.isEmpty() && operations.isEmpty()

  // the model of each changed schema, then the api of each tag of a changed operation
  val generatedClasses = (schemas.map { it.generatedClass } + operations.flatMap { it.apiClasses }).distinct()

  val summary get() = "changed schemas: ${schemas.size}, operations: ${operations.size}"
}

// An operation that changed or was removed, with the tags it had before and after, as each tag has an api class.
data class ChangedOperation(val operation: Operation, val tags: Set<OperationTag>) {
  val apiClasses get() = tags.map { it.generatedClass }
}

// An operation of a spec: an HTTP method on a URL path.
data class Operation(val method: String, val urlPath: String) {
  override fun toString() = "$method $urlPath"
}
