package uk.gov.justice.digital.hmpps.domainbuild.testsuites

// The package that decides which test suite code belongs to, relative to the package prefix: a test suite's test
// package such as movements.taps, else the top-level package such as alerts (see [ProjectTestSuites.domainPackageOf]).
// A top-level package is either a domain's code or code shared by every domain.
@JvmInline
value class DomainPackage(val name: String) {
  val topLevelPackage get() = name.substringBefore('.')

  override fun toString() = name
}
