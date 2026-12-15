package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson

import kotlinx.coroutines.reactor.awaitSingle
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Service
import org.springframework.web.reactive.function.client.WebClient
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.api.SysconSyncApi
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.PrisonReligionSaveResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.SyncPrisonAddress
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.SyncPrisonAddressUsage
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.SyncPrisonAddressesAndContactsRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.SyncPrisonAlias
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.SyncPrisonAliasesAndIdentifiersRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.SyncPrisonContact
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.SyncPrisonIdentifiersRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.SyncPrisonMerge
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.SyncPrisonReligionHistory
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.SyncPrisonReligionRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.SyncPrisonReligionUpdateRequest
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

  suspend fun migrateCorePersonAddressesAndContacts(prisonNumber: String, request: SyncPrisonAddressesAndContactsRequest): SysconAddressesAndContactsResponseBody = api
    .prepare(api.saveAddressesAndContactsRequestConfig(prisonNumber, request))
    .retrieve()
    .awaitBodyOrLogAndRethrowBadRequest()

  suspend fun migrateCorePersonAliasesAndIdentifiers(prisonNumber: String, request: SyncPrisonAliasesAndIdentifiersRequest): SysconAliasesAndIdentifiersResponseBody = api
    .prepare(api.saveAliasesAndIdentifiersRequestConfig(prisonNumber, request))
    .retrieve()
    .awaitBodyOrLogAndRethrowBadRequest()

  suspend fun syncReplaceIdentifiers(prisonNumber: String, cprAliasId: String, request: SyncPrisonIdentifiersRequest): SysconIdentifiersResponseBody = api
    .prepare(api.replaceIdentifiersRequestConfig(prisonNumber, cprAliasId, request))
    .retrieve()
    .awaitBodyOrLogAndRethrowBadRequest()

  suspend fun migrateCorePersonReligion(prisonNumber: String, request: SyncPrisonReligionRequest): SysconReligionResponseBody = api
    .prepare(api.savePrisonerReligionsRequestConfig(prisonNumber, request))
    .retrieve()
    .awaitBodyOrLogAndRethrowBadRequest()

  suspend fun syncCreateOffenderBelief(prisonNumber: String, religion: SyncPrisonReligionHistory): PrisonReligionSaveResponse = api
    .prepare(api.savePrisonReligionRequestConfig(prisonNumber, religion))
    .retrieve()
    .awaitBodyOrLogAndRethrowBadRequest()

  suspend fun syncUpdateOffenderBelief(prisonNumber: String, cprReligionId: String, religion: SyncPrisonReligionUpdateRequest): Unit = api
    .updatePrisonReligion(prisonNumber, cprReligionId, religion)
    .awaitSingle()

  suspend fun syncCreateContact(prisonNumber: String, contact: SyncPrisonContact): SysconContactMapping = api
    .prepare(api.createPrisonerContactRequestConfig(prisonNumber, contact))
    .retrieve()
    .awaitBodyOrLogAndRethrowBadRequest()

  suspend fun syncUpdateContact(prisonNumber: String, cprContactId: String, contact: SyncPrisonContact): Unit = api
    .updatePrisonerContact(prisonNumber, cprContactId, contact)
    .awaitSingle()

  suspend fun syncDeleteContact(prisonNumber: String, cprContactId: String): Unit = api
    .deletePrisonerContact(prisonNumber, cprContactId)
    .awaitSingle()

  suspend fun syncCreateAddress(prisonNumber: String, address: SyncPrisonAddress): SysconAddressMapping = api
    .prepare(api.createPrisonerAddressRequestConfig(prisonNumber, address))
    .retrieve()
    .awaitBodyOrLogAndRethrowBadRequest()

  suspend fun syncUpdateAddress(prisonNumber: String, cprAddressId: String, address: SyncPrisonAddress): Unit = api
    .updatePrisonerAddress(prisonNumber, cprAddressId, address)
    .awaitSingle()

  suspend fun syncDeleteAddress(prisonNumber: String, cprAddressId: String): Unit = api
    .deletePrisonerAddress(prisonNumber, cprAddressId)
    .awaitSingle()

  suspend fun syncCreateAlias(prisonNumber: String, alias: SyncPrisonAlias): SysconAliasMapping = api
    .prepare(api.createPrisonerAliasRequestConfig(prisonNumber, alias))
    .retrieve()
    .awaitBodyOrLogAndRethrowBadRequest()

  suspend fun syncUpdateAlias(prisonNumber: String, cprAliasId: String, alias: SyncPrisonAlias): Unit = api
    .updatePrisonerAlias(prisonNumber, cprAliasId, alias)
    .awaitSingle()

  suspend fun syncDeleteAlias(prisonNumber: String, cprAliasId: String): Unit = api
    .deletePrisonerAlias(prisonNumber, cprAliasId)
    .awaitSingle()

  suspend fun syncDelete(prisonNumber: String): Unit = api
    .deletePrisoner(prisonNumber)
    .awaitSingle()

  suspend fun processPrisonMerge(prisonNumber: String, prisonMerge: SyncPrisonMerge): SysconPersonMergeResponseBody = api
    .prepare(api.processPrisonMergeRequestConfig(prisonNumber, prisonMerge))
    .retrieve()
    .awaitBodyOrLogAndRethrowBadRequest()

  suspend fun syncPrimaryName(prisonNumber: String, cprAliasId: String): Unit = api
    .processPrisonPrimaryName(prisonNumber, cprAliasId)
    .awaitSingle()

  suspend fun syncCreateAddressContact(prisonNumber: String, cprAddressId: String, contact: SyncPrisonContact): SysconContactMapping = api
    .prepare(api.createPrisonerAddressContactRequestConfig(prisonNumber, cprAddressId, contact))
    .retrieve()
    .awaitBodyOrLogAndRethrowBadRequest()

  suspend fun syncUpdateAddressContact(prisonNumber: String, cprAddressId: String, cprContactId: String, contact: SyncPrisonContact): Unit = api
    .updatePrisonerAddressContact(prisonNumber, cprAddressId, cprContactId, contact)
    .awaitSingle()

  suspend fun syncDeleteAddressContact(prisonNumber: String, cprContactId: String): Unit = api
    .deletePrisonerAddressContact(prisonNumber, cprContactId)
    .awaitSingle()

  suspend fun syncCreateAddressUsage(prisonNumber: String, cprAddressId: String, addressUsage: SyncPrisonAddressUsage): SysconAddressUsageMapping = api
    .prepare(api.createPrisonerAddressUsageRequestConfig(prisonNumber, cprAddressId, addressUsage))
    .retrieve()
    .awaitBodyOrLogAndRethrowBadRequest()

  suspend fun syncUpdateAddressUsage(prisonNumber: String, cprAddressId: String, cprAddressUsageId: String, addressUsage: SyncPrisonAddressUsage): Unit = api
    .updatePrisonerAddressUsage(prisonNumber, cprAddressId, cprAddressUsageId, addressUsage)
    .awaitSingle()

  suspend fun syncDeleteAddressUsage(prisonNumber: String, cprAddressId: String, cprAddressUsageId: String): Unit = api
    .deletePrisonerAddressUsage(prisonNumber, cprAddressId, cprAddressUsageId)
    .awaitSingle()
}
