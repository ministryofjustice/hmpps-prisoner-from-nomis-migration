# hmpps-prisoner-from-nomis-migration

[![Runbook](https://img.shields.io/badge/runbook-view-172B4D.svg?logo=confluence)](https://dsdmoj.atlassian.net/wiki/spaces/NOM/pages/1739325587/DPS+Runbook)
[![Ministry of Justice Repository Compliance Badge](https://github-community.service.justice.gov.uk/repository-standards/api/hmpps-prisoner-from-nomis-migration/badge?style=flat)](https://github-community.service.justice.gov.uk/repository-standards/hmpps-prisoner-from-nomis-migration)
[![Docker Repository on ghcr](https://img.shields.io/badge/ghcr.io-repository-2496ED.svg?logo=docker)](https://ghcr.io/ministryofjustice/hmpps-prisoner-from-nomis-migration)
[![API docs](https://img.shields.io/badge/API_docs_-view-85EA2D.svg?logo=swagger)](https://prisoner-nomis-migration-dev.hmpps.service.justice.gov.uk/swagger-ui/index.html)

**Handles the migration of data related to prisoners in NOMIS to the new services**

**Currently one service is supported: Visit a Prisoner Service**

The purpose of this service is to bulk update a new service with data from NOMIS. This will handle the reading of data, possibly transformation of that data and pushing data 
to the new service.
Since migration is typically a process that takes many hours, this service relies heavily on SQS messaging to guarantee that the migration is completed, where any transient errors are
automatically retried. Any persistent errors can be inspected and are retained in a SQS dead letter queue.

# Running the service
## Running locally

For running locally against docker instances of the following services:
- hmpps-auth
- hmpps-nomis-prisoner-api
- visit-scheduler
- hmpps-nomis-mapping-service
- localstack
- run this application independently e.g. in IntelliJ

`docker compose up --scale hmpps-prisoner-from-nomis-migration=0`

or

`docker compose up  --scale hmpps-prisoner-from-nomis-migration=0`

Running all services including this service

`docker compose up`

or

`docker compose up`

## Running locally against T3 test services

Though it is possible to run this service against both the test services deployed in the cloud **and** the SQS queue in AWS this is not recommended while the deployed version of this service is running in the Cloud Platform since there is no guarantee this local instance will read an incoming HMPPS domain event since other pods are also reading from the same queue.

However, if you do wish to do that the steps would be:
- Set all environment variables to match those in [values-dev.yaml](/helm_deploy/values-dev.yaml) e.g. `API_BASE_URL_HMPPS_AUTH=https://sign-in-dev.hmpps.service.justice.gov.uk/auth`
- Set additional environment variables for personal **client credentials** you have that have the correct roles required to access the remotes services, the env names can be found in [values.yaml](helm_deploy/hmpps-prisoner-from-nomis-migration/values.yaml)
- Set additional environment variables for the SQS Queue secrets that can be found in the `hmpps-prisoner-from-nomis-migration-dev` namespace, again the env names can be found in [values.yaml](helm_deploy/hmpps-prisoner-from-nomis-migration/values.yaml)

A better hybrid solution which gives better control messaging would be similar to above but using the `dev` profile and therefore localstack.

The first 2 of the 3 steps is required but instead of step 3

- `docker compose up localstack migration-db` or `docker compose up localstack migration-db` (there is also docker-compose-local.yaml with just localstack and postgres defined )

Then run any of the `bash` scripts at the root of this project to send events to the local topic

# Generating API client models

For some of our external API calls we use `openapi-generator` to generate the models used in the API clients. The Open API specifications used can be found in directory `openapi-specs`.

Each model is declared with `domain(...)` in `build.gradle.kts`. The `ModelConfiguration` class is in
`build-logic/src/main/kotlin/uk/gov/justice/digital/hmpps/domainbuild/apimodel/ModelConfiguration.kt`. It contains the URL to be used to
obtain the JSON Open API specification and also the package name to be used for the generated models.  The
`uk.gov.justice.digital.hmpps.domain-build` plugin in `build-logic` (see `apimodel/ModelTasks.kt`) then creates the tasks for each
model, including:
1. `write<ModelName>Json` - this task will download the Open API specification and save it to `openapi-specs`.
2. `build<ModelName>ApiModel` - this task will generate the models from the specification

Domains with a `testPackageName` also get their own `test<DomainName>` task. `./gradlew -q selectTests` prints all test tasks to run
(`test` plus each of these) as a GitHub matrix, which CI uses to run the test suites in parallel.

`selectTests` can also work out which test suites a change needs, from the paths of the changed files and from which
test suites import the changed code:

| Option | Meaning |
| --- | --- |
| `--changed-files=<file>` | file of newline-separated changed paths (missing or empty means run everything) |
| `--run-all` | run every test suite whatever the changed files |
| `--mode=off\|shadow\|on` | `off` (default locally) prints every test suite; `shadow` also writes what it *would* run; `on` prints only the selected test suites and writes what it runs |
| `--summary-file=<file>` | where `shadow` and `on` write the markdown summary |
| `--base=<branch>` | where the branch left (default `origin/main`): the old version of a changed shared spec comes from here |

To see what your current branch would need, run `./gradlew -q explainSelectTests` (optionally `--base=<branch>`, default
`origin/main`, or `--changed-files=<file>` to give the paths instead of asking git). It prints the same information as the CI summary as an aligned text table, from the committed, uncommitted and untracked changes since the
branch left the base.

A change to a domain's file also selects the other test suites whose sources import it (read from `src/main/kotlin` and
`src/test/kotlin` when the task runs), and a change to an API spec selects the test suites that import its generated models; the
table shows these with the reason. Imports of a whole package (`pkg.*`), and imports of names that no declaration found in
the sources matches (such as one in a deleted file, or one the parsing missed), are matched by package: a change to any file
in that package selects the importer. Code in shared packages is not followed. If the sources can't be read, everything runs.

A change to a shared spec (`nomis-prisoner`, `nomis-mapping-service`) is compared with its version at the merge base. Only
changed or removed schemas (including those that refer to one) and operations count, ignoring descriptions and examples. An
operation also changes when what it inherits does: the spec's `security` or security schemes, or its path's parameters.
The test suites that import a changed schema's generated model, or the generated api of a changed operation's tag, are
selected. If a shared package imports one, or nothing does, `test` is selected. Calls written as `.uri(...)` paths aren't
mapped to operations. If the old version can't be read or either spec can't be parsed, everything runs, and so it does for
a change to a shared spec's `openapi-ignores/` file.

Anything the rules in `build-logic` don't recognise, or that is shared by all domains, selects every test suite.

A change to a test must select the test suite that runs it, so a package with test suites below it (such as `movements`)
must have no tests directly in it, and every sub-package of it with tests needs its own test suite. Support code without
tests, such as `movements/MovementsIntegrationTestBase.kt`, is fine. `./gradlew checkTestSuites` (which `check`
and every test task, such as `testFinance`, depend on)
fails on a test that breaks this, and so does `selectTests` in `shadow` and `on` mode on a branch, after writing the
summary that lists it. Move such a test into a package with its own test suite.

In CI the mode comes from the `TEST_SELECTION` repository variable (`off`, `shadow` or `on`, default `shadow`), and the
selection summary (written in `shadow` and `on` mode) is added to the workflow run summary. In `shadow` mode the matrix still runs every test suite.
Every test suite always runs on `main`, in the nightly run, when the pipeline is run manually, and when the head commit message
contains `[run-all]`. If working out the selection fails, or `TEST_SELECTION` is not recognised, every test suite runs and
the workflow run summary says why. Setting `TEST_SELECTION` to `off` will force every test suite to run and no selection takes place.

How the selection works in code, and a glossary of its terms, are in [build-logic/README.md](build-logic/README.md).

So, for example, running
```shell
./gradlew writeNonAssociationsJson compileKotlin compileTestKotlin
```

Will download the non associations Open API specification from dev, generate the model and then compile the code.
The json specification can then be committed to the repository.

### Generating the infrastructure client

The generated APIs rely on a generated org.openapitools.client.infrastructure.ApiClient. Since we have lots of generated
APIs we only want one version of the client, so we have copied the client to `src/main/kotlin`. Also, by default, the
client is generated with `protected` functions, but we need these to be public in order to call the methods.  Running:
```shell
generate-infrastructure-client.bash
```
will generate the client and copy it into `src/main/kotlin`, removing `protected` from the functions.

This will be necessary if the openapi generator is updated and the API clients that are generated no longer compile.

# Mock services

There are circumstances where you want to run this service end to end but without the consuming service being available, for example the consuming service
has not been written yet. To emulate the publishing service we may provide a mock, for instance MockVisitsResource which consumes migrated data.
Details of the configuration follows:

`API_BASE_URL_VISITS=https://prisoner-to-nomis-update-dev.hmpps.service.justice.gov.uk`


# Runbook

## Queue Dead letter queue maintenance

Since this services uses the HMPPS SQS library with defaults this has all the default endpoints for queue maintenance as documented in the [SQS library](https://github.com/ministryofjustice/hmpps-spring-boot-sqs/blob/main/README.md).

For purging queues the queue name can be found in the [health check](https://prisoner-nomis-migration.hmpps.service.justice.gov.uk/health) and the required role is the default `ROLE_QUEUE_ADMIN`.

## Visit Someone in Prison (VSIP)

With the kubernetes pods scaled to around 12, around `200,000` visits can be migrated per hour.

A migration can be started by calling the migration end point using a HMPPS Auth token with the role `MIGRATE_VISITS`

`POST /migrate/visits`

```bash

curl --location --request POST 'https://prisoner-nomis-migration.hmpps.service.justice.gov.uk/migrate/visits' \
--header 'Content-Type: application/json' \
--header 'Authorization: Bearer <token with MIGRATE_VISITS>' \
--data-raw '{
"prisonIds": ["HEI"],
"visitTypes": ["SCON"]
}'
```

POST body to optionally contain:

- `prisonIds` - a list of prison ids to migrate
- `visitTypes` - a list of visit types to migrate. It will default to `SCON` if not provided.
- `fromDateTime` - only include visits created after this date. NB this is creation date not the actual visit date.
- `endDateTime` - only include visits created before this date. NB this is creation date not the actual visit date.
- `ignoreMissingRoom` - When true exclude visits without an associated room (visits created during the VSIP synchronisation process), defaults to false. Only required during testing when mapping records are manually deleted.


The `from` and `end` times are primarily used to ensure that only visits created after the last migration are migrated. This is a performance optimisation 
since visits will never be migrated twice. Once it is marked as migrated it can only be migrated again by resetting the visit mapping table.

The response from this call will be an information JSON structure which echos the filter used but also includes:
- `migrationId` - the id of the migration that groups Application Insights events and is also written to the visit mapping table
- `estimatedCount` - the estimated number of visits that will be migrated. Since the last page of visits may include new visits created in NOMIS while the migration is running this number might change.

Given the health check page reports the number of messages in the main queue and DLQ, it is possible to see at a glance how far the migration has progressed from the `/health` endpoint.

### Application Insights Events

```azure
AppEvents 
| where AppRoleName == 'hmpps-prisoner-from-nomis-migration' 
| where Name contains "visit" 
| summarize count() by Name
```

will show all significant visit migration events

- `visits-migration-started` - the single event for a migration which will contain the estimate count and the migration id
- `visits-migration-completed` - the status of the migration id event. It will contain the migration id, estimate count and how long it took to complete the migration
- `visits-migration-entity-migrated` - the status of a single migrated visit. It will contain information on the prison, prisoner, visit, refernce and room.
- `nomis-migration-visit-mapping-failed`- indicates the visit was migrated but the mapping record could not be created. These events require manual intervention; see below.
- `nomis-migration-visit-no-room-mapping` - indicates a visit was not migrated because the room it was in could not be mapped. These events require room mapping change and a rerun of the migration.

`nomis-migration-visit-mapping-failed` requires the 2 IDs are extracted from App Insights and manually added to the mapping table via the API

```azure
AppEvents 
| where AppRoleName == 'hmpps-prisoner-from-nomis-migration' 
| where Name == 'nomis-migration-visit-mapping-failed'
| extend migrationId_ = tostring(Properties.migrationId)
| extend nomisVisitId_ = tostring(Properties.nomisVisitId)
| extend vsipVisitId_ = tostring(Properties.vsipVisitId)

```
For each failure the mapping endpoint should be called to create the mapping record.
e.g.

```bash
curl --location --request POST 'https://nomis-sync-prisoner-mapping.hmpps.service.justice.gov.uk/mapping' \
--header 'Content-Type: application/json' \
--header 'Authorization: Bearer <token with ADMIN_NOMIS >' \
--data-raw '{
    "mappingType": "MIGRATED",
    "nomisId": 624145,
    "vsipId": "6b111f4c-6593-412e-8ec1-685486962e09",
    "label": "2022-02-14T09:58:45"
}'
```
## Sentencing Adjustments

### Synchronisation Duplicate handling

When a `From NOMIS synchronisation duplicate adjustment detected` alert is fired in the Alerts Slack channel manual steps are required to correct the data.

The alert happens when the check to see if an Adjustment already exists in DPS happens in two threads before either one has created an Adjustment in DPS yet. This can happen either multiple NOMIS events arrive at the same time or the creation of the DPS adjustment or mapping record hangs and succeeds at the same time.

Find the duplicate DPS adjustment ID from the AppInights query related to the Slack alert. This will be the `duplicateAdjustmentId` Property from the  `from-nomis-synch-adjustment-duplicate` AppEvent.

With this ID (which is a UUID string) call the DPS DELETE endpoint, e.g.

```bash
curl --location --request DELETE https://adjustments-api.hmpps.service.justice.gov.uk/legacy/adjustments/{dpsDuplicateAdjustmentId} \
--header 'Content-Type: application/vnd.nomis-offence+json' \
--header 'Authorization: Bearer <token with role SENTENCE_ADJUSTMENTS_SYNCHRONISATION >' 
```
## Contacts a.k.a Personal Relationships

DPS has different terminology for the 2 key entities to NOMIS:
---
* NOMIS: Person
* DPS: Contact

---
* NOMIS: Contact
* DPS: Prisoner Contact
---
#### Duplicate handling

Both DPS and NOMIS share teh same primary key for NOMIS person/DPS - so duplicates for this entity is impossible.  

Since a prisoner contact can not exist twice in either NOMIS or DPS; i.e. a prisoner and a civilian can not be related twice with the same type a network failure can result in an attempted duplicate.

These would result in a `from-nomis-sync-contactperson-duplicate` custom event
```ksql
AppEvents
| where Name == "from-nomis-sync-contactperson-duplicate"
| where AppRoleName == "hmpps-prisoner-from-nomis-migration"
```

The `type` indicates which of person contact entities has created the duplicate. 
 
For the scenario above the value would be `DPS_CONTACT`. Typically, we will still raise the alert in `#syscon-alerts` but the alert can be ignored if it only happens one since these duplicates are retried and eventually pushed to the DLQ.

To be confident, the single alert can be ignored run 
```ksql
let ops = AppEvents
| where AppRoleName == 'hmpps-prisoner-from-nomis-migration'
| where Name == "from-nomis-sync-contactperson-duplicate"
| project OperationId;
AppEvents
| where OperationId in (ops)
| where AppRoleName == 'hmpps-prisoner-from-nomis-migration'
```

You would then expect the following events:
 * `contactperson-contact-synchronisation-created-error`
 * `from-nomis-sync-contactperson-duplicate`
 * `contactperson-contact-synchronisation-created-success`

With the last event confirming that the duplicate was transient and has been resolved.

The other values are for mapping failures due to duplicate with values of:
* PERSON
* CONTACT
* ADDRESS
* PHONE
* EMAIL
* IDENTIFIER
* EMPLOYMENT
* CONTACT_RESTRICTION
* PERSON_RESTRICTION

In theory these should never happen anymore since they can only happen if a DPS POST succeeds and the mapping succeeds but the process takes longer then the SQS visibility timeout. Configuration should prevent this.
If it does happen the duplicate record in DPS would need to be deleted and the DLQ cleared. `#move_and_improve-syscon-collaboration` channel should be used to discuss this.

#### Repair

If for any reason the DPS data is out of sync with NOMIS but the NOMIS data is in the correct state you can manually repair the DPS data by essentially re-migrating the NOMIS data back over to DPS.

The scenario this might be necessary is of the mappings between DPS and NOMIS are themseleves incorrect due to a bug from when the mappings where first created.

To run the repair for just contacts related to a prisoner the run  
```
POST https://prisoner-nomis-migration.hmpps.service.justice.gov.uk/prisoners/{{repairOffenderNo}}/contacts/resynchronise
Authorization: Bearer {{$auth.token("hmpps-auth")}}
```

To run the repair for just teh entire person and all child entities the run 
```
POST https://prisoner-nomis-migration.hmpps.service.justice.gov.uk/persons/{{personId}}/resynchronise
Authorization: Bearer {{$auth.token("hmpps-auth")}}
```

The is currently not a repair that pushes data from DPS to NOMIS. There maybe a requirement for this in the future.

## Bed-assignments

`POST /migrate/bed-assignments` starts an asynchronous, prisoner-by-prisoner migration
and requires `PRISONER_FROM_NOMIS__MIGRATION__RW`. Send `{}` for all prisoners, or
`{"offenderNos":["A1234AA","B1234BB"]}` for an explicit selection. A supplied list
must be nonempty and every number must match `[A-Z][0-9]{4}[A-Z]{2}`.
Duplicate prisoner numbers are deduplicated before counting and pagination.
`bedassignment.page.size` controls pagination (default 1000).

Migration sends each prisoner's complete current NOMIS bed-assignment history,
across all bookings, to Change Someone's Cell. Location mappings are resolved once
per distinct living-unit ID; missing mappings become null, while lookup failures
and invalid UUIDs fail the operation. Historical negative IDs, nullable fields,
raw reason codes and the NOMIS creation username are preserved.

`BED_ASSIGNMENT_HISTORY-INSERTED` first checks for an existing mapping and skips
already-mapped assignments as an idempotent success, without re-reading NOMIS or
changing DPS. Otherwise it re-reads the individual NOMIS assignment and creates the
DPS assignment and mapping; it fails if the NOMIS row is missing.

`BED_ASSIGNMENT_HISTORY-UPDATED` re-reads the NOMIS assignment and requires an
existing mapping.

Events originating in DPS or without audit information are skipped.

Configure `API_BASE_URL_BEDASSIGNMENT`, `BEDASSIGNMENT_CLIENT_ID` and
`BEDASSIGNMENT_CLIENT_SECRET`; the client needs `CELL_MOVEMENTS__SYNC__RW`.
Local/test DPS uses port 8112. Queues are `migrationbedassignment` and
`eventbedassignment`, each with a DLQ. Before deployment, provision the referenced
credential keys, queue secrets and all three SNS event subscriptions, and verify
actual queue names against the Helm monitoring lists. Verify update/delete producer
payloads include prisoner identity, booking ID and `bedAssignmentSeq`: published
legacy insert examples are verified, but update/delete producer contracts are not.
The three `feature.event.bedassignment.BED_ASSIGNMENT_HISTORY-*` switches remain
disabled in deployed environments and are enabled in tests; only enable insert and
update once these prerequisites are satisfied. Leave delete disabled until it is
implemented.

Migration status counts local `BED_ASSIGNMENT_MIGRATION_COMPLETION` markers,
scoped to the migration ID. Each prisoner counts once, including successful empty
histories, only after mapping persistence succeeds. Mapping-only retries also
persist the marker; its composite primary key prevents repeated entities or retries
from double counting. Marker-write failures retry mapping persistence, not DPS.
After a bulk mapping conflict, every requested key is checked and missing mappings
are created individually. Only identical NOMIS-key/DPS-ID mappings are accepted;
genuine conflicts remain failures and cannot mark the prisoner complete.

The upstream mapping service's `BedAssignmentMappingService.getCountByMigrationIdGroupedByPrisoner`
currently returns `repository.count() / averageBedAssignmentsPerPrisoner`, ignoring
the migration ID. Its count endpoint is deliberately not used for status or refresh.

Generate the committed contract/client with
`./gradlew writeBedassignmentJson buildBedassignmentApiModel`; focused tests use
`./gradlew testBedassignment`.

## Finance
### Transactions - Prison (GL_TRANSACTIONS) and Prisoner (OFFENDER_TRANSACTIONS)

The transactions sync has a feature that differs from other syncs: a grace period. This is because the DPS api requires that as much
data for a transaction as possible is sent in one go. Some transactions contain 1000s of DB rows.

The algorithm is:
- when event arrives, check DB table of txn_ids:
- if this transaction is not there, add and requeue message for 5s time (or other configured period);
- if it is there then ignore event;
- when requeued message arrives: remove from cache if necessary, then get data from Nomis and call DPS sync api.

# Architecture

Architecture decision records start [here](doc/architecture/decisions/0001-use-adr.md)
