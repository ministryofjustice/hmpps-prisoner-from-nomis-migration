package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.service

import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.data.MigrationContext
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.reflect.full.memberProperties

fun LocalDateTime?.asStringOrBlank(): String = this?.format(DateTimeFormatter.ISO_DATE_TIME) ?: ""

open class LocalMessage<M>(
  val type: M,
)

class MigrationMessage<M, T>(
  type: M,
  val context: MigrationContext<T>,
) : LocalMessage<M>(type)

const val ACTIVITIES_QUEUE_ID = "migrationactivities"
const val ADVANCES_QUEUE_ID = "migrationadvances"
const val AGENCY_REGISTERS_QUEUE_ID = "migrationagencyregisters"
const val ALLOCATIONS_QUEUE_ID = "migrationallocations"
const val APPOINTMENTS_QUEUE_ID = "migrationappointments"
const val BED_ASSIGNMENT_QUEUE_ID = "migrationbedassignment"
const val CORE_PERSON_QUEUE_ID = "migrationcoreperson"
const val CALCULATE_RELEASE_DATES_QUEUE_ID = "migrationcalculatereleasedates"
const val CSRA_QUEUE_ID = "migrationcsra"
const val COURT_SCHEDULER_QUEUE_ID = "migrationcourtmovements"
const val COURT_SENTENCING_QUEUE_ID = "migrationcourtsentencing"
const val EXTERNAL_MOVEMENTS_QUEUE_ID = "migrationexternalmovements"
const val FINANCE_QUEUE_ID = "migrationfinance"
const val LEGAL_STATUS_QUEUE_ID = "migrationlegalstatus"
const val PERSON_LOCATIONS_QUEUE_ID = "migrationpersonlocations"
const val PRISON_BALANCE_QUEUE_ID = "migrationprisonbalance"
const val PRISONER_BALANCE_QUEUE_ID = "migrationprisonerbalance"
const val PROPERTY_QUEUE_ID = "migrationproperty"
const val RELEASE_SCHEDULES_QUEUE_ID = "migrationreleaseschedules"
const val STAFF_QUEUE_ID = "migrationstaff"
const val TRANSFER_MOVEMENTS_QUEUE_ID = "migrationtransfermovements"
const val VISITS_QUEUE_ID = "migrationvisits"

const val AGENCY_REGISTERS_SYNC_QUEUE_ID = "eventagencyregisters"
const val ALERTS_SYNC_QUEUE_ID = "eventalerts"
const val BED_ASSIGNMENT_SYNC_QUEUE_ID = "eventbedassignment"
const val CALCULATE_RELEASE_DATES_SYNC_QUEUE_ID = "eventcalculatereleasedates"
const val CASENOTES_SYNC_QUEUE_ID = "eventcasenotes"
const val CORE_PERSON_SYNC_QUEUE_ID = "eventcoreperson"
const val COURTSCHEDULER_SYNC_QUEUE_ID = "eventcourtmovements"
const val COURT_SENTENCING_SYNC_QUEUE_ID = "eventcourtsentencing"
const val CSRA_SYNC_QUEUE_ID = "eventcsra"
const val EXTERNALMOVEMENTS_SYNC_QUEUE_ID = "eventexternalmovements"
const val FINANCE_SYNC_QUEUE_ID = "eventfinance"
const val LEGAL_STATUS_SYNC_QUEUE_ID = "eventlegalstatus"
const val LOCATIONS_SYNC_QUEUE_ID = "eventlocations"
const val OFFICIAL_VISITS_SYNC_QUEUE_ID = "eventofficialvisits"
const val ORGANISATIONS_SYNC_QUEUE_ID = "eventorganisations"
const val PERSON_LOCATIONS_SYNC_QUEUE_ID = "eventpersonlocations"
const val PERSONALRELATIONSHIPS_SYNC_QUEUE_ID = "eventpersonalrelationships"
const val PERSONALRELATIONSHIPS_DOMAIN_SYNC_QUEUE_ID = "domaineventpersonalrelationships"
const val PERSONCONTACTS_DOMAIN_SYNC_QUEUE_ID = "domaineventpersoncontacts"
const val PRISONERRESTRICTIONS_DOMAIN_SYNC_QUEUE_ID = "domaineventprisonerrestrictions"
const val PROPERTY_SYNC_QUEUE_ID = "eventproperty"
const val RELEASE_SCHEDULES_SYNC_QUEUE_ID = "eventreleaseschedules"
const val SENTENCING_ADJUSTMENTS_SYNC_QUEUE_ID = "eventsentencing"
const val STAFF_SYNC_QUEUE_ID = "eventstaff"
const val TRANSFERCHEDULER_SYNC_QUEUE_ID = "eventtransfermovements"
const val VISITS_SYNC_QUEUE_ID = "eventvisits"
const val VISIT_BALANCE_SYNC_QUEUE_ID = "eventvisitbalance"

