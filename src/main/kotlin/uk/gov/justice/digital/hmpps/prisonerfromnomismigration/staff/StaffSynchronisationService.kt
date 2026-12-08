package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.staff

import com.microsoft.applicationinsights.TelemetryClient
import org.springframework.stereotype.Service
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.TelemetryEnabled
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.telemetryOf
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.track
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.trackEvent
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.AdminCaseload
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.MemberCaseload
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.Role
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.StaffAccount
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.StaffAccountCaseload
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.StaffEmail
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.StaffResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.staff.model.NomisUserAccount
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.staff.model.NomisUserCaseload
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.staff.model.NomisUserCaseloadAdministrator
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.staff.model.NomisUserCaseloadMember
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.staff.model.NomisUserEmail
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.staff.model.NomisUserRole
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.staff.model.PrisonUserSyncRequest

@Service
class StaffSynchronisationService(
  private val nomisApiService: StaffNomisApiService,
  private val dpsApiService: StaffDpsApiService,
  override val telemetryClient: TelemetryClient,
) : TelemetryEnabled {

  suspend fun resynchroniseStaff(staffId: Long) {
    val nomisStaff = nomisApiService.getStaffDetailsById(staffId)
    dpsApiService.syncStaff(staffId, nomisStaff.toSyncStaffRequest())
  }

  suspend fun resynchroniseStaff(username: String) {
    val nomisStaff = nomisApiService.getStaffDetailsByUsername(username)
    dpsApiService.syncStaff(nomisStaff.id, nomisStaff.toSyncStaffRequest())
  }

  suspend fun staffUpserted(eventType: String, event: StaffEvent) {
    val telemetry = telemetryOf("nomisStaffId" to event.staffId)
    synchroniseStaff(event, "staff-synchronisation-$eventType", telemetry)
  }
  suspend fun staffDeleted(event: StaffEvent) {
    val nomisStaffId = event.staffId
    val telemetry = telemetryOf("nomisStaffId" to nomisStaffId)
    if (event.originatesInDpsOrHasMissingAudit) {
      telemetryClient.trackEvent(
        "staff-synchronisation-deleted-skipped",
        telemetry,
      )
    } else {
      dpsApiService.deleteStaff(nomisStaffId)
      telemetryClient.trackEvent("staff-synchronisation-deleted-success", telemetry)
    }
  }

  suspend fun staffAccountUpserted(eventType: String, event: StaffUserAccountEvent) {
    val telemetry = telemetryOf("nomisStaffId" to event.staffId, "username" to event.username)
    synchroniseStaff(event, "staffuseraccount-synchronisation-$eventType", telemetry)
  }

  suspend fun staffInternetAddressUpserted(eventType: String, event: StaffInternetAddressEvent) {
    val telemetry = telemetryOf("nomisStaffId" to event.staffId, "internetAddressId" to event.internetAddressId)
    synchroniseStaff(event, "staffinternetaddress-synchronisation-$eventType", telemetry)
  }

  suspend fun userAccessibleCaseloadUpserted(eventType: String, event: UserAccessibleCaseloadEvent) {
    val telemetry = telemetryOf("nomisStaffId" to event.staffId, "username" to event.username, "caseloadId" to event.caseloadId)
    synchroniseStaff(event, "useraccessiblecaseload-synchronisation-$eventType", telemetry)
  }

  suspend fun userCaseloadRoleUpserted(eventType: String, event: UserCaseloadRoleEvent) {
    val telemetry = telemetryOf("nomisStaffId" to event.staffId, "username" to event.username, "caseloadId" to event.caseloadId, "roleId" to event.roleId)
    synchroniseStaff(event, "usercaseloadrole-synchronisation-$eventType", telemetry)
  }

  suspend fun laaAdministratorUpserted(eventType: String, event: LaaAdministratorEvent) {
    val telemetry = telemetryOf("nomisStaffId" to event.staffId, "username" to event.username, "caseloadId" to event.caseloadId)
    synchroniseStaff(event, "laaadministrator-synchronisation-$eventType", telemetry)
  }

  suspend fun laaGeneralUserUpserted(eventType: String, event: LaaGeneralUserEvent) {
    val telemetry = telemetryOf("nomisStaffId" to event.staffId, "username" to event.username, "caseloadId" to event.caseloadId)
    synchroniseStaff(event, "laageneraluser-synchronisation-$eventType", telemetry)
  }

  private suspend fun synchroniseStaff(
    event: StaffAuditedEvent,
    telemetryName: String,
    telemetry: MutableMap<String, Any>,
  ) {
    if (event.originatesInDpsOrHasMissingAudit) {
      telemetryClient.trackEvent("$telemetryName-skipped", telemetry)
    } else {
      nomisApiService.getStaffDetailsById(event.staffId).also {
        track(telemetryName, telemetry) {
          dpsApiService.syncStaff(event.staffId, it.toSyncStaffRequest())
        }
      }
    }
  }
}

