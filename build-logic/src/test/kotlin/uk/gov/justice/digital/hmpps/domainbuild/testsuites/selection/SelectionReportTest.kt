package uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import uk.gov.justice.digital.hmpps.domainbuild.FilePath
import uk.gov.justice.digital.hmpps.domainbuild.suites
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.TestSuite
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.ClassifiedFile
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.Impact.NoTestSuites
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.Impact.SelectedTestSuites
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.SelectedTestSuite.Importing
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.SelectionPlan
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.toMarkdown
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.toText

// The exact output is fixed by SelectTestsBehaviourTest; these cover what its fixture project can't reach.
class SelectionReportTest {
  private fun plan(files: List<ClassifiedFile>) = SelectionPlan(suites("testA"), suites("test", "testA"), files, null)

  @Test
  fun `the summary escapes markdown in file names`() {
    val file = ClassifiedFile(FilePath("docs/a|b <img src=x> [link](http://x) `code` c:\\d.md"), NoTestSuites("documentation"))

    assertThat(plan(listOf(file)).toMarkdown()).contains("docs/a\\|b &lt;img src=x&gt; \\[link\\]\\(http://x\\) \\`code\\` c:\\\\d.md").doesNotContain("<img")
  }

  @Test
  fun `the summary escapes markdown in the rule`() {
    val file = ClassifiedFile(FilePath("openapi-specs/a|b-api-docs.json"), NoTestSuites("spec a|b has no model"))

    assertThat(plan(listOf(file)).toMarkdown()).contains("| spec a\\|b has no model |")
  }

  @Test
  fun `the summary escapes markdown in the reasons of importing test suites`() {
    val file = ClassifiedFile(FilePath("a.kt"), SelectedTestSuites("rule", listOf(Importing(TestSuite("testA"), "imports a|b.kt"))))

    assertThat(plan(listOf(file)).toMarkdown()).contains("| `testA` (imports a\\|b.kt) |")
  }

  @Test
  fun `the summary lists the tests not selected by their test suite`() {
    val unselectable = UnselectableTest(FilePath("src/test/kotlin/movements/A|IntTest.kt"), TestSuite.DEFAULT, SelectedTestSuites("rule", TestSuite("testA")))

    assertThat(plan(emptyList()).copy(unselectableTests = listOf(unselectable)).toMarkdown()).endsWith(
      """
      |
      |### Tests not selected by their test suite
      |
      |Move these tests into a package with its own test suite.
      |
      || File | Run by | A change to it selects |
      || --- | --- | --- |
      || src/test/kotlin/movements/A\|IntTest.kt | `test` | `testA` |
      |
      """.trimMargin(),
    )
  }

  @Test
  fun `the text table caps long file lists`() {
    val files = (1..3).map { ClassifiedFile(FilePath("doc/$it.md"), NoTestSuites("documentation")) }

    val text = plan(files).toText(maxRows = 2)

    assertThat(text).contains("doc/2.md").doesNotContain("doc/3.md").endsWith("... and 1 more files\n")
  }
}
