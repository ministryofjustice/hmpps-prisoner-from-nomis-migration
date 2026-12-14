package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.staff

import com.microsoft.applicationinsights.TelemetryClient
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Service
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.TelemetryEnabled
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.telemetryOf
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.track
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.trackEvent
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.valuesAsStrings
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.listeners.SynchronisationMessageType
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.AdminCaseload
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.MemberCaseload
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.Role
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.StaffAccount
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.StaffAccountCaseload
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.StaffEmail
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.StaffResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.persistence.repository.StaffIdBufferRepository
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.service.InternalMessage
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.service.SynchronisationQueueService
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.service.SynchronisationType
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.staff.model.NomisUserAccount
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.staff.model.NomisUserCaseload
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.staff.model.NomisUserCaseloadAdministrator
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.staff.model.NomisUserCaseloadMember
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.staff.model.NomisUserEmail
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.staff.model.NomisUserRole
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.staff.model.PrisonUserMigrationRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.staff.model.PrisonUserSyncRequest

@Service
class StaffSynchronisationService(
  private val nomisApiService: StaffNomisApiService,
  private val dpsApiService: StaffDpsApiService,
  private val queueService: SynchronisationQueueService,
  private val staffIdBufferRepository: StaffIdBufferRepository,
  @Value($$"${staff.synchronisation.forwardingDelaySeconds}")
  private val forwardingDelaySeconds: Int,
  override val telemetryClient: TelemetryClient,
) : TelemetryEnabled {
  private companion object {
    val log: Logger = LoggerFactory.getLogger(this::class.java)
  }

  suspend fun resynchroniseStaff(staffId: Long) {
    val nomisStaff = nomisApiService.getStaffDetailsById(staffId)
    dpsApiService.syncUpdateStaff(staffId, nomisStaff.toUpdateStaffRequest())
  }

  suspend fun resynchroniseStaff(username: String) {
    val nomisStaff = nomisApiService.getStaffDetailsByUsername(username)
    dpsApiService.syncUpdateStaff(nomisStaff.id, nomisStaff.toUpdateStaffRequest())
  }
  suspend fun staffInserted(event: StaffEvent) {
    val telemetry = telemetryOf("nomisStaffId" to event.staffId)
    synchroniseStaffCreated(event, "staff-synchronisation-created", telemetry)
  }

  suspend fun staffUpdated(eventType: String, event: StaffEvent) {
    val telemetry = telemetryOf("nomisStaffId" to event.staffId)
    synchroniseStaffUpdated(event, "staff-synchronisation-$eventType", telemetry)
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
    synchroniseStaffUpdated(event, "staffuseraccount-synchronisation-$eventType", telemetry)
  }

  suspend fun staffInternetAddressUpserted(eventType: String, event: StaffInternetAddressEvent) {
    val telemetry = telemetryOf("nomisStaffId" to event.staffId, "internetAddressId" to event.internetAddressId)
    synchroniseStaffUpdated(event, "staffinternetaddress-synchronisation-$eventType", telemetry)
  }

  suspend fun userAccessibleCaseloadUpserted(eventType: String, event: UserAccessibleCaseloadEvent) {
    val telemetry = telemetryOf("nomisStaffId" to event.staffId, "username" to event.username, "caseloadId" to event.caseloadId)
    synchroniseStaffUpdated(event, "useraccessiblecaseload-synchronisation-$eventType", telemetry)
  }

  suspend fun userCaseloadRoleUpserted(eventType: String, event: UserCaseloadRoleEvent) {
    val telemetry = telemetryOf("nomisStaffId" to event.staffId, "username" to event.username, "caseloadId" to event.caseloadId, "roleId" to event.roleId)
    synchroniseStaffUpdated(event, "usercaseloadrole-synchronisation-$eventType", telemetry)
  }

  suspend fun laaAdministratorUpserted(eventType: String, event: LaaAdministratorEvent) {
    val telemetry = telemetryOf("nomisStaffId" to event.staffId, "username" to event.username, "caseloadId" to event.caseloadId)
    synchroniseStaffUpdated(event, "laaadministrator-synchronisation-$eventType", telemetry)
  }

  suspend fun laaGeneralUserUpserted(eventType: String, event: LaaGeneralUserEvent) {
    val telemetry = telemetryOf("nomisStaffId" to event.staffId, "username" to event.username, "caseloadId" to event.caseloadId)
    synchroniseStaffUpdated(event, "laageneraluser-synchronisation-$eventType", telemetry)
  }

  private suspend fun synchroniseStaffCreated(
    event: StaffAuditedEvent,
    telemetryName: String,
    telemetry: MutableMap<String, Any>,
  ) {
    if (event.originatesInDpsOrHasMissingAudit) {
      telemetryClient.trackEvent("$telemetryName-skipped", telemetry)
    } else {
      nomisApiService.getStaffDetailsById(event.staffId).also {
        track(telemetryName, telemetry) {
          dpsApiService.syncCreateStaff(it.toCreateStaffRequest())
        }
      }
    }
  }

  private suspend fun synchroniseStaffUpdated(
    event: StaffAuditedEvent,
    telemetryName: String,
    telemetry: MutableMap<String, Any>,
  ) {
    if (event.originatesInDpsOrHasMissingAudit) {
      telemetryClient.trackEvent("$telemetryName-skipped", telemetry)
    } else {
      staffIdCheck(event.staffId, telemetryName, telemetry)
    }
  }

  private suspend fun staffIdCheck(
    staffId: Long,
    telemetryName: String,
    telemetry: MutableMap<String, Any>,
  ) {
    if (staffIdBufferRepository.existsById(staffId)) {
      log.debug("Skipping synchronisation of staff $staffId as id already recorded")
      telemetryClient.trackEvent("$telemetryName-ignored", telemetry)
      return
    }

    if (staffIdBufferRepository.addId(staffId) == 0) {
      log.debug("Skipping synchronisation of staff $staffId as failed to record id")
      telemetryClient.trackEvent("$telemetryName-ignored", telemetry)
      return
    }

    try {
      queueService.sendMessage(
        messageType = SynchronisationMessageType.PERFORM_STAFF_SYNC.name,
        synchronisationType = SynchronisationType.STAFF,
        message = StaffSyncRequest(staffId, telemetryName),
        telemetryAttributes = telemetry.valuesAsStrings(),
        delaySeconds = forwardingDelaySeconds,
      )
    } catch (e: Exception) {
      log.error("Unexpected error from queuing staff sync for $staffId", e)
      staffIdBufferRepository.deleteById(staffId)
      throw e
    }
  }

  suspend fun staffSyncRequested(message: InternalMessage<StaffSyncRequest>) {
    val (staffId, telemetryName) = message.body
    val telemetry: MutableMap<String, Any> = message.telemetryAttributes.toMutableMap()
    // Remove first so any events arriving during this sync queue a fresh sync
    staffIdBufferRepository.deleteById(staffId)
    track(telemetryName, telemetry) {
      val nomisStaff = nomisApiService.getStaffDetailsById(staffId)
      dpsApiService.syncUpdateStaff(staffId, nomisStaff.toUpdateStaffRequest())
    }
  }
}

data class StaffSyncRequest(val staffId: Long, val telemetryName: String)

fun StaffResponse.toCreateStaffRequest() = PrisonUserMigrationRequest(
  legacyStaffId = id,
  firstName = firstName,
  lastName = lastName,
  status = PrisonUserMigrationRequest.Status.valueOf(status),
  emails = emailAddresses.map { it.toSyncUserEmail() },
  accounts = accounts.map { it.toSyncUserAccount() },
  createdTimestamp = audit.createDatetime,
  createdBy = audit.createUsername,
  modifiedTimestamp = audit.modifyDatetime,
  modifiedBy = audit.modifyUserId,
)

fun StaffResponse.toUpdateStaffRequest() = PrisonUserSyncRequest(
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
