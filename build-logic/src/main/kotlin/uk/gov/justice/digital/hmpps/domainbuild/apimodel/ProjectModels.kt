package uk.gov.justice.digital.hmpps.domainbuild.apimodel

import uk.gov.justice.digital.hmpps.domainbuild.apimodel.GeneratedCodeKind.API
import uk.gov.justice.digital.hmpps.domainbuild.apimodel.GeneratedCodeKind.MODEL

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