fun StaffResponse.toSyncStaffRequest() = PrisonUserSyncRequest(
  firstName = firstName,
  lastName = lastName,
  status = PrisonUserSyncRequest.Status.valueOf(status),
  emails = emailAddresses.map { it.toSyncUserEmail() },
  accounts = accounts.map { it.toSyncUserAccount() },
  createdTimestamp = audit.createDatetime,
  createdBy = audit.createUsername,
  modifiedTimestamp = audit.modifyDatetime,
  modifiedBy = audit.modifyUserId,
)

private fun StaffEmail.toSyncUserEmail() = NomisUserEmail(
  email = email,
  createdTimestamp = audit.createDatetime,
  createdBy = audit.createUsername,
  modifiedTimestamp = audit.modifyDatetime,
  modifiedBy = audit.modifyUserId,
)

private fun StaffAccount.toSyncUserAccount() = NomisUserAccount(
  username = username,
  accountType = NomisUserAccount.AccountType.valueOf(typeCode),
  accountStatus = status.toDpsAccountStatus(),
  activeCaseloadId = activeCaseloadId,
  lastLoggedIn = lastLoggedIn,
  roles = caseloads.flatMap { caseload -> caseload.roles.map { it.toSyncPrisonUserRole() } },
  caseloads = caseloads.map { it.toSyncPrisonUserAccessibleCaseload() },
  administrationCaseloads = adminCaseloads.map { it.toSyncUserCaseloadAdministrator() },
  memberCaseloads = memberCaseloads.map { it.toSyncUserCaseloadMember() },
  createdTimestamp = audit.createDatetime,
  createdBy = audit.createUsername,
  modifiedTimestamp = audit.modifyDatetime,
  modifiedBy = audit.modifyUserId,
)

private fun String.toDpsAccountStatus() = when (this) {
  "OPEN" -> NomisUserAccount.AccountStatus.OPEN
  "EXPIRED" -> NomisUserAccount.AccountStatus.EXPIRED
  "EXPIRED & LOCKED" -> NomisUserAccount.AccountStatus.EXPIRED_LOCKED
  "EXPIRED & LOCKED(TIMED)" -> NomisUserAccount.AccountStatus.EXPIRED_LOCKED_TIMED
  "EXPIRED(GRACE)" -> NomisUserAccount.AccountStatus.EXPIRED_GRACE
  "EXPIRED(GRACE) & LOCKED" -> NomisUserAccount.AccountStatus.EXPIRED_GRACE_LOCKED
  "EXPIRED(GRACE) & LOCKED(TIMED)" -> NomisUserAccount.AccountStatus.EXPIRED_GRACE_LOCKED_TIMED
  "LOCKED" -> NomisUserAccount.AccountStatus.LOCKED
  "LOCKED(TIMED)" -> NomisUserAccount.AccountStatus.LOCKED_TIMED
  else -> throw IllegalArgumentException("Unknown Staff user account status  code: $this")
}

private fun Role.toSyncPrisonUserRole() = NomisUserRole(
  roleCode = code,
  createdTimestamp = audit.createDatetime,
  createdBy = audit.createUsername,
)

private fun StaffAccountCaseload.toSyncPrisonUserAccessibleCaseload() = NomisUserCaseload(
  caseloadId = caseloadId,
  createdTimestamp = audit.createDatetime,
  createdBy = audit.createUsername,
)

private fun AdminCaseload.toSyncUserCaseloadAdministrator() = NomisUserCaseloadAdministrator(
  caseloadId = caseloadId,
  active = active,
  expiryDate = expiryDate,
  createdTimestamp = audit.createDatetime,
  createdBy = audit.createUsername,
)
private fun MemberCaseload.toSyncUserCaseloadMember() = NomisUserCaseloadMember(
  caseloadId = caseloadId,
  active = active,
  startDate = startDate,
  expiryDate = expiryDate,
  createdTimestamp = audit.createDatetime,
  createdBy = audit.createUsername,
)
