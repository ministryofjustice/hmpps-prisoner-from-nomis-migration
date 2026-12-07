package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.bedassignment

import kotlinx.coroutines.reactor.awaitSingle
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Service
import org.springframework.web.reactive.function.client.WebClient
import org.springframework.web.reactive.function.client.WebClientResponseException
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.bedassignment.api.NOMISMigrationAndSyncApi
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.bedassignment.model.BedAssignmentNomisMapping
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.bedassignment.model.BedAssignmentSyncResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.bedassignment.model.DuplicateBedAssignmentErrorResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.bedassignment.model.NomisBedAssignment
import java.util.UUID

@Service
class BedAssignmentDpsApiService(
  @Qualifier("bedAssignmentApiWebClient") webClient: WebClient,
) {
  private val api = NOMISMigrationAndSyncApi(webClient)

  suspend fun migratePrisoner(
    offenderNo: String,
    bedAssignments: List<NomisBedAssignment>,
  ): List<BedAssignmentNomisMapping> = api
    .migrate(offenderNo, bedAssignments)
    .awaitSingle()

  suspend fun sync(offenderNo: String, bedAssignments: List<NomisBedAssignment>): BedAssignmentSyncResponse = api
    .syncAll(offenderNo, bedAssignments)
    .awaitSingle()

  suspend fun create(offenderNo: String, bedAssignment: NomisBedAssignment): BedAssignmentNomisMapping = try {
    api.create(offenderNo, bedAssignment).awaitSingle()
  } catch (e: WebClientResponseException.Conflict) {
    val response = e.getResponseBodyAs(DuplicateBedAssignmentErrorResponse::class.java)!!
    check(response.status == 409 && response.errorCode == "DuplicateBedAssignment") {
      "Unexpected DPS bed-assignment conflict response"
    }
    val info = response.moreInfo
    check(
      info["prisonerNumber"] == offenderNo &&
        info["bookingId"] == bedAssignment.bookingId.toString() &&
        info["sequence"] == bedAssignment.sequence.toString(),
    ) { "DPS bed-assignment conflict refers to a different NOMIS key" }
    val existingId = info["existingId"] as? String
    check(!existingId.isNullOrBlank()) { "DPS bed-assignment conflict has no existing ID" }
    BedAssignmentNomisMapping(UUID.fromString(existingId), bedAssignment.bookingId, bedAssignment.sequence)
  }

  suspend fun update(offenderNo: String, id: UUID, bedAssignment: NomisBedAssignment) {
    api.update(offenderNo, id, bedAssignment).awaitSingle()
  }
}
