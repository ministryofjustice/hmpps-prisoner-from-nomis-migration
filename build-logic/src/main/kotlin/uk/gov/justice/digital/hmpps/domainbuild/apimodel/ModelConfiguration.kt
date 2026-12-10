package uk.gov.justice.digital.hmpps.domainbuild.apimodel

import uk.gov.justice.digital.hmpps.domainbuild.kebabToPascalCase
import java.io.File
import java.io.Serializable

data class ModelConfiguration(
  val name: String,
  val packageName: String,
  val url: String,
  val models: String = "",
  val hasProductionVersion: Boolean = true,
) : Serializable {
  fun toBuildModelTaskName(): String = "build${name.kebabToPascalCase()}ApiModel"
  fun toWriteJsonTaskName(): String = "write${name.kebabToPascalCase()}Json"
  fun toReadProductionVersionTaskName(): String = "read${name.kebabToPascalCase()}ProductionVersion"
  val spec: Spec
    get() = Spec(name)
  fun generatedModelPackage(packagePrefix: String) = "$packagePrefix.$packageName.model"
  fun generatedApiPackage(packagePrefix: String) = "$packagePrefix.$packageName.api"

  fun input(projectDir: File): String = "$projectDir/${spec.specFile}"
  val output: String
    get() = name
}
