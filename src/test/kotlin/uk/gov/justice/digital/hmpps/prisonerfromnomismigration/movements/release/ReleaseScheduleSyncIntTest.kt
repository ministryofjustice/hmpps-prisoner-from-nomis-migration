package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.movements.release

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
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.movements.MovementsIntegrationTestBase
import uk.gov.justice.digital.hmpps.prisonerfromnomismigration.service.RELEASE_SCHEDULES_SYNC_QUEUE_ID
import uk.gov.justice.hmpps.sqs.HmppsQueue
import uk.gov.justice.hmpps.sqs.countAllMessagesOnQueue

class ReleaseScheduleSyncIntTest : MovementsIntegrationTestBase() {
  private val releaseSchedulesQueue by lazy { hmppsQueueService.findByQueueId(RELEASE_SCHEDULES_SYNC_QUEUE_ID) as HmppsQueue }
  private val dlqClient by lazy { releaseSchedulesQueue.sqsDlqClient as SqsAsyncClient }
  private val dlqUrl by lazy { releaseSchedulesQueue.dlqUrl as String }

  override fun getQueues(): List<HmppsQueue> = listOf(releaseSchedulesQueue)

  @ParameterizedTest
  @ValueSource(strings = ["inserted", "updated", "deleted"])
  fun `should publish telemetry for release details event`(action: String) {
    releaseSchedulesQueue.sendMessage(releaseDetailsEvent("RELEASE_DETAILS-${action.uppercase()}"))

    await untilAsserted {
      verify(telemetryClient).trackEvent(
        eq("releaseschedule-synchronisation-$action-received"),
        check {
          assertThat(it["bookingId"]).isEqualTo("12345")
          assertThat(it["offenderNo"]).isEqualTo("A1234BC")
        },
        isNull(),
      )
    }
    assertThat(dlqClient.countAllMessagesOnQueue(dlqUrl).get()).isEqualTo(0)
  }

  private fun releaseDetailsEvent(eventType: String) = // language=JSON
    """{
         "Type" : "Notification",
         "MessageId" : "57126174-e2d7-518f-914e-0056a63363b0",
         "TopicArn" : "arn:aws:sns:eu-west-2:754256621582:cloud-platform-Digital-Prison-Services-f221e27fcfcf78f6ab4f4c3cc165eee7",
         "Message" : "{\"eventType\":\"$eventType\",\"eventDatetime\":\"2026-11-11T11:21:42\",\"nomisEventType\":\"$eventType\",\"bookingId\":12345,\"offenderIdDisplay\":\"A1234BC\",\"auditModuleName\":\"OIDADMIS\"}",
         "Timestamp" : "2026-11-11T11:21:42.998Z",
         "SignatureVersion" : "1",
         "Signature" : "eePe/HtUdMyeFriH6GJe4FAJjYhQFjohJOu0+t8qULvpaw+qsGBfolKYa83fARpGDZJf9ceKd6kYGwF+OVeNViXluqPeUyoWbJ/lOjCs1tvlUuceCLy/7+eGGxkNASKJ1sWdwhO5J5I8WKUq5vfyYgL/Mygae6U71Bc0H9I2uVkw7tUYg0ZQBMSkA8HpuLLAN06qR5ahJnNDDxxoV07KY6E2dy8TheEo2Dhxq8hicl272LxWKMifM9VfR+D1i1eZNXDGsvvHmMCjumpxxYAJmrU+aqUzAU2KnhoZJTfeZT+RV+ZazjPLqX52zwA47ZFcqzCBnmrU6XwuHT4gKJcj1Q==",
         "SigningCertURL" : "https://sns.eu-west-2.amazonaws.com/SimpleNotificationService-6209c161c6221fdf56ec1eb5c821d112.pem",
         "UnsubscribeURL" : "https://sns.eu-west-2.amazonaws.com/?Action=Unsubscribe&SubscriptionArn=arn:aws:sns:eu-west-2:754256621582:cloud-platform-Digital-Prison-Services-f221e27fcfcf78f6ab4f4c3cc165eee7:3b68e1dd-c229-490f-bff9-05bd53595ddc",
         "MessageAttributes" : {
           "publishedAt" : {"Type":"String","Value":"2026-11-11T11:21:42.976312166+00:00"},
           "traceparent" : {"Type":"String","Value":"00-a0103c496069d331bd417cac78f4085c-0158c9f6485e8841-01"},
           "eventType" : {"Type":"String","Value":"$eventType"}
         }
       }
    """.trimMargin()
}
