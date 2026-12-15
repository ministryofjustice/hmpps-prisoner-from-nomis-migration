package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson

import org.springframework.beans.factory.annotation.Value
import org.springframework.core.ParameterizedTypeReference
import org.springframework.stereotype.Service
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.readValue
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.SyncPrisonAddress
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.SyncPrisonAddressUsage
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.SyncPrisonAddressUsage.AddressUsageCode
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.SyncPrisonAddressesAndContactsRequest
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.SyncPrisonContact
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.SysconAddressesAndContactsResponseBody
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.coreperson.model.SysconContactMapping
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.data.MigrationContext
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helpers.trackEvent
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.integration.history.DuplicateErrorResponse
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.CorePersonAddressContactMappingsDto
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.CorePersonAddressContactMappingsResult
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.CorePersonAddressMappingDto
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.CorePersonAddressUsageMappingDto
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.CorePersonContactMappingDto
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.CorePersonContactMappingDto.NomisContactType
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.CorePersonMappingDto
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomismappings.model.CorePersonMappingIdDto
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.CodeDescription
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.CorePersonAddressContact
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.OffenderAddress
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.OffenderAddressUsage
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.OffenderEmailAddress
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.OffenderPhoneNumber
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.service.MigrationMessage
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.service.MigrationType.CORE_PERSON_ADDRESS_CONTACT
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.service.NomisApiService

@Service
class CorePersonAddressContactMigrationService(
  private val corePersonAddressContactMappingService: CorePersonAddressContactMappingService,
  private val corePersonNomisApiService: CorePersonNomisApiService,
  private val cprApiService: CorePersonCprApiService,
  nomisApiService: NomisApiService,
  jsonMapper: JsonMapper,
  @Value($$"${coreperson.page.size:1000}") pageSize: Long,
  @Value($$"${coreperson.complete-check.delay-seconds}") completeCheckDelaySeconds: Int,
  @Value($$"${coreperson.complete-check.retry-seconds:1}") completeCheckRetrySeconds: Int,
  @Value($$"${coreperson.complete-check.count}") completeCheckCount: Int,
  @Value($$"${complete-check.scheduled-retry-seconds}") completeCheckScheduledRetrySeconds: Int,
) : CorePersonMigrationService<CorePersonAddressContactMappingsDto>(
  mappingService = corePersonAddressContactMappingService,
  migrationType = CORE_PERSON_ADDRESS_CONTACT,
  nomisApiService = nomisApiService,
  jsonMapper = jsonMapper,
  pageSize = pageSize,
  completeCheckDelaySeconds = completeCheckDelaySeconds,
  completeCheckRetrySeconds = completeCheckRetrySeconds,
  completeCheckCount = completeCheckCount,
  completeCheckScheduledRetrySeconds = completeCheckScheduledRetrySeconds,
) {

  override suspend fun getExistingMapping(prisonNumber: String): CorePersonMappingDto? = corePersonAddressContactMappingService.getCorePersonByPrisonNumberOrNull(prisonNumber = prisonNumber)

  override suspend fun migratePrisoner(prisonNumber: String, migrationId: String): CorePersonAddressContactMappingsDto {
    val addressesAndContacts = corePersonNomisApiService.getCorePersonAddressesAndContacts(nomisPrisonNumber = prisonNumber)
    return cprApiService.migrateCorePersonAddressesAndContacts(
      prisonNumber,
      addressesAndContacts.toMigrateAddressesAndContactsRequest(),
    ).toCorePersonAddressContactMappingsDto(migrationId = migrationId)
  }

  override suspend fun createMappingOrOnFailureDo(
    context: MigrationContext<*>,
    mapping: CorePersonAddressContactMappingsDto,
    failureHandler: suspend (error: Throwable) -> Unit,
  ) {
    runCatching {
      mappingService.createMapping(
        mapping,
        object : ParameterizedTypeReference<DuplicateErrorResponse<CorePersonAddressContactMappingsDto>>() {},
      )
    }.onFailure {
      failureHandler(it)
    }.onSuccess {
      if (it.isError) {
        val duplicateErrorDetails = it.errorResponse!!.moreInfo
        telemetryClient.trackEvent(
          "${CORE_PERSON_ADDRESS_CONTACT.telemetryName}-migration-duplicate",
          mapOf(
            "duplicateCprId" to duplicateErrorDetails.duplicate.personMapping.cprId,
            "duplicateNomisPrisonNumber" to duplicateErrorDetails.duplicate.personMapping.nomisPrisonNumber,
            "existingCprId" to duplicateErrorDetails.existing.personMapping.cprId,
            "existingNomisPrisonNumber" to duplicateErrorDetails.existing.personMapping.nomisPrisonNumber,
            "migrationId" to context.migrationId,
          ),
        )
      } else {
        telemetryClient.trackEvent(
          "${CORE_PERSON_ADDRESS_CONTACT.telemetryName}-migration-entity-migrated",
          mapOf(
            "nomisPrisonNumber" to mapping.personMapping.nomisPrisonNumber,
            "cprId" to mapping.personMapping.cprId,
            "migrationId" to context.migrationId,
          ),
        )
      }
    }
  }

  override fun parseContextMapping(json: String): MigrationMessage<*, CorePersonAddressContactMappingsDto> = jsonMapper.readValue(json)
}

