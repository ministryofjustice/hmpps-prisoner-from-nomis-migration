package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.movements.release

import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.security.oauth2.client.ReactiveOAuth2AuthorizedClientManager
import org.springframework.stereotype.Component
import org.springframework.web.reactive.function.client.WebClient
import uk.gov.justice.hmpps.kotlin.auth.reactiveAuthorisedWebClient
import uk.gov.justice.hmpps.kotlin.auth.reactiveHealthWebClient
import uk.gov.justice.hmpps.kotlin.health.ReactiveHealthPingCheck
import java.time.Duration

@Configuration
class ReleaseScheduleConfiguration(
  @Value("\${api.base.url.release-scheduler}") val releaseSchedulerUrl: String,
  @Value("\${api.health-timeout:2s}") val healthTimeout: Duration,
  @Value("\${api.release-scheduler-timeout:10s}") val dpsTimeout: Duration,
  @Value("\${api.release-scheduler-mapping-timeout:60s}") val mappingTimeout: Duration,
  @Value("\${api.base.url.mapping}") val mappingApiBaseUri: String,
) {

  @Bean
  fun releaseScheduleDpsApiWebClient(
    authorizedClientManager: ReactiveOAuth2AuthorizedClientManager,
    builder: WebClient.Builder,
  ): WebClient = builder.reactiveAuthorisedWebClient(authorizedClientManager, registrationId = "release-scheduler-api", url = releaseSchedulerUrl, dpsTimeout)

  @Bean
  fun releaseScheduleMappingApiWebClient(authorizedClientManager: ReactiveOAuth2AuthorizedClientManager, builder: WebClient.Builder): WebClient = builder.reactiveAuthorisedWebClient(authorizedClientManager, registrationId = "nomis-mapping-api", url = mappingApiBaseUri, mappingTimeout)

  @Bean
  fun releaseSchedulerApiHealthWebClient(builder: WebClient.Builder): WebClient = builder.reactiveHealthWebClient(releaseSchedulerUrl, healthTimeout)

  @Component("releaseSchedulerApi")
  class ReleaseSchedulerApiHealth(@Qualifier("releaseSchedulerApiHealthWebClient") webClient: WebClient) : ReactiveHealthPingCheck(webClient)
}
