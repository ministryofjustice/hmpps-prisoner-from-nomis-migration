package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson

import kotlinx.coroutines.reactor.awaitSingle
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Service
import org.springframework.web.reactive.function.client.WebClient
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.api.SysconSyncApi
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.PrisonAddress
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.PrisonAddressUsage
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.PrisonAddressesAndContactsRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.PrisonAlias
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.PrisonAliasesAndIdentifiersRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.PrisonContact
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.PrisonIdentifiersRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.PrisonMerge
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.PrisonReligionHistory
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.PrisonReligionRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.PrisonReligionSaveResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.PrisonReligionUpdateRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.SysconAddressMapping
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.SysconAddressUsageMapping
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.SysconAddressesAndContactsResponseBody
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.SysconAliasMapping
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.SysconAliasesAndIdentifiersResponseBody
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.SysconContactMapping
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.SysconIdentifiersResponseBody
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.SysconPersonMergeResponseBody
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.SysconReligionResponseBody
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.awaitBodyOrLogAndRethrowBadRequest

@Service
class CorePersonCprApiService(@Qualifier("corePersonApiWebClient") webClient: WebClient) {
  private val api = SysconSyncApi(webClient)

  suspend fun migrateCorePersonAddressesAndContacts(prisonNumber: String, request: PrisonAddressesAndContactsRequest): SysconAddressesAndContactsResponseBody = api
    .prepare(api.saveAddressesAndContactsRequestConfig(prisonNumber, request))
    .retrieve()
    .awaitBodyOrLogAndRethrowBadRequest()

  suspend fun migrateCorePersonAliasesAndIdentifiers(prisonNumber: String, request: PrisonAliasesAndIdentifiersRequest): SysconAliasesAndIdentifiersResponseBody = api
    .prepare(api.saveAliasesAndIdentifiersRequestConfig(prisonNumber, request))
    .retrieve()
    .awaitBodyOrLogAndRethrowBadRequest()

  suspend fun syncReplaceIdentifiers(prisonNumber: String, cprAliasId: String, request: PrisonIdentifiersRequest): SysconIdentifiersResponseBody = api
    .prepare(api.replaceIdentifiersRequestConfig(prisonNumber, cprAliasId, request))
    .retrieve()
    .awaitBodyOrLogAndRethrowBadRequest()

  suspend fun migrateCorePersonReligion(prisonNumber: String, request: PrisonReligionRequest): SysconReligionResponseBody = api
    .prepare(api.savePrisonerReligionsRequestConfig(prisonNumber, request))
    .retrieve()
    .awaitBodyOrLogAndRethrowBadRequest()

  suspend fun syncCreateOffenderBelief(prisonNumber: String, religion: PrisonReligionHistory): PrisonReligionSaveResponse = api
    .prepare(api.savePrisonReligionRequestConfig(prisonNumber, religion))
    .retrieve()
    .awaitBodyOrLogAndRethrowBadRequest()

  suspend fun syncUpdateOffenderBelief(prisonNumber: String, cprReligionId: String, religion: PrisonReligionUpdateRequest): Unit = api
    .updatePrisonReligion(prisonNumber, cprReligionId, religion)
    .awaitSingle()

  suspend fun syncCreateContact(prisonNumber: String, contact: PrisonContact): SysconContactMapping = api
    .prepare(api.createPrisonerContactRequestConfig(prisonNumber, contact))
    .retrieve()
    .awaitBodyOrLogAndRethrowBadRequest()

  suspend fun syncUpdateContact(prisonNumber: String, cprContactId: String, contact: PrisonContact): Unit = api
    .updatePrisonerContact(prisonNumber, cprContactId, contact)
    .awaitSingle()

  suspend fun syncDeleteContact(prisonNumber: String, cprContactId: String): Unit = api
    .deletePrisonerContact(prisonNumber, cprContactId)
    .awaitSingle()

  suspend fun syncCreateAddress(prisonNumber: String, address: PrisonAddress): SysconAddressMapping = api
    .prepare(api.createPrisonerAddressRequestConfig(prisonNumber, address))
    .retrieve()
    .awaitBodyOrLogAndRethrowBadRequest()

  suspend fun syncUpdateAddress(prisonNumber: String, cprAddressId: String, address: PrisonAddress): Unit = api
    .updatePrisonerAddress(prisonNumber, cprAddressId, address)
    .awaitSingle()

  suspend fun syncDeleteAddress(prisonNumber: String, cprAddressId: String): Unit = api
    .deletePrisonerAddress(prisonNumber, cprAddressId)
    .awaitSingle()

  suspend fun syncCreateAlias(prisonNumber: String, alias: PrisonAlias): SysconAliasMapping = api
    .prepare(api.createPrisonerAliasRequestConfig(prisonNumber, alias))
    .retrieve()
    .awaitBodyOrLogAndRethrowBadRequest()

  suspend fun syncUpdateAlias(prisonNumber: String, cprAliasId: String, alias: PrisonAlias): Unit = api
    .updatePrisonerAlias(prisonNumber, cprAliasId, alias)
    .awaitSingle()

  suspend fun syncDeleteAlias(prisonNumber: String, cprAliasId: String): Unit = api
    .deletePrisonerAlias(prisonNumber, cprAliasId)
    .awaitSingle()

  suspend fun syncDelete(prisonNumber: String): Unit = api
    .deletePrisoner(prisonNumber)
    .awaitSingle()

  suspend fun processPrisonMerge(prisonNumber: String, prisonMerge: PrisonMerge): SysconPersonMergeResponseBody = api
    .prepare(api.processPrisonMergeRequestConfig(prisonNumber, prisonMerge))
    .retrieve()
    .awaitBodyOrLogAndRethrowBadRequest()

  suspend fun syncPrimaryName(prisonNumber: String, cprAliasId: String): Unit = api
    .processPrisonPrimaryName(prisonNumber, cprAliasId)
    .awaitSingle()

  suspend fun syncCreateAddressContact(prisonNumber: String, cprAddressId: String, contact: PrisonContact): SysconContactMapping = api
    .prepare(api.createPrisonerAddressContactRequestConfig(prisonNumber, cprAddressId, contact))
    .retrieve()
    .awaitBodyOrLogAndRethrowBadRequest()

  suspend fun syncUpdateAddressContact(prisonNumber: String, cprAddressId: String, cprContactId: String, contact: PrisonContact): Unit = api
    .updatePrisonerAddressContact(prisonNumber, cprAddressId, cprContactId, contact)
    .awaitSingle()

  suspend fun syncDeleteAddressContact(prisonNumber: String, cprContactId: String): Unit = api
    .deletePrisonerAddressContact(prisonNumber, cprContactId)
    .awaitSingle()

  suspend fun syncCreateAddressUsage(prisonNumber: String, cprAddressId: String, addressUsage: PrisonAddressUsage): SysconAddressUsageMapping = api
    .prepare(api.createPrisonerAddressUsageRequestConfig(prisonNumber, cprAddressId, addressUsage))
    .retrieve()
    .awaitBodyOrLogAndRethrowBadRequest()

  suspend fun syncUpdateAddressUsage(prisonNumber: String, cprAddressId: String, cprAddressUsageId: String, addressUsage: PrisonAddressUsage): Unit = api
    .updatePrisonerAddressUsage(prisonNumber, cprAddressId, cprAddressUsageId, addressUsage)
    .awaitSingle()

  suspend fun syncDeleteAddressUsage(prisonNumber: String, cprAddressId: String, cprAddressUsageId: String): Unit = api
    .deletePrisonerAddressUsage(prisonNumber, cprAddressId, cprAddressUsageId)
    .awaitSingle()
}
