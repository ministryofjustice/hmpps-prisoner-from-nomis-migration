package uk.gov.justice.digital.hmpps.domainbuild.testsuites.selection

import uk.gov.justice.digital.hmpps.domainbuild.FilePath
import java.io.File

// Committed, uncommitted and untracked changes since the branch left `base`.
// Renames are reported as a delete and an add.
fun changedFilesSince(base: String, dir: File): List<String> {
  val mergeBase = mergeBase(base, dir)
  val changed = git(dir, "diff", "--name-only", "--no-renames", mergeBase)
  val untracked = git(dir, "ls-files", "--others", "--exclude-standard")
  return (changed + untracked).lines().filter { it.isNotBlank() }.distinct()
}

private fun git(dir: File, vararg args: String): String {
  val process = ProcessBuilder(listOf("git") + args).directory(dir).redirectErrorStream(true).start()
  val output = process.inputStream.bufferedReader().readText()
  check(process.waitFor() == 0) { "git ${args.joinToString(" ")} failed: $output" }
  return output
}

// A file as it was where the branch left `base`, or null if it did not exist then or git could not tell.
fun fileAtMergeBase(base: String, path: FilePath, dir: File): String? = runCatching {
  git(dir, "show", "${mergeBase(base, dir)}:${path.value}")
}.getOrNull()

private fun mergeBase(base: String, dir: File) = git(dir, "merge-base", base, "HEAD").trim()
