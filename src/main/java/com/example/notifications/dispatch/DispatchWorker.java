package com.example.notifications.dispatch;

import com.example.notifications.channel.ChannelSenderRegistry;
import com.example.notifications.channel.FailureType;
import com.example.notifications.channel.SendContext;
import com.example.notifications.channel.SendOutcome;
import com.example.notifications.common.NotFoundException;
import com.example.notifications.common.NotificationStatusChangedEvent;
import com.example.notifications.delivery.AttemptStatus;
import com.example.notifications.delivery.DeliveryAttempt;
import com.example.notifications.delivery.DeliveryAttemptRepository;
import com.example.notifications.notification.Notification;
import com.example.notifications.notification.NotificationRepository;
import com.example.notifications.notification.NotificationStatus;
import com.example.notifications.template.MissingVariableException;
import com.example.notifications.template.RenderedContent;
import com.example.notifications.template.Template;
import com.example.notifications.template.TemplateRenderer;
import com.example.notifications.template.TemplateRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

@Component
public class DispatchWorker {

    private static final Logger log = LoggerFactory.getLogger(DispatchWorker.class);

    private final NotificationRepository notificationRepository;
    private final TemplateRepository templateRepository;
    private final TemplateRenderer templateRenderer;
    private final ChannelSenderRegistry channelSenderRegistry;
    private final DeliveryAttemptRepository deliveryAttemptRepository;
    private final RetryDecision retryDecision;
    private final BackoffStrategy backoffStrategy;
    private final ApplicationEventPublisher eventPublisher;

    public DispatchWorker(NotificationRepository notificationRepository, TemplateRepository templateRepository,
                           TemplateRenderer templateRenderer, ChannelSenderRegistry channelSenderRegistry,
                           DeliveryAttemptRepository deliveryAttemptRepository, RetryDecision retryDecision,
                           BackoffStrategy backoffStrategy, ApplicationEventPublisher eventPublisher) {
        this.notificationRepository = notificationRepository;
        this.templateRepository = templateRepository;
        this.templateRenderer = templateRenderer;
        this.channelSenderRegistry = channelSenderRegistry;
        this.deliveryAttemptRepository = deliveryAttemptRepository;
        this.retryDecision = retryDecision;
        this.backoffStrategy = backoffStrategy;
        this.eventPublisher = eventPublisher;
    }

    @Transactional
    public void process(Long notificationId) {
        Instant startedAt = Instant.now();
        Notification notification = notificationRepository.findById(notificationId)
                .orElseThrow(() -> NotFoundException.of("Notification", notificationId));
        Template template = templateRepository.findById(notification.getTemplateId())
                .orElseThrow(() -> NotFoundException.of("Template", notification.getTemplateId()));

        SendOutcome outcome = attemptSend(notification, template);

        notification.recordAttempt();
        deliveryAttemptRepository.save(new DeliveryAttempt(notification.getId(), notification.getAttemptCount(),
                toAttemptStatus(outcome), outcome.errorMessage(), startedAt));

        NotificationStatus next = retryDecision.nextStatus(notification, outcome);
        notification.transitionTo(next, outcome.errorMessage());
        if (next == NotificationStatus.RETRY_SCHEDULED) {
            notification.scheduleRetryAt(Instant.now().plus(backoffStrategy.nextDelay(notification.getAttemptCount())));
        }
        notificationRepository.save(notification);

        NotificationStatusChangedEvent event = notification.consumePendingEvent();
        if (event != null) {
            eventPublisher.publishEvent(event);
        }
        log.debug("Notification {} attempt {} -> {}", notification.getId(), notification.getAttemptCount(), next);
    }

    private SendOutcome attemptSend(Notification notification, Template template) {
        try {
            RenderedContent content = templateRenderer.render(template, notification.getVariables());
            SendContext context = new SendContext(notification.getRecipient(), content.subject(), content.body());
            return channelSenderRegistry.resolve(notification.getChannel()).send(context);
        } catch (MissingVariableException ex) {
            // Defensive only - send-time validation should have already caught this
            return SendOutcome.permanentFailure("Template render failed: " + ex.getMessage());
        }
    }

    private static AttemptStatus toAttemptStatus(SendOutcome outcome) {
        if (outcome.success()) {
            return AttemptStatus.SUCCESS;
        }
        return outcome.failureType() == FailureType.PERMANENT
                ? AttemptStatus.PERMANENT_FAILURE
                : AttemptStatus.TRANSIENT_FAILURE;
    }
}
