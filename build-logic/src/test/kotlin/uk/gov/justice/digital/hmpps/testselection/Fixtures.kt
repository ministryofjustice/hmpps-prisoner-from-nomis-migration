package uk.gov.justice.digital.hmpps.testselection

fun suites(vararg names: String) = names.map(::TestSuite)

fun paths(vararg values: String) = values.map(::FilePath)
