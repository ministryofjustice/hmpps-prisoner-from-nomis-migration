package uk.gov.justice.digital.hmpps.domainbuild

import org.gradle.api.Project
import org.gradle.api.internal.project.ProjectInternal
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.TestSuite

fun suites(vararg names: String) = names.map(::TestSuite)

fun paths(vararg values: String) = values.map(::FilePath)

fun sources(vararg pathToContent: Pair<String, String>) = pathToContent.associate { (path, content) -> FilePath(path) to content }

fun specJson(schemas: String = "", paths: String = "") = """{"paths":{$paths},"components":{"schemas":{$schemas}}}"""

fun schemaJson(name: String, vararg properties: String) = """"$name":{"type":"object","properties":{${properties.joinToString(",") { """"$it":{"type":"string"}""" }}}}"""

fun operationJson(path: String, method: String, tag: String, status: String = "200") = """"$path":{"$method":{"tags":["$tag"],"responses":{"$status":{"description":"ok"}}}}"""

fun modelDomain(name: String, testPackageName: String? = null, hasProductionVersion: Boolean = true) = domain(
  name = name,
  packageName = name.replace("-", "."),
  testPackageName = testPackageName,
  url = "http://localhost/$name",
  models = "ModelA,ModelB",
  hasProductionVersion = hasProductionVersion,
)

fun Project.evaluateDomains(vararg domains: Domain, plugins: List<String> = emptyList()) {
  (listOf("java", "org.openapi.generator") + plugins).forEach { pluginManager.apply(it) }
  pluginManager.apply(DomainBuildPlugin::class.java)
  extensions.configure(DomainBuildExtension::class.java) {
    this.domains.set(domains.toList())
    packagePrefix.set("com.example")
  }
  (this as ProjectInternal).evaluate()
}
