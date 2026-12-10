package uk.gov.justice.digital.hmpps.domainbuild.testsuites

// A package directly below the package prefix, such as alerts: either a domain's code or code shared by every domain.
@JvmInline
value class TopLevelPackage(val name: String) {
  override fun toString() = name
}
