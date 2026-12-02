package uk.gov.justice.digital.hmpps.testselection

fun suites(vararg names: String) = names.map(::TestSuite)

fun paths(vararg values: String) = values.map(::FilePath)

fun sources(vararg pathToContent: Pair<String, String>) = pathToContent.associate { (path, content) -> FilePath(path) to content }

fun specJson(schemas: String = "", paths: String = "") = """{"paths":{$paths},"components":{"schemas":{$schemas}}}"""

fun schemaJson(name: String, vararg properties: String) = """"$name":{"type":"object","properties":{${properties.joinToString(",") { """"$it":{"type":"string"}""" }}}}"""

fun operationJson(path: String, method: String, tag: String, status: String = "200") = """"$path":{"$method":{"tags":["$tag"],"responses":{"$status":{"description":"ok"}}}}"""
