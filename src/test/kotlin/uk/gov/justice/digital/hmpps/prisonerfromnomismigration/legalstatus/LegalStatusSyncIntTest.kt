package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.legalstatus

import org.assertj.core.api.Assertions.assertThat
import org.awaitility.kotlin.await
import org.awaitility.kotlin.untilAsserted
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.kotlin.check
import org.mockito.kotlin.eq
import org.mockito.kotlin.isNull
import org.mockito.kotlin.verify
import software.amazon.awssdk.services.sqs.SqsAsyncClient
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.integration.sendMessage
import uk.gov.justice.hmpps.sqs.countAllMessagesOnQueue

class LegalStatusSyncIntTest : LegalStatusIntegrationTestBase() {
  private val dlqClient by lazy { legalStatusOffenderEventsQueue.sqsDlqClient as SqsAsyncClient }
  private val dlqUrl by lazy { legalStatusOffenderEventsQueue.dlqUrl as String }

  @ParameterizedTest
  @ValueSource(strings = ["inserted", "updated", "deleted"])
  fun `should publish telemetry for imprisonment status event`(action: String) {
    legalStatusOffenderEventsQueue.sendMessage(
      imprisonmentStatusEvent(eventType = "OFFENDER_IMPRISON-STATUSES_${action.uppercase()}"),
    )

    await untilAsserted {
      verify(telemetryClient).trackEvent(
        eq("legalstatus-synchronisation-$action-received"),
        check {
          assertThat(it["bookingId"]).isEqualTo("12345")
          assertThat(it["offenderNo"]).isEqualTo("A1234BC")
          assertThat(it["nomisSequence"]).isEqualTo("3")
        },
        isNull(),
      )
    }
    assertThat(dlqClient.countAllMessagesOnQueue(dlqUrl).get()).isEqualTo(0)
  }
}

fun imprisonmentStatusEvent(
  eventType: String,
  bookingId: Long = 12345,
  offenderNo: String = "A1234BC",
  imprisonmentStatusSeq: Long = 3,
  auditModuleName: String = "OIDADMIS",
) = // language=JSON
  """{
    "MessageId": "ae06c49e-1f41-4b9f-b2f2-dcca610d02cd", "Type": "Notification", "Timestamp": "2019-10-21T14:01:18.500Z", 
    "Message": "{\"eventType\":\"$eventType\",\"eventDatetime\":\"2019-10-21T15:00:25.489964\",\"bookingId\":$bookingId,\"offenderIdDisplay\":\"$offenderNo\",\"imprisonmentStatusSeq\":$imprisonmentStatusSeq,\"auditModuleName\":\"$auditModuleName\",\"nomisEventType\":\"$eventType\" }",
    "TopicArn": "arn:aws:sns:eu-west-1:000000000000:offender_events", 
    "MessageAttributes": {
      "eventType": {"Type": "String", "Value": "$eventType"}, 
      "id": {"Type": "String", "Value": "8b07cbd9-0820-0a0f-c32f-a9429b618e0b"}, 
      "contentType": {"Type": "String", "Value": "text/plain;charset=UTF-8"}, 
      "timestamp": {"Type": "Number.java.lang.Long", "Value": "1571666478344"}
    }
}
  """.trimIndent()
