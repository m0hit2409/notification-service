package com.example.notifications.notification;

import com.example.notifications.channel.Channel;
import com.example.notifications.common.NotificationStatusChangedEvent;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import jakarta.persistence.UniqueConstraint;
import jakarta.persistence.Version;
import org.springframework.data.domain.AbstractAggregateRoot;

import java.time.Instant;
import java.util.Map;

@Entity
@Table(name = "notification", uniqueConstraints = @UniqueConstraint(columnNames = {"tenant_id", "idempotency_key"}))
public class Notification extends AbstractAggregateRoot<Notification> {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false)
    private Long tenantId;

    @Column(name = "template_id", nullable = false)
    private Long templateId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Channel channel;

    @Column(nullable = false, length = 500)
    private String recipient;

    @Lob
    @Convert(converter = VariablesMapConverter.class)
    @Column(name = "variables_json")
    private Map<String, String> variables;

    @Column(name = "idempotency_key", nullable = false, length = 100)
    private String idempotencyKey;

    @Column(name = "batch_id", length = 100)
    private String batchId;

    @Column(name = "scheduled_at")
    private Instant scheduledAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private NotificationStatus status = NotificationStatus.PENDING;

    @Column(name = "attempt_count", nullable = false)
    private int attemptCount = 0;

    @Column(name = "max_attempts", nullable = false)
    private int maxAttempts;

    @Column(name = "next_attempt_at", nullable = false)
    private Instant nextAttemptAt;

    @Version
    private long version;

    @Column(nullable = false)
    private Instant createdAt = Instant.now();

    @Column(nullable = false)
    private Instant updatedAt = Instant.now();

    // Mirror of the event registered with AbstractAggregateRoot in transitionTo(). The normal
    // persist path needs nothing here - Spring Data auto-publishes registered events on save().
    // This reference exists only for JobClaimer, which claims via a bulk CAS UPDATE and never
    // save()s this instance, so it has to publish the audit event explicitly.
    @Transient
    private NotificationStatusChangedEvent pendingEvent;

    protected Notification() {
    }

    public Notification(Long tenantId, Long templateId, Channel channel, String recipient,
                         Map<String, String> variables, String idempotencyKey, String batchId,
                         Instant scheduledAt, Instant nextAttemptAt, int maxAttempts) {
        this.tenantId = tenantId;
        this.templateId = templateId;
        this.channel = channel;
        this.recipient = recipient;
        this.variables = variables;
        this.idempotencyKey = idempotencyKey;
        this.batchId = batchId;
        this.scheduledAt = scheduledAt;
        this.nextAttemptAt = nextAttemptAt;
        this.maxAttempts = maxAttempts;
    }

    public void transitionTo(NotificationStatus next, String reason) {
        if (!this.status.canTransitionTo(next)) {
            throw new IllegalStateTransitionException(this.status, next);
        }
        NotificationStatus previous = this.status;
        this.status = next;
        this.updatedAt = Instant.now();
        // registerEvent() => Spring Data publishes this on repository.save() via @DomainEvents,
        // so the common persist path can't forget to emit the audit row. The returned reference
        // is retained only for JobClaimer's no-save() claim path (see field comment above).
        this.pendingEvent = registerEvent(new NotificationStatusChangedEvent(this.id, previous, next, reason));
    }

    public NotificationStatusChangedEvent consumePendingEvent() {
        NotificationStatusChangedEvent event = this.pendingEvent;
        this.pendingEvent = null;
        return event;
    }

    public boolean isDue(Instant now) {
        return !nextAttemptAt.isAfter(now);
    }

    public void recordAttempt() {
        this.attemptCount++;
    }

    public void scheduleRetryAt(Instant when) {
        this.nextAttemptAt = when;
    }

    public Long getId() {
        return id;
    }

    public Long getTenantId() {
        return tenantId;
    }

    public Long getTemplateId() {
        return templateId;
    }

    public Channel getChannel() {
        return channel;
    }

    public String getRecipient() {
        return recipient;
    }

    public Map<String, String> getVariables() {
        return variables;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public String getBatchId() {
        return batchId;
    }

    public Instant getScheduledAt() {
        return scheduledAt;
    }

    public NotificationStatus getStatus() {
        return status;
    }

    public int getAttemptCount() {
        return attemptCount;
    }

    public int getMaxAttempts() {
        return maxAttempts;
    }

    public Instant getNextAttemptAt() {
        return nextAttemptAt;
    }

    public long getVersion() {
        return version;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
