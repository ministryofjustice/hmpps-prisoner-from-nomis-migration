package uk.gov.justice.digital.hmpps.domainbuild.test

import uk.gov.justice.digital.hmpps.domainbuild.kebabToPascalCase
import uk.gov.justice.digital.hmpps.domainbuild.model.Spec
import java.io.Serializable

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
