package com.example.notifications.notification;

import com.example.notifications.channel.ChannelConfigService;
import com.example.notifications.common.ForbiddenException;
import com.example.notifications.common.NotFoundException;
import com.example.notifications.tenant.Tenant;
import com.example.notifications.tenant.TenantService;
import com.example.notifications.tenant.TenantStatus;
import com.example.notifications.template.Template;
import com.example.notifications.template.TemplateRepository;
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

    public NotificationService(NotificationRepository notificationRepository, TemplateRepository templateRepository,
                                TenantService tenantService, ChannelConfigService channelConfigService,
                                NotificationFactory notificationFactory, List<NotificationValidator> validators) {
        this.notificationRepository = notificationRepository;
        this.templateRepository = templateRepository;
        this.tenantService = tenantService;
        this.channelConfigService = channelConfigService;
        this.notificationFactory = notificationFactory;
        this.validators = validators;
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
        return notificationRepository.save(notification);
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
