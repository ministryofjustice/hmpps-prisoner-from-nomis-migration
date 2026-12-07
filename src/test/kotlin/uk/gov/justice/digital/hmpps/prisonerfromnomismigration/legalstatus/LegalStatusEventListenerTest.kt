package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus

import kotlinx.coroutines.runBlocking
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.check
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.json.JsonTest
import tools.jackson.databind.json.JsonMapper
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.listeners.EventFeatureSwitch

@JsonTest
internal class LegalStatusEventListenerTest(@Autowired private val jsonMapper: JsonMapper) {
  private val eventFeatureSwitch: EventFeatureSwitch = mock()
  private val syncService: LegalStatusSyncService = mock()

  private val listener = LegalStatusEventListener(
    jsonMapper = jsonMapper,
    eventFeatureSwitch = eventFeatureSwitch,
    syncService = syncService,
  )

  @BeforeEach
  fun setUp() {
    whenever(eventFeatureSwitch.isEnabled(any(), eq("legalstatus"))).thenReturn(true)
  }

  @Test
  fun `will call imprisonmentStatusInserted for an inserted event`() {
    listener.onMessage(imprisonmentStatusEvent(eventType = "OFFENDER_IMPRISON-STATUSES_INSERTED")).get()

    runBlocking {
      verify(syncService).imprisonmentStatusInserted(
        check {
          assertThat(it.bookingId).isEqualTo(12345)
          assertThat(it.offenderIdDisplay).isEqualTo("A1234BC")
          assertThat(it.imprisonmentStatusSeq).isEqualTo(3)
          assertThat(it.auditModuleName).isEqualTo("OIDADMIS")
        },
      )
    }
  }

  @Test
  fun `will call imprisonmentStatusUpdated for an updated event`() {
    listener.onMessage(imprisonmentStatusEvent(eventType = "OFFENDER_IMPRISON-STATUSES_UPDATED")).get()

    runBlocking {
      verify(syncService).imprisonmentStatusUpdated(check { assertThat(it.bookingId).isEqualTo(12345) })
    }
  }

  @Test
  fun `will call imprisonmentStatusDeleted for a deleted event`() {
    listener.onMessage(imprisonmentStatusEvent(eventType = "OFFENDER_IMPRISON-STATUSES_DELETED")).get()

    runBlocking {
      verify(syncService).imprisonmentStatusDeleted(check { assertThat(it.bookingId).isEqualTo(12345) })
    }
  }

  @Test
  fun `will ignore an event type it does not recognise`() {
    listener.onMessage(imprisonmentStatusEvent(eventType = "OTHER_EVENT-INSERTED")).get()

    verifyNoInteractions(syncService)
  }

  @Test
  fun `will ignore the event when the feature switch is disabled`() {
    whenever(eventFeatureSwitch.isEnabled(eq("OFFENDER_IMPRISON-STATUSES_INSERTED"), eq("legalstatus"))).thenReturn(false)

    listener.onMessage(imprisonmentStatusEvent(eventType = "OFFENDER_IMPRISON-STATUSES_INSERTED")).get()

    verifyNoInteractions(syncService)
  }
}
