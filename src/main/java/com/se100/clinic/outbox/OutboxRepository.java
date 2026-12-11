package com.se100.clinic.outbox;

import com.se100.clinic.outbox.enums.OutboxStatus;
import java.time.Instant;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OutboxRepository extends JpaRepository<OutboxMessage, Long> {

  long countByStatus(OutboxStatus status);

  @Query(
      value =
          "select * "
              + "from outbox_messages o "
              + "where status = 'PENDING' "
              + "and next_attempt_at <= :now "
              + "order by next_attempt_at ,id "
              + "limit :limit "
              + "for update skip locked ",
      nativeQuery = true)
  List<OutboxMessage> findOutboxMessageToProcess(@Param("now") Instant now, int limit);

  @Modifying(clearAutomatically = true)
  @Query(
      "update OutboxMessage o "
          + "set o.nextAttemptAt = :nextAttemptAt, o.attemptCount = o.attemptCount + 1 "
          + "where o.id in :ids")
  int markNextAttemptAt(
      @Param("nextAttemptAt") Instant nextAttemptAt, @Param("ids") List<Long> ids);

  /** Moves the next try without counting one: the claim has already counted this try. */
  @Modifying(clearAutomatically = true)
  @Query(
      "update OutboxMessage o "
          + "set o.nextAttemptAt = :nextAttemptAt "
          + "where o.id = :id and o.status = OutboxStatus.PENDING")
  int reschedule(@Param("id") Long id, @Param("nextAttemptAt") Instant nextAttemptAt);

  @Modifying(clearAutomatically = true)
  @Query(
      "update OutboxMessage o "
          + "set o.status = OutboxStatus.SENT, o.sentAt = :now "
          + "where o.id = :id and o.status = OutboxStatus.PENDING")
  int markSent(@Param("id") Long id, @Param("now") Instant now);

  @Modifying(clearAutomatically = true)
  @Query(
      "update OutboxMessage o "
          + "set o.status = OutboxStatus.FAILED, o.lastError = :errorMessage "
          + "where o.id = :id and o.status = OutboxStatus.PENDING")
  int markFailed(@Param("id") Long id, @Param("errorMessage") String errorMessage);
}
