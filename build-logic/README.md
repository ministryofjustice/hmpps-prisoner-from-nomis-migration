# build-logic

The `uk.gov.justice.digital.hmpps.selective-tests` plugin. It creates the tasks for each API client model
(`ModelTasks.kt`) and works out which test suites a change needs (`selectTests` and `explainSelectTests`). How to use
them is in the [main README](../README.md#generating-api-client-models); this page is for changing the code.

The `ModelConfiguration` entries are data and live in the root `build.gradle.kts`; everything that processes them lives
here. The code is in package `testselection` because the repository ignores any directory called `build`.

## How a selection works

1. `SelectiveTestsPlugin.kt`: the tasks read the changed files (from `--changed-files` or git) and the mode.
2. `Selection.kt`, `select`: classifies each changed file by its path (`PathRules.kt`). Everything runs if `--run-all` is
   set, there are no changed files, or a file affects every test suite. What this repository's paths and packages mean,
   such as the shared packages, is in `SelectionPolicy.kt`.
3. `SelectionPlan.kt`: the result. `SelectionReport.kt` prints it as a GitHub matrix, a markdown summary (shadow mode)
   or a text table (`explainSelectTests`).

## Glossary

| Term | Meaning |
| --- | --- |
| test suite | A Gradle test task, run as one CI matrix job (`TestSuite`). |
| default test suite | `test`: every test not in a model's own test suite. |
| own test suite | The `test<ModelName>` task of a model with a `testPackageName`. Its name doesn't always match the package (`testAgencyRegisters` runs `agency`). |
| package prefix | The application's root package, `uk.gov.justice.digital.hmpps.prisonerfromnomismigration`. |
| top-level package | A package directly below the prefix, such as `alerts` (`TopLevelPackage`). |
| source location | Where a Kotlin source file sits below the package prefix directory, such as `alerts/AlertsService.kt` (`SourceLocation`). |
| domain, domain package | A business area and its top-level package. A domain's tests are in its model's own test suite, or in `test`. |
| shared package | A top-level package used by every domain, such as `service` (`sharedPackages`). A change to it runs everything. |
| spec | A model's OpenAPI specification, `openapi-specs/<name>-api-docs.json`, with its optional `openapi-generator-ignore-<name>` (`Spec`). |
| shared spec | A spec whose generated code every domain uses (`sharedSpecs`). A change to it runs everything. |
| impact | What a changed file needs tested, and the rule that decided it (`Impact`): `NoTestSuites`, `AllTestSuites` (including for a path no rule matches), or `SelectedTestSuites`: the test suite of its domain or, for a spec, of its model (`test` if the model has no own test suite). |
| classified file | A changed file with its impact (`ClassifiedFile`). |
| selection plan | The selected test suites, every test suite, the classified files and, when everything runs, why (`SelectionPlan`). |
| mode | `off` prints every test suite; `shadow` prints every test suite and writes what it would run; `on` prints only the selected test suites (`SelectionMode`). |
