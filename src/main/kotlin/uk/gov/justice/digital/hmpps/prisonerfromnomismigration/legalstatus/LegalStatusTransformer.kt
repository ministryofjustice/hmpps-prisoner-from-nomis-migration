package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus

import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus.model.SyncCreateImprisonmentStatusRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus.model.SyncMigrationCreateImprisonmentStatusRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus.model.SyncMigrationCreateImprisonmentStatusesRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus.model.SyncUpdateImprisonmentStatusRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.ImprisonmentStatusResponse

fun List<ImprisonmentStatusResponse>.toMigrationRequest() = SyncMigrationCreateImprisonmentStatusesRequest(
  imprisonmentStatuses = map { it.toMigrationRequest() },
)

// The active flag is not migrated
fun ImprisonmentStatusResponse.toMigrationRequest() = SyncMigrationCreateImprisonmentStatusRequest(
  nomisBookingId = bookingId,
  nomisSequenceNumber = sequence,
  prisonNumber = offenderNo,
  prisonId = prisonId,
  status = status.code,
  createdBy = createdBy,
  createdAt = createdAt,
  updatedBy = updatedBy ?: createdBy,
  updatedAt = updatedAt ?: createdAt,
  comment = comment,
)

fun List<ImprisonmentStatusResponse>.toCreateImprisonmentStatusesRequest() = SyncMigrationCreateImprisonmentStatusesRequest(
  imprisonmentStatuses = map { it.toCreateImprisonmentStatusesRequest() },
)

fun ImprisonmentStatusResponse.toCreateImprisonmentStatusesRequest() = SyncMigrationCreateImprisonmentStatusRequest(
  nomisBookingId = bookingId,
  nomisSequenceNumber = sequence,
  prisonNumber = offenderNo,
  prisonId = prisonId,
  status = status.code,
  createdBy = createdBy,
  createdAt = createdAt,
  updatedBy = updatedBy ?: createdBy,
  updatedAt = updatedAt ?: createdAt,
  comment = comment,
)

fun ImprisonmentStatusResponse.toSyncCreateRequest() = SyncCreateImprisonmentStatusRequest(
  prisonNumber = offenderNo,
  prisonId = prisonId,
  status = status.code,
  createdBy = createdBy,
  createdAt = createdAt,
  updatedBy = updatedBy ?: createdBy,
  updatedAt = updatedAt ?: createdAt,
  comment = comment,
)

fun ImprisonmentStatusResponse.toSyncUpdateRequest() = SyncUpdateImprisonmentStatusRequest(
  prisonNumber = offenderNo,
  prisonId = prisonId,
  status = status.code,
  createdBy = createdBy,
  createdAt = createdAt,
  updatedBy = updatedBy ?: createdBy,
  updatedAt = updatedAt ?: createdAt,
  comment = comment,
)
