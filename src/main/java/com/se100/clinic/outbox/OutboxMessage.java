package com.se100.clinic.outbox;

import com.se100.clinic.outbox.enums.OutboxStatus;
import com.se100.clinic.shared.BaseAuditEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * One message waiting to be published to RabbitMQ. It is written in the same transaction as the
 * business change, so the message exists if and only if that change was committed.
 */
@Entity
@Table(
    name = "outbox_messages",
    indexes =
        @Index(
            name = "idx_outbox_messages_status_next_attempt",
            columnList = "status, next_attempt_at"))
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class OutboxMessage extends BaseAuditEntity {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(name = "exchange", nullable = false, length = 200)
  private String exchange;

  @Column(name = "routing_key", nullable = false, length = 200)
  private String routingKey;

  /** The message body exactly as it goes on the wire (JSON). */
  @JdbcTypeCode(SqlTypes.JSON)
  @Column(name = "payload", nullable = false, columnDefinition = "jsonb")
  private String payload;

  @Enumerated(EnumType.STRING)
  @Column(name = "status", nullable = false)
  @ColumnDefault("'PENDING'")
  private OutboxStatus status = OutboxStatus.PENDING;

  @Column(name = "attempt_count", nullable = false)
  @ColumnDefault("0")
  private int attemptCount;

  @Column(name = "next_attempt_at", nullable = false, columnDefinition = "timestamptz")
  private Instant nextAttemptAt;

  /** Only the exception type: broker messages can repeat what was in the payload. */
  @Column(name = "last_error", columnDefinition = "text")
  private String lastError;

  @Column(name = "sent_at", columnDefinition = "timestamptz")
  private Instant sentAt;
}
