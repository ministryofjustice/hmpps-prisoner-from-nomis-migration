package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.finance

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.util.UUID

class IdempotencyKeySupportTest {

  @Test
  fun `GL transaction key is a version 5 UUID derived from the transaction id and entry sequence`() {
    val key = IdempotencyKeySupport.genGLTransactionIdempotencyKey(transactionId = 2345678, entrySequence = 1)

    assertThat(key).isEqualTo(UUID.fromString("1e59b1e5-4dac-531b-89a2-cd3847f10b4e"))
    assertThat(key.version()).isEqualTo(5)
    assertThat(key.variant()).isEqualTo(2)
  }

  @Test
  fun `GL transaction key is the same for the same transaction`() {
    assertThat(IdempotencyKeySupport.genGLTransactionIdempotencyKey(2345678, 1))
      .isEqualTo(IdempotencyKeySupport.genGLTransactionIdempotencyKey(2345678, 1))
  }

  @Test
  fun `GL transaction key differs by entry sequence`() {
    assertThat(IdempotencyKeySupport.genGLTransactionIdempotencyKey(2345678, 1))
      .isNotEqualTo(IdempotencyKeySupport.genGLTransactionIdempotencyKey(2345678, 2))
  }
}