internal fun CorePersonAddressContact.toMigrateAddressesAndContactsRequest(existingMappings: CorePersonAddressContactMappingsResult = emptyCorePersonMappingResult()): SyncPrisonAddressesAndContactsRequest = SyncPrisonAddressesAndContactsRequest(
  addresses = addresses?.map { it.toPrisonAddressRequest(existingMappings) } ?: emptyList(),
  contacts = (phoneNumbers?.map { it.toPrisonPhoneNumberRequest(existingMappings) } ?: emptyList()) + (emailAddresses?.map { it.toPrisonEmailAddressRequest(existingMappings) } ?: emptyList()),
)

internal fun emptyCorePersonMappingResult(): CorePersonAddressContactMappingsResult = CorePersonAddressContactMappingsResult(
  addresses = emptyList(),
  contacts = emptyList(),
  addressUsages = emptyList(),
)

internal fun OffenderAddress.toPrisonAddressRequest(existingMappings: CorePersonAddressContactMappingsResult = emptyCorePersonMappingResult()): SyncPrisonAddress = SyncPrisonAddress(
  cprAddressId = existingMappings.addresses.firstOrNull { it.nomisId == addressId }?.cprId,
  nomisAddressId = addressId,
  subBuildingName = flat,
  buildingName = premise,
  thoroughfareName = street,
  dependentLocality = locality,
  postcode = postcode,
  postTown = city?.description,
  county = county?.description,
  countryCode = country.mapCountryCode(),
  isPrimary = primaryAddress,
  noFixedAbode = noFixedAddress,
  isMail = mailAddress,
  comment = comment,
  startDate = startDate,
  endDate = endDate,
  createDateTime = createdDateTime,
  createUserId = createdByUsername,
  modifyDateTime = lastUpdatedDateTime,
  modifyUserId = lastUpdatedByUsername,
  addressUsage = usages?.map { it.toPrisonAddressUsageRequest(existingMappings) } ?: emptyList(),
  contacts = phoneNumbers?.map { it.toPrisonPhoneNumberRequest(existingMappings) } ?: emptyList(),
)

private fun CodeDescription?.mapCountryCode(): SyncPrisonAddress.CountryCode? = when (this?.code) {
  null -> null
  "IOM" -> SyncPrisonAddress.CountryCode.IMN
  "ROM" -> SyncPrisonAddress.CountryCode.ROU
  else -> SyncPrisonAddress.CountryCode.valueOf(code)
}

internal fun OffenderAddressUsage.toPrisonAddressUsageRequest(existingMappings: CorePersonAddressContactMappingsResult = emptyCorePersonMappingResult()): SyncPrisonAddressUsage = SyncPrisonAddressUsage(
  cprAddressUsageId = existingMappings.addressUsages.firstOrNull { it.nomisId == addressId && it.addressUsageCode == usage }?.cprId,
  nomisAddressUsageId = addressId,
  addressUsageCode = AddressUsageCode.valueOf(usage),
  isActive = active,
  createDateTime = createdDateTime,
  createUserId = createdByUsername,
  modifyDateTime = lastUpdatedDateTime,
  modifyUserId = lastUpdatedByUsername,
)

internal fun OffenderPhoneNumber.toPrisonPhoneNumberRequest(existingMappings: CorePersonAddressContactMappingsResult = emptyCorePersonMappingResult()): SyncPrisonContact = SyncPrisonContact(
  cprContactId = existingMappings.contacts.filter { it.nomisContactType == NomisContactType.PHONE }.firstOrNull { it.nomisId == phoneId }?.cprId,
  type = if (type.code == "MOB") SyncPrisonContact.Type.MOBILE else SyncPrisonContact.Type.valueOf(type.code),
  createDateTime = createdDateTime,
  createUserId = createdByUsername,
  nomisContactId = phoneId,
  value = number,
  extension = extension,
  modifyDateTime = lastUpdatedDateTime,
  modifyUserId = lastUpdatedByUsername,
)

