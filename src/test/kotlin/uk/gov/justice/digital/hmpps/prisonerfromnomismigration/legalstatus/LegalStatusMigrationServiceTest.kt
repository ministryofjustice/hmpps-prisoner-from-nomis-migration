package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus

import kotlinx.coroutines.test.runTest
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.json.JsonTest
import org.springframework.web.reactive.function.client.WebClient
import tools.jackson.databind.json.JsonMapper
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.nomisprisoner.model.PrisonNumberAndRootOffenderId
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.service.MigrationType

@JsonTest
internal class LegalStatusMigrationServiceTest(@Autowired private val jsonMapper: JsonMapper) {
  private val service = LegalStatusMigrationService(
    mappingApiWebClient = mock<WebClient>(),
    jsonMapper = jsonMapper,
    pageSize = 1000,
    completeCheckDelaySeconds = 10,
    completeCheckRetrySeconds = 1,
    completeCheckCount = 9,
    completeCheckScheduledRetrySeconds = 10,
  )

  @Nested
  inner class Queue {
    @Test
    fun `is registered against the legal status queue`() {
      assertThat(MigrationType.LEGAL_STATUS.queueId).isEqualTo("migrationlegalstatus")
    }
  }

  @Nested
  inner class GetIds {
    @Test
    fun `returns no ids until the migration is implemented`() = runTest {
      assertThat(service.getTotalNumberOfIds(Any())).isEqualTo(0)
      assertThat(service.getRangeOfIds(Any(), 1000)).isEmpty()
    }
  }

  @Nested
  inner class ParseContextNomisId {
    @Test
    fun `parses the prisoner id from the message body`() {
      val message = service.parseContextNomisId(
        """{"type":"MIGRATE_ENTITY","context":{"type":"LEGAL_STATUS","migrationId":"2020-05-23T11:30:00","estimatedCount":1,"body":{"rootOffenderId":1234,"prisonNumber":"A1234KT"}}}""",
      )

      assertThat(message.context.body).isEqualTo(PrisonNumberAndRootOffenderId(1234, "A1234KT"))
      assertThat(message.context.type).isEqualTo(MigrationType.LEGAL_STATUS)
    }
  }
}
