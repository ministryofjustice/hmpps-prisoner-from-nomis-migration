package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson

import kotlinx.coroutines.reactor.awaitSingle
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Service
import org.springframework.web.reactive.function.client.WebClient
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.awaitBodyOrNullWhenNotFound
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.api.CorePersonResourceApi
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.CoreOffender
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.CorePersonAddressContact
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.Identifier
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.OffenderAddress
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.OffenderAddressUsage
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.OffenderEmailAddress
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.OffenderPhoneNumber
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.WorkingName

@Service
class CorePersonNomisApiService(@Qualifier("nomisApiWebClient") private val webClient: WebClient) {
  private val api = CorePersonResourceApi(webClient)

  suspend fun getCorePersonAddressesAndContacts(nomisPrisonNumber: String): CorePersonAddressContact = api
    .getOffenderAddressesAndContactsByPrisonNumber(prisonNumber = nomisPrisonNumber)
    .awaitSingle()

  suspend fun getOffenderAddress(offenderId: Long, addressId: Long): OffenderAddress = api
    .getOffenderAddress(offenderId, addressId)
    .awaitSingle()

  suspend fun getOffenderAddressUsage(offenderId: Long, addressId: Long, usageCode: String): OffenderAddressUsage = api
    .getOffenderAddressUsage(offenderId, addressId, usageCode)
    .awaitSingle()

  suspend fun getOffenderPhone(offenderId: Long, phoneId: Long): OffenderPhoneNumber = api
    .getOffenderPhone(offenderId, phoneId)
    .awaitSingle()

  suspend fun getOffenderAddressPhone(offenderId: Long, addressId: Long, phoneId: Long): OffenderPhoneNumber = api
    .getOffenderAddressPhone(offenderId, addressId, phoneId)
    .awaitSingle()

  suspend fun getOffenderReligions(nomisPrisonNumber: String) = api.getOffenderReligionsByPrisonNumber(nomisPrisonNumber)
    .awaitSingle()

  suspend fun getOffenderEmail(offenderId: Long, emailAddressId: Long): OffenderEmailAddress = api
    .getOffenderEmail(offenderId, emailAddressId)
    .awaitSingle()

  suspend fun getOffenderAliasesAndIdentifiers(nomisPrisonNumber: String): List<CoreOffender> = api
    .getOffenderAliasesAndIdentifiers(prisonNumber = nomisPrisonNumber)
    .awaitSingle()

  suspend fun getOffenderAlias(offenderId: Long): CoreOffender = api
    .getAlias(offenderId)
    .awaitSingle()

  suspend fun getOffenderIdentifier(offenderId: Long, sequenceNumber: Int): Identifier = api
    .getIdentifier(offenderId, sequenceNumber)
    .awaitSingle()

  suspend fun getOffenderIdentifiers(offenderId: Long): List<Identifier> = api
    .getIdentifiers(offenderId)
    .awaitSingle()

  suspend fun getOffenderIdentifiersOrNull(offenderId: Long): List<Identifier>? = api.prepare(
    api.getIdentifiersRequestConfig(offenderId),
  ).retrieve()
    .awaitBodyOrNullWhenNotFound<List<Identifier>>()

  suspend fun getWorkingNameOffenderId(prisonNumber: String): Long = api
    .getWorkingName(prisonNumber)
    .awaitSingle().offenderId

  suspend fun getWorkingNameOffenderIdOrNull(prisonNumber: String): Long? = api.prepare(
    api.getWorkingNameRequestConfig(prisonNumber),
  ).retrieve()
    .awaitBodyOrNullWhenNotFound<WorkingName>()?.offenderId
}
