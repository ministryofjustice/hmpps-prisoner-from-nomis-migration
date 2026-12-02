package uk.gov.justice.digital.hmpps.testselection

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class SpecDiffTest {
  private fun schemas(changes: SpecChanges) = changes.schemas.map { it.value }

  private fun operations(changes: SpecChanges) = changes.operations.map { it.operation.toString() }

  @Test
  fun `reports changed and removed schemas and operations, but not added ones`() {
    val old = specJson(
      schemaJson("Kept", "a") + "," + schemaJson("Changed", "a") + "," + schemaJson("Removed", "a"),
      operationJson("/kept", "get", "kept-resource") + "," + operationJson("/changed", "get", "changed-resource") + "," +
        operationJson("/removed", "delete", "removed-resource"),
    )
    val new = specJson(
      schemaJson("Kept", "a") + "," + schemaJson("Changed", "a", "b") + "," + schemaJson("Added", "a"),
      operationJson("/kept", "get", "kept-resource") + "," + operationJson("/changed", "get", "changed-resource", "201") + "," +
        operationJson("/added", "post", "added-resource"),
    )

    val changes = diffSpecs(old, new)

    assertThat(schemas(changes)).containsExactlyInAnyOrder("Changed", "Removed")
    assertThat(operations(changes)).containsExactlyInAnyOrder("GET /changed", "DELETE /removed")
  }

  @Test
  fun `a changed operation has the tags it had before and after`() {
    val old = specJson(paths = operationJson("/a", "get", "old-resource"))
    val new = specJson(paths = operationJson("/a", "get", "new-resource"))

    assertThat(diffSpecs(old, new).operations.single().tags).containsExactlyInAnyOrder(OperationTag("old-resource"), OperationTag("new-resource"))
  }

  @Test
  fun `changing only descriptions and examples is no change, but a property called description is`() {
    val old = specJson(
      """"A":{"type":"object","description":"old","example":{"x":1},"properties":{"x":{"type":"string","description":"old","examples":["a"]}}}""",
      """"/a":{"get":{"tags":["t"],"description":"old","responses":{"200":{"description":"old","content":{"application/json":{"example":"a"}}}}}}""",
    )
    val described = specJson(
      """"A":{"type":"object","description":"new","example":{"x":2},"properties":{"x":{"type":"string","description":"new","examples":["b"]}}}""",
      """"/a":{"get":{"tags":["t"],"description":"new","responses":{"200":{"description":"new","content":{"application/json":{"example":"b"}}}}}}""",
    )
    val withDescriptionProperty = specJson(
      """"A":{"type":"object","description":"old","example":{"x":1},"properties":{"x":{"type":"string","description":"old","examples":["a"]},"description":{"type":"string"}}}""",
    )

    assertThat(diffSpecs(old, described).isEmpty).isTrue()
    assertThat(schemas(diffSpecs(old, withDescriptionProperty))).containsExactly("A")
  }

  @Test
  fun `a schema that refers to a changed schema, directly or through others, is changed, even in a cycle`() {
    fun refTo(name: String) = """"properties":{"p":{"${'$'}ref":"#/components/schemas/$name"}}"""
    fun schema(name: String, body: String) = """"$name":{"type":"object",$body}"""
    fun specWithLeaf(leaf: String) = specJson(
      listOf(
        schema("Leaf", """"required":["$leaf"]"""),
        schema("Middle", refTo("Leaf")),
        schema("Top", refTo("Middle")),
        schema("Loop", refTo("LoopBack")),
        schema("LoopBack", """"properties":{"p":{"${'$'}ref":"#/components/schemas/Loop"},"q":{"${'$'}ref":"#/components/schemas/Leaf"}}"""),
        schema("Unrelated", refTo("Other")),
        schema("Other", """"required":["x"]"""),
      ).joinToString(","),
    )

    val changes = diffSpecs(specWithLeaf("a"), specWithLeaf("b"))

    assertThat(schemas(changes)).containsExactlyInAnyOrder("Leaf", "Middle", "Top", "Loop", "LoopBack")
  }

  @Test
  fun `a change to what operations inherit changes every operation`() {
    fun spec(security: String = "read", schemeUrl: String = "a", pathParameter: String = "x") = """{
      "security":[{"bearer-jwt":["$security"]}],
      "paths":{
        "/a":{"parameters":[{"name":"$pathParameter","in":"query"}],"get":{"tags":["a-resource"]}},
        "/b":{"get":{"tags":["b-resource"]}}
      },
      "components":{"securitySchemes":{"bearer-jwt":{"type":"http","description":"$schemeUrl"}},"schemas":{}}
    }"""

    assertThat(operations(diffSpecs(spec(), spec(security = "write")))).containsExactlyInAnyOrder("GET /a", "GET /b")
    assertThat(operations(diffSpecs(spec(), spec(pathParameter = "y")))).containsExactly("GET /a")
    assertThat(diffSpecs(spec(), spec(schemeUrl = "b")).isEmpty).isTrue()
  }

  @Test
  fun `a security scheme change changes every operation`() {
    fun spec(scheme: String) = """{
      "paths":{"/a":{"get":{"tags":["a-resource"]}},"/b":{"get":{"tags":["b-resource"]}}},
      "components":{"securitySchemes":{"bearer-jwt":{"type":"$scheme"}},"schemas":{}}
    }"""

    assertThat(operations(diffSpecs(spec("http"), spec("apiKey")))).containsExactlyInAnyOrder("GET /a", "GET /b")
  }

  @Test
  fun `a spec that cannot be parsed is an error`() {
    assertThatThrownBy { diffSpecs("{", specJson()) }.isInstanceOf(RuntimeException::class.java)
    assertThatThrownBy { diffSpecs(specJson(), "[]") }.isInstanceOf(RuntimeException::class.java)
  }

  @Test
  fun `the changes of a spec come from its base and current files, unknown when either cannot be read or parsed`() {
    val spec = Spec("nomis-prisoner")
    val old = specJson(schemaJson("A", "a"))
    val new = specJson(schemaJson("A", "b"))

    assertThat(readSpecChanges(spec, { old }, { new })?.schemas).containsExactly(SchemaName("A"))
    assertThat(readSpecChanges(spec, { null }, { new })).isNull()
    assertThat(readSpecChanges(spec, { old }, { null })).isNull()
    assertThat(readSpecChanges(spec, { "{" }, { new })).isNull()
    assertThat(readSpecChanges(spec, { old }, { "{" })).isNull()
    assertThat(readSpecChanges(spec, { old }, { error("unreadable") })).isNull()
    assertThat(readSpecChanges(spec, { error("unreadable") }, { new })).isNull()
  }

  @Test
  fun `the changes name the generated classes and say how many schemas and operations changed`() {
    val old = specJson(
      schemaJson("CourtCase", "a"),
      operationJson("/a", "get", "NOMIS / DPS Mapping lookup") + "," + operationJson("/b", "get", "NOMIS / DPS Mapping lookup"),
    )
    val new = specJson(
      schemaJson("CourtCase", "b"),
      operationJson("/a", "get", "NOMIS / DPS Mapping lookup", "201") + "," + operationJson("/b", "get", "NOMIS / DPS Mapping lookup", "201"),
    )

    val changes = diffSpecs(old, new)

    assertThat(changes.generatedClasses).containsExactly(
      GeneratedClass(GeneratedCodeKind.MODEL, "CourtCase"),
      GeneratedClass(GeneratedCodeKind.API, "NOMISDPSMappingLookupApi"),
    )
    assertThat(changes.summary).isEqualTo("changed schemas: 1, operations: 2")
  }
}
