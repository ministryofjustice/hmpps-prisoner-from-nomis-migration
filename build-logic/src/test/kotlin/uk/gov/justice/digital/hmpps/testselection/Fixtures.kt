package uk.gov.justice.digital.hmpps.testselection

fun suites(vararg names: String) = names.map(::TestSuite)

fun paths(vararg values: String) = values.map(::FilePath)

fun sources(vararg pathToContent: Pair<String, String>) = pathToContent.associate { (path, content) -> FilePath(path) to content }
