package uk.gov.justice.digital.hmpps.prisonerfromnomismigration.persistence.repository

import com.fasterxml.jackson.annotation.JsonIgnore
import org.springframework.beans.factory.annotation.Value
import org.springframework.data.annotation.Id
import org.springframework.data.annotation.Transient
import org.springframework.data.domain.Persistable

/**
 * This table is a cache which serves to limit unnecessary duplicate calls to the DPS staff sync api
 * when several NOMIS events are raised for the same staff member at the same time
 */
data class StaffIdBuffer(
  @Id
  val staffId: Long,
  @Transient
  @Value("false")
  @JsonIgnore
  val new: Boolean = true,
) : Persistable<Long> {

  override fun equals(other: Any?): Boolean {
    if (this === other) return true
    if (other !is StaffIdBuffer) return false

    if (staffId != other.staffId) return false

    return true
  }

  override fun hashCode(): Int = staffId.hashCode()

  override fun isNew(): Boolean = new

  override fun getId(): Long = staffId
}