enum class MigrationType(val queueId: String, val telemetryName: String) {
  ACTIVITIES(ACTIVITIES_QUEUE_ID, "activity"),
  ADVANCES(ADVANCES_QUEUE_ID, "advances"),
  AGENCY_REGISTERS(AGENCY_REGISTERS_QUEUE_ID, "agencyregisters"),
  ALLOCATIONS(ALLOCATIONS_QUEUE_ID, "activity-allocation"),
  APPOINTMENTS(APPOINTMENTS_QUEUE_ID, "appointments"),
  BED_ASSIGNMENT(BED_ASSIGNMENT_QUEUE_ID, "bedassignment"),
  CALCULATE_RELEASE_DATES(CALCULATE_RELEASE_DATES_QUEUE_ID, "calculatereleasedates"),
  CORE_PERSON_ADDRESS_CONTACT(CORE_PERSON_QUEUE_ID, "coreperson-address-contact"),
  CORE_PERSON_ALIAS_IDENTIFIER(CORE_PERSON_QUEUE_ID, "coreperson-alias-identifier"),
  CSRA(CSRA_QUEUE_ID, "csra"),
  COURT_SCHEDULER(COURT_SCHEDULER_QUEUE_ID, "court-scheduler"),
  COURT_SENTENCING(COURT_SENTENCING_QUEUE_ID, "court-sentencing"),
  EXTERNAL_MOVEMENTS(EXTERNAL_MOVEMENTS_QUEUE_ID, "temporary-absences"),
  FINANCE_SCHEDULED_PAYMENTS(FINANCE_QUEUE_ID, "scheduled-payments"),
  LEGAL_STATUS(LEGAL_STATUS_QUEUE_ID, "legalstatus"),
  PERSON_LOCATIONS(PERSON_LOCATIONS_QUEUE_ID, "person-location"),
  PRISON_BALANCE(PRISON_BALANCE_QUEUE_ID, "prisonbalance"),
  PRISONER_BALANCE(PRISONER_BALANCE_QUEUE_ID, "prisonerbalance"),
  PROPERTY(PROPERTY_QUEUE_ID, "property"),
  RELEASE_SCHEDULES(RELEASE_SCHEDULES_QUEUE_ID, "release-schedule"),
  STAFF(STAFF_QUEUE_ID, "staff"),
  TRANSFER_MOVEMENTS(TRANSFER_MOVEMENTS_QUEUE_ID, "transfer-scheduler"),
  VISITS(VISITS_QUEUE_ID, "visits"),
}

enum class SynchronisationType(val queueId: String) {
  ALERTS(ALERTS_SYNC_QUEUE_ID),
  BED_ASSIGNMENTS(BED_ASSIGNMENT_SYNC_QUEUE_ID),
  CASENOTES(CASENOTES_SYNC_QUEUE_ID),
  CORE_PERSON(CORE_PERSON_SYNC_QUEUE_ID),
  COURT_SCHEDULER(COURTSCHEDULER_SYNC_QUEUE_ID),
  COURT_SENTENCING(COURT_SENTENCING_SYNC_QUEUE_ID),
  CSRAS(CSRA_SYNC_QUEUE_ID),
  EXTERNAL_MOVEMENTS(EXTERNALMOVEMENTS_SYNC_QUEUE_ID),
  FINANCE(FINANCE_SYNC_QUEUE_ID),
  LEGAL_STATUS(LEGAL_STATUS_SYNC_QUEUE_ID),
  OFFICIAL_VISITS(OFFICIAL_VISITS_SYNC_QUEUE_ID),
  ORGANISATIONS(ORGANISATIONS_SYNC_QUEUE_ID),
  LOCATIONS(LOCATIONS_SYNC_QUEUE_ID),
  PERSON_LOCATIONS(PERSON_LOCATIONS_SYNC_QUEUE_ID),
  PERSONALRELATIONSHIPS(PERSONALRELATIONSHIPS_SYNC_QUEUE_ID),
  PROPERTY(PROPERTY_SYNC_QUEUE_ID),
  RELEASE_SCHEDULES(RELEASE_SCHEDULES_SYNC_QUEUE_ID),
  SENTENCING_ADJUSTMENTS(SENTENCING_ADJUSTMENTS_SYNC_QUEUE_ID),
  STAFF(STAFF_SYNC_QUEUE_ID),
  TRANSFER_SCHEDULER(TRANSFERCHEDULER_SYNC_QUEUE_ID),
  VISITS(VISITS_SYNC_QUEUE_ID),
  VISIT_BALANCE(VISIT_BALANCE_SYNC_QUEUE_ID),
}

fun Any.asMap(): Map<String, String> = this::class.memberProperties
  .filter { it.getter.call(this) != null }
  .associate { it.name to it.getter.call(this).toString() }
