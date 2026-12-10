package uk.gov.justice.digital.hmpps.testselection

import java.io.Serializable

/**
 * One area of the code, declared in the build script: a [ModelConfiguration] if it has an API to generate a client for,
 * a [TestConfiguration] if its tests run as their own test suite, or both.
 */
data class Domain(val model: ModelConfiguration?, val test: TestConfiguration?) : Serializable

/**
 * Declares a [Domain] named [name] with code in [packageName]. A [url] makes it a model; a [testPackageName] makes its
 * tests a test suite of their own, which then owns the model's spec if there is one.
 */
fun domain(
  name: String,
  packageName: String,
  testPackageName: String? = null,
  url: String? = null,
  models: String = "",
  hasProductionVersion: Boolean = true,
): Domain {
  require(url != null || testPackageName != null) {
    "domain $name has neither a url nor a testPackageName, so it does nothing"
  }
  return Domain(
    model = url?.let { ModelConfiguration(name, packageName, it, models, hasProductionVersion) },
    test = testPackageName?.let { TestConfiguration(name, it, modelName = name.takeIf { url != null }) },
  )
}

/**
 * The tests in [testPackageName] run as the test suite named after [name]. [modelName] is the model whose spec it owns,
 * if any.
 */
data class TestConfiguration(
  val name: String,
  val testPackageName: String,
  val modelName: String? = null,
) : Serializable {
  fun toTestTaskName(): String = "test${name.kebabToPascalCase()}"
  val testSuite: TestSuite
    get() = TestSuite(toTestTaskName())
  val spec: Spec?
    get() = modelName?.let(::Spec)
}

private val kebabSeparatorRegex = "-[a-zA-Z]".toRegex()

internal fun String.kebabToPascalCase(): String = kebabSeparatorRegex.replace(this) {
  it.value.replace("-", "").uppercase()
}.replaceFirstChar { it.uppercase() }
