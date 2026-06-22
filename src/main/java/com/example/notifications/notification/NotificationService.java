package com.example.notifications.notification;

import com.example.notifications.channel.ChannelConfigService;
import com.example.notifications.common.ForbiddenException;
import com.example.notifications.common.NotFoundException;
import com.example.notifications.common.NotificationStatusChangedEvent;
import com.example.notifications.delivery.DeliveryAttemptRepository;
import com.example.notifications.delivery.NotificationStatusEventRepository;
import com.example.notifications.tenant.Tenant;
import com.example.notifications.tenant.TenantService;
import com.example.notifications.tenant.TenantStatus;
import com.example.notifications.template.Template;
import com.example.notifications.template.TemplateRepository;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
public class NotificationService {

    private final NotificationRepository notificationRepository;
    private final TemplateRepository templateRepository;
    private final TenantService tenantService;
    private final ChannelConfigService channelConfigService;
    private final NotificationFactory notificationFactory;
    private final List<NotificationValidator> validators;
    private final DeliveryAttemptRepository deliveryAttemptRepository;
    private final NotificationStatusEventRepository notificationStatusEventRepository;
    private final ApplicationEventPublisher eventPublisher;

    public NotificationService(NotificationRepository notificationRepository, TemplateRepository templateRepository,
                                TenantService tenantService, ChannelConfigService channelConfigService,
                                NotificationFactory notificationFactory, List<NotificationValidator> validators,
                                DeliveryAttemptRepository deliveryAttemptRepository,
                                NotificationStatusEventRepository notificationStatusEventRepository,
                                ApplicationEventPublisher eventPublisher) {
        this.notificationRepository = notificationRepository;
        this.templateRepository = templateRepository;
        this.tenantService = tenantService;
        this.channelConfigService = channelConfigService;
        this.notificationFactory = notificationFactory;
        this.validators = validators;
        this.deliveryAttemptRepository = deliveryAttemptRepository;
        this.notificationStatusEventRepository = notificationStatusEventRepository;
        this.eventPublisher = eventPublisher;
    }

    public Notification send(Long tenantId, SendNotificationRequest request) {
        Template template = loadSendableTemplate(tenantId, request.templateId());

        if (request.idempotencyKey() != null && !request.idempotencyKey().isBlank()) {
            var existing = notificationRepository.findByTenantIdAndIdempotencyKey(tenantId, request.idempotencyKey());
            if (existing.isPresent()) {
                return existing.get();
            }
        }

        runValidators(new NotificationValidationContext(template, request.recipient(), request.variables()));

        Notification notification = notificationFactory.fromSingleRequest(request, template);
        try {
            return notificationRepository.save(notification);
        } catch (DataIntegrityViolationException ex) {
            // Lost a genuine race against a concurrent request carrying the same idempotency
            // key - the unique constraint caught what the earlier existence check couldn't.
            return notificationRepository.findByTenantIdAndIdempotencyKey(tenantId, notification.getIdempotencyKey())
                    .orElseThrow(() -> ex);
        }
    }

    public BulkSendResponse sendBulk(Long tenantId, BulkSendRequest request) {
        Template template = loadSendableTemplate(tenantId, request.templateId());
        String batchId = UUID.randomUUID().toString();

        List<BulkRecipient> accepted = new ArrayList<>();
        List<RejectedRecipient> rejected = new ArrayList<>();
        for (BulkRecipient recipient : request.recipients()) {
            try {
                runValidators(new NotificationValidationContext(template, recipient.recipient(), recipient.variables()));
                accepted.add(recipient);
            } catch (RuntimeException ex) {
                rejected.add(new RejectedRecipient(recipient.recipient(), ex.getMessage()));
            }
        }

        List<Notification> saved = notificationRepository.saveAll(
                notificationFactory.fromBulkRequest(template, batchId, accepted));

        List<AcceptedRecipient> acceptedResponses = saved.stream()
                .map(n -> new AcceptedRecipient(n.getRecipient(), n.getId()))
                .toList();
        return new BulkSendResponse(batchId, acceptedResponses, rejected);
    }

    public Notification cancel(Long tenantId, Long id) {
        Notification notification = notificationRepository.findByIdAndTenantId(id, tenantId)
                .orElseThrow(() -> NotFoundException.of("Notification", id));
        notification.transitionTo(NotificationStatus.CANCELLED, "cancelled by tenant admin");
        Notification saved = notificationRepository.save(notification);
        publishPendingEvent(saved);
        return saved;
    }

    public Page<Notification> list(Long tenantId, NotificationFilter filter, Pageable pageable) {
        Specification<Notification> spec = Specification.allOf(
                NotificationSpecifications.tenantId(tenantId),
                NotificationSpecifications.status(filter.status()),
                NotificationSpecifications.channel(filter.channel()),
                NotificationSpecifications.createdAfter(filter.from()),
                NotificationSpecifications.createdBefore(filter.to()));
        return notificationRepository.findAll(spec, pageable);
    }

    public NotificationDetail getDetail(Long tenantId, Long id) {
        Notification n = notificationRepository.findByIdAndTenantId(id, tenantId)
                .orElseThrow(() -> NotFoundException.of("Notification", id));
        List<AttemptSummary> attempts = deliveryAttemptRepository.findByNotificationIdOrderByAttemptNumberAsc(id)
                .stream()
                .map(a -> new AttemptSummary(a.getAttemptNumber(), a.getStatus(), a.getErrorMessage(),
                        a.getStartedAt(), a.getCompletedAt()))
                .toList();
        List<StatusEventSummary> events = notificationStatusEventRepository.findByNotificationIdOrderByOccurredAtAsc(id)
                .stream()
                .map(e -> new StatusEventSummary(e.getFromStatus(), e.getToStatus(), e.getOccurredAt(), e.getReason()))
                .toList();
        return new NotificationDetail(n.getId(), n.getTenantId(), n.getTemplateId(), n.getChannel(), n.getRecipient(),
                n.getStatus(), n.getScheduledAt(), n.getAttemptCount(), n.getMaxAttempts(), n.getCreatedAt(),
                attempts, events);
    }

    private void publishPendingEvent(Notification notification) {
        NotificationStatusChangedEvent event = notification.consumePendingEvent();
        if (event != null) {
            eventPublisher.publishEvent(event);
        }
    }

    private Template loadSendableTemplate(Long tenantId, Long templateId) {
        Tenant tenant = tenantService.get(tenantId);
        if (tenant.getStatus() != TenantStatus.ACTIVE) {
            throw new ForbiddenException("Tenant is suspended: " + tenantId);
        }
        Template template = templateRepository.findByIdAndTenantId(templateId, tenantId)
                .filter(Template::isActive)
                .orElseThrow(() -> NotFoundException.of("Template", templateId));
        if (!channelConfigService.isEnabled(tenantId, template.getChannel())) {
            throw new ForbiddenException("Channel disabled for tenant: " + template.getChannel());
        }
        return template;
    }

    private void runValidators(NotificationValidationContext context) {
        for (NotificationValidator validator : validators) {
            validator.validate(context);
        }
    }
}
