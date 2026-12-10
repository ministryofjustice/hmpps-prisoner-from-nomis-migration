package uk.gov.justice.digital.hmpps.domainbuild.testsuites

// A Gradle test task that runs a group of the integration tests;
// the CI matrix runs each selected test suite as its own job.
@JvmInline
value class TestSuite(val taskName: String) : Comparable<TestSuite> {
  override fun compareTo(other: TestSuite) = taskName.compareTo(other.taskName)

  override fun toString() = taskName

  companion object {
    // runs every test not in a model's own test suite
    val DEFAULT = TestSuite("test")
  }
}