internal fun OffenderEmailAddress.toPrisonEmailAddressRequest(existingMappings: CorePersonAddressContactMappingsResult = emptyCorePersonMappingResult()): SyncPrisonContact = SyncPrisonContact(
  cprContactId = existingMappings.contacts.filter { it.nomisContactType == NomisContactType.EMAIL }.firstOrNull { it.nomisId == emailAddressId }?.cprId,
  type = SyncPrisonContact.Type.EMAIL,
  createDateTime = createdDateTime,
  createUserId = createdByUsername,
  nomisContactId = emailAddressId,
  value = email,
  modifyDateTime = lastUpdatedDateTime,
  modifyUserId = lastUpdatedByUsername,
)

fun SysconAddressesAndContactsResponseBody.toCorePersonAddressContactMappingsDto(
  migrationId: String? = null,
  migrationType: CorePersonAddressContactMappingsDto.MappingType = CorePersonAddressContactMappingsDto.MappingType.MIGRATED,
): CorePersonAddressContactMappingsDto {
  val migrationTypes = when (migrationType) {
    CorePersonAddressContactMappingsDto.MappingType.MIGRATED -> MigrationTypes(
      CorePersonAddressMappingDto.MappingType.MIGRATED,
      CorePersonAddressUsageMappingDto.MappingType.MIGRATED,
      CorePersonContactMappingDto.MappingType.MIGRATED,
    )
    CorePersonAddressContactMappingsDto.MappingType.CPR_CREATED -> MigrationTypes(
      CorePersonAddressMappingDto.MappingType.CPR_CREATED,
      CorePersonAddressUsageMappingDto.MappingType.CPR_CREATED,
      CorePersonContactMappingDto.MappingType.CPR_CREATED,
    )
    CorePersonAddressContactMappingsDto.MappingType.NOMIS_CREATED -> MigrationTypes(
      CorePersonAddressMappingDto.MappingType.NOMIS_CREATED,
      CorePersonAddressUsageMappingDto.MappingType.NOMIS_CREATED,
      CorePersonContactMappingDto.MappingType.NOMIS_CREATED,
    )
  }
  return CorePersonAddressContactMappingsDto(
    mappingType = migrationType,
    label = migrationId,
    personMapping = CorePersonMappingIdDto(
      cprId = prisonNumber,
      nomisPrisonNumber = prisonNumber,
    ),
    addresses = addressesMappings.map {
      CorePersonAddressMappingDto(
        cprId = it.cprAddressId,
        nomisId = it.nomisAddressId,
        nomisPrisonNumber = prisonNumber,
        mappingType = migrationTypes.addressType,
        label = migrationId,
      )
    },
    addressUsages = addressesMappings.flatMap { a ->
      a.addressUsageMappings.map {
        CorePersonAddressUsageMappingDto(
          cprId = it.cprAddressUsageId,
          nomisId = it.nomisAddressUsageId,
          nomisPrisonNumber = prisonNumber,
          mappingType = migrationTypes.addressUsageType,
          addressUsageCode = it.nomisAddressUsageCode.value,
          label = migrationId,
        )
      }
    },
    contacts = addressesMappings.flatMap { a ->
      a.contactMappings.map {
        CorePersonContactMappingDto(
          cprId = it.cprContactId,
          nomisId = it.nomisContactId,
          nomisContactType = NomisContactType.PHONE,
          nomisPrisonNumber = prisonNumber,
          mappingType = migrationTypes.contactType,
          label = migrationId,
        )
      }
    } +
      contactMappings.map {
        CorePersonContactMappingDto(
          cprId = it.cprContactId,
          nomisId = it.nomisContactId,
          nomisContactType = if (it.nomisContactType == SysconContactMapping.NomisContactType.EMAIL) NomisContactType.EMAIL else NomisContactType.PHONE,
          nomisPrisonNumber = prisonNumber,
          mappingType = migrationTypes.contactType,
          label = migrationId,
        )
      },
  )
}

data class MigrationTypes(
  val addressType: CorePersonAddressMappingDto.MappingType,
  val addressUsageType: CorePersonAddressUsageMappingDto.MappingType,
  val contactType: CorePersonContactMappingDto.MappingType,
)
