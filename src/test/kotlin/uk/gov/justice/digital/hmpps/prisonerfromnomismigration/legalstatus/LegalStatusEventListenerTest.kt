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
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helper.bookingDeletedEvent
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helper.bookingMovedDomainEvent
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.helper.mergeDomainEvent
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
    listener.onMessage(imprisonmentStatusEvent(eventType = "OFFENDER_IMPRISON_STATUSES-INSERTED")).get()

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
    listener.onMessage(imprisonmentStatusEvent(eventType = "OFFENDER_IMPRISON_STATUSES-UPDATED")).get()

    runBlocking {
      verify(syncService).imprisonmentStatusUpdated(check { assertThat(it.bookingId).isEqualTo(12345) })
    }
  }

  @Test
  fun `will call imprisonmentStatusDeleted for a deleted event`() {
    listener.onMessage(imprisonmentStatusEvent(eventType = "OFFENDER_IMPRISON_STATUSES-DELETED")).get()

    runBlocking {
      verify(syncService).imprisonmentStatusDeleted(check { assertThat(it.bookingId).isEqualTo(12345) })
    }
  }

  @Test
  fun `will call prisonerMerged for a prisoner merged event`() {
    listener.onMessage(mergeDomainEvent(bookingId = 12345, offenderNo = "A1234KT", removedOffenderNo = "A1000KT")).get()

    runBlocking {
      verify(syncService).prisonerMerged(
        check {
          assertThat(it.additionalInformation.bookingId).isEqualTo(12345)
          assertThat(it.additionalInformation.nomsNumber).isEqualTo("A1234KT")
          assertThat(it.additionalInformation.removedNomsNumber).isEqualTo("A1000KT")
        },
      )
    }
  }

  @Test
  fun `will call prisonerBookingMoved for a booking moved event`() {
    listener.onMessage(bookingMovedDomainEvent(bookingId = 12345, movedToNomsNumber = "A1234KT", movedFromNomsNumber = "A1000KT")).get()

    runBlocking {
      verify(syncService).prisonerBookingMoved(
        check {
          assertThat(it.additionalInformation.bookingId).isEqualTo(12345)
          assertThat(it.additionalInformation.movedToNomsNumber).isEqualTo("A1234KT")
          assertThat(it.additionalInformation.movedFromNomsNumber).isEqualTo("A1000KT")
        },
      )
    }
  }

  @Test
  fun `will ignore the prisoner merged event when the feature switch is disabled`() {
    whenever(eventFeatureSwitch.isEnabled(eq("prison-offender-events.prisoner.merged"), eq("legalstatus"))).thenReturn(false)

    listener.onMessage(mergeDomainEvent()).get()

    verifyNoInteractions(syncService)
  }

  @Test
  fun `will ignore the booking moved event when the feature switch is disabled`() {
    whenever(eventFeatureSwitch.isEnabled(eq("prison-offender-events.prisoner.booking.moved"), eq("legalstatus"))).thenReturn(false)

    listener.onMessage(bookingMovedDomainEvent()).get()

    verifyNoInteractions(syncService)
  }

  @Test
  fun `will call bookingDeleted for a booking deleted event`() {
    listener.onMessage(bookingDeletedEvent(bookingId = 12345, offenderNo = "A1234KT")).get()

    runBlocking {
      verify(syncService).bookingDeleted(
        check {
          assertThat(it.bookingId).isEqualTo(12345)
          assertThat(it.offenderIdDisplay).isEqualTo("A1234KT")
        },
      )
    }
  }

  @Test
  fun `will ignore the booking deleted event when the feature switch is disabled`() {
    whenever(eventFeatureSwitch.isEnabled(eq("BOOKING-DELETED"), eq("legalstatus"))).thenReturn(false)

    listener.onMessage(bookingDeletedEvent(bookingId = 12345, offenderNo = "A1234KT")).get()

    verifyNoInteractions(syncService)
  }

  @Test
  fun `will ignore an event type it does not recognise`() {
    listener.onMessage(imprisonmentStatusEvent(eventType = "OTHER_EVENT-INSERTED")).get()

    verifyNoInteractions(syncService)
  }

  @Test
  fun `will ignore the event when the feature switch is disabled`() {
    whenever(eventFeatureSwitch.isEnabled(eq("OFFENDER_IMPRISON_STATUSES-INSERTED"), eq("legalstatus"))).thenReturn(false)

    listener.onMessage(imprisonmentStatusEvent(eventType = "OFFENDER_IMPRISON_STATUSES-INSERTED")).get()

    verifyNoInteractions(syncService)
  }
}
