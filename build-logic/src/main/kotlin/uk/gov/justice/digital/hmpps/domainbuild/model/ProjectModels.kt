package uk.gov.justice.digital.hmpps.domainbuild.model

import uk.gov.justice.digital.hmpps.domainbuild.model.GeneratedCodeKind.API
import uk.gov.justice.digital.hmpps.domainbuild.model.GeneratedCodeKind.MODEL

// The project's models, and the package prefix its code lives under.
class ProjectModels(val models: List<ModelConfiguration>, val packagePrefix: String) {
  val generatedPackages: List<GeneratedPackage> = models.flatMap { model ->
    listOf(
      GeneratedPackage(model.generatedModelPackage(packagePrefix), model.spec, MODEL),
      GeneratedPackage(model.generatedApiPackage(packagePrefix), model.spec, API),
    )
  }

  fun modelOf(spec: Spec) = models.firstOrNull { it.spec == spec }
}

// A package of code generated from a model's spec.
data class GeneratedPackage(val packageName: String, val spec: Spec, val kind: GeneratedCodeKind) {
  fun contains(name: String) = name == packageName || name.startsWith("$packageName.")
}
