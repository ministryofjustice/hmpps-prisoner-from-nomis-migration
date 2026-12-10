package uk.gov.justice.digital.hmpps.domainbuild

private val kebabSeparatorRegex = "-[a-zA-Z]".toRegex()

internal fun String.kebabToPascalCase(): String = kebabSeparatorRegex.replace(this) {
  it.value.replace("-", "").uppercase()
}.replaceFirstChar { it.uppercase() }
