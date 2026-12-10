package uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import uk.gov.justice.digital.hmpps.domainbuild.FilePath
import uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection.KotlinSourceFile

class KotlinSourceFileTest {
  private fun parse(content: String) = KotlinSourceFile.parse(FilePath("src/main/kotlin/a/b/File.kt"), content)

  private fun declarations(vararg lines: String) = parse(lines.joinToString("\n")).declarations

  @Test
  fun `the package is the one the file declares, or null when it declares none`() {
    assertThat(parse("// comment\npackage a.b.c\n\nclass A").packageName).isEqualTo("a.b.c")
    assertThat(parse("class A").packageName).isNull()
  }

  @Test
  fun `imports are the qualified names, including wildcards, without aliases, backticks or semicolons`() {
    val file = parse("package a\n\nimport a.b.C\nimport a.b.*\nimport a.b.D as E\nimport a.`fun`.F;\nimport a.b.`G H` as I\n\nclass A")

    assertThat(file.imports).containsExactly("a.b.C", "a.b.*", "a.b.D", "a.fun.F", "a.b.G H")
  }

  @Test
  fun `top-level classes, interfaces, objects and type aliases are declarations`() {
    val names = declarations("class A", "interface B", "fun interface C", "object D", "typealias E = String", "enum class F { X }")

    assertThat(names).containsExactly("A", "B", "C", "D", "E", "F")
  }

  @Test
  fun `top-level functions and properties are declarations`() {
    val names = declarations("fun a() = 1", "val b = 1", "var c: Int = 1", "val d by lazy { 1 }", "val e")

    assertThat(names).containsExactly("a", "b", "c", "d", "e")
  }

  @Test
  fun `backticked names are declared without their backticks`() {
    assertThat(declarations("class `A B`", "fun `c d`() = 1")).containsExactly("A B", "c d")
  }

  @Test
  fun `annotations and modifiers before a declaration are skipped`() {
    val names = declarations("@Suppress(\"x\") internal data class A(val a: Int)", "@JvmInline value class B(val b: String)", "private const val C = 1", "suspend fun d() = 1")

    assertThat(names).containsExactly("A", "B", "C", "d")
  }

  @Test
  fun `extension functions and properties are declared by their own name, not their receiver`() {
    val names = declarations("fun <T> List<T>.a() = this", "fun String?.b() = 1", "val Map<String, Int>.c: Int get() = size", "val String.d get() = length")

    assertThat(names).containsExactly("a", "b", "c", "d")
  }

  @Test
  fun `indented members and other lines are not top-level declarations`() {
    val names = declarations("class A {", "  fun member() = 1", "  val property = 1", "}", "// class Comment", "import a.B")

    assertThat(names).containsExactly("A")
  }
}
