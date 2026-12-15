# build-logic

The `uk.gov.justice.digital.hmpps.domain-build` plugin. For each domain declared with `domain(...)` it creates the
tasks for its API client model, if it has one (`apimodel/ModelTasks.kt`), and its own test suite, if it has one
(`testsuites/TestTasks.kt`). It also works out which test suites a change needs (`selectTests` and `explainSelectTests`), and checks that a change to
any test selects the test suite that runs it (`checkTestSuites`, which `check` and every test task depend on). How to
use them is in the [main README](../README.md#generating-api-client-models); this page is for changing the code.

The `domain(...)` entries are data and live in the root `build.gradle.kts`; everything that processes them lives
here.

## Layout

The code is in package `uk.gov.justice.digital.hmpps.domainbuild` (not `build`, because the repository ignores any
directory called `build`).

| Package | What is in it |
| --- | --- |
| `domainbuild` | The plugin and its extension, `Domain` and `domain(...)`, which join the two below, and what they share (`FilePath`, `kebabToPascalCase`). |
| `domainbuild.apimodel` | Everything about a domain's API client model: `ModelConfiguration`, its tasks, its OpenAPI `Spec`, how two versions of a spec differ (`SpecDiff.kt`) and the code generated from it. |
| `domainbuild.testsuites` | Everything about a domain's test suites: `TestConfiguration`, `TestSuite` and the test tasks. |
| `domainbuild.testsuites.selection` | Which test suites a change needs: the `selectTests` and `explainSelectTests` tasks and the selection itself (path rules, import graph, report). Depends on `testsuites` and `apimodel`, never the other way. |

`apimodel` knows nothing about `testsuites`; `testsuites` uses `apimodel` to know what is generated from each spec; only the root package
knows both.

## How a selection works

1. `testsuites/selection/SelectTestsTask.kt`: the task reads the changed files (from `--changed-files` or git) and the mode.
2. `Selection.kt`, `selectWithSources`: builds the import graph (`ImportGraph.kt`) from the Kotlin sources, each read by
   `KotlinSourceFile.kt`. If that fails, everything runs. From the same sources it finds the unselectable tests
   (`UnselectableTests.kt`).
3. `Selection.kt`, `select`: classifies each changed file by its path (`PathRules.kt`), narrows a changed shared spec to
   the test suites using what changed in it (`SpecDiff.kt`, with the old version from `GitDiff.kt`), then adds the test suites that
   import it from the graph. Everything runs if `--run-all` is set, there are no changed files, or a file affects every
   test suite. What this repository's paths and packages mean, such as the shared packages, is in `SelectionPolicy.kt`.
4. `SelectionPlan.kt`: the result. `SelectionReport.kt` prints it as a GitHub matrix, a markdown summary (shadow and on mode)
   or a text table (`explainSelectTests`).
5. In shadow or on mode without `--run-all`, `selectTests` then fails if there are unselectable tests. Any other failure
   in `selectTests` in shadow or on mode (not `explainSelectTests`) prints every test suite and writes a warning to the
   summary file.

## Glossary

| Term | Meaning |
| --- | --- |
| test suite | A Gradle test task, run as one CI matrix job (`TestSuite`). |
| default test suite | `test`: every test not in a domain's own test suite. |
| own test suite | The `test<DomainName>` task of a domain with a `testPackageName` (a `TestConfiguration`). Its name doesn't always match the package (`testAgencyRegisters` runs `agency`). It owns the spec of the domain's model, if it has one. |
| package prefix | The application's root package, `uk.gov.justice.digital.hmpps.prisonerfromnomismigration`. |
| top-level package | A package directly below the prefix, such as `alerts` (`TopLevelPackage`). |
| source location | Where a Kotlin source file sits below the package prefix directory, such as `alerts/AlertsService.kt` (`SourceLocation`). |
| domain, domain package | A business area (`Domain`, declared with `domain(...)` as a model, an own test suite, or both) and its top-level package. A domain's tests are in its own test suite, or in `test`. |
| shared package | A top-level package used by every domain, such as `service` (`sharedPackages`). A change to it runs everything, and its imports aren't followed, except to find what a change to a shared spec affects. |
| spec | A model's OpenAPI specification, `openapi-specs/<name>-api-docs.json`, with its optional `openapi-ignores/<name>` (`Spec`), which selects the files to generate. |
| shared spec | A spec whose generated code every domain uses (`sharedSpecs`). A change to it selects the test suites that use what changed in it, found by `SpecDiff.kt`; everything runs if that can't be worked out, or if its generator ignore file changes. |
| spec changes | The schemas (including those referring to a changed one) and operations of a spec that changed or were removed, ignoring descriptions and examples (`SpecChanges`). A schema is generated as a model class and an operation's tag as an api class (`GeneratedClass`). |
| generated package | A package of code generated from a spec (`GeneratedPackage`). |
| impact | What a changed file needs tested, and the rule that decided it (`Impact`): `NoTestSuites`, `AllTestSuites` (including for a path no rule matches), or `SelectedTestSuites`: its domain's own test suite (`Own`), its importing test suites (`Importing`), or `test` (`Fallback`): for a spec with its own test suite that nothing imports, or for changes to a shared spec that a shared package imports or nothing imports. |
| classified file | A changed file with its impact (`ClassifiedFile`). |
| importing test suite | A test suite selected only because it imports the changed file or spec, with the reason (a `SelectedTestSuite.Importing`, with a `reason`). |
| import graph | Each import of the application's code by a file in a domain package, with the importing file's test suite (`ImportGraph`), built from the imports in `src/main/kotlin` and `src/test/kotlin`. Queried for the test suites importing a changed file, other than the file's own. |
| import target | What an import names (`ImportTarget.kt`): the files declaring it (`DeclaringFiles`); else a generated class of a spec (`ImportedGeneratedClass`), or for a wildcard import the whole generated package (`ImportedGeneratedPackage`); else its top-level package, as a wildcard import (`WholePackage`) or a name no parsed declaration matches, such as one from a deleted file or one the regexes missed (`UndeclaredName`), which any changed file in the package selects. |
| selection plan | The selected test suites, every test suite, the classified files, when everything runs, why, and the unselectable tests (`SelectionPlan`). |
| running test suite | The test suite whose task filter runs a test class, from its declared package (`ProjectTestSuites.testSuiteRunning`). |
| unselectable test | A test file whose running test suite a change to it would not select, such as one directly in `movements` (`UnselectableTest`). `checkTestSuites` and `selectTests` fail on one. |
| mode | `off` prints every test suite; `shadow` prints every test suite and writes what it would run; `on` prints only the selected test suites and writes what it runs (`SelectionMode`). |
