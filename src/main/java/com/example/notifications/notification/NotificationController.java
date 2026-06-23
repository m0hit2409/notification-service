package com.example.notifications.notification;

import com.example.notifications.channel.Channel;
import com.example.notifications.user.AppUserPrincipal;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;

@RestController
@RequestMapping("/api/v1/notifications")
@PreAuthorize("hasRole('TENANT_ADMIN')")
@Tag(name = "Notifications", description = "Send, list, cancel, and inspect notifications (tenant admin)")
public class NotificationController {

    private final NotificationService notificationService;

    public NotificationController(NotificationService notificationService) {
        this.notificationService = notificationService;
    }

    @PostMapping
    public ResponseEntity<NotificationResponse> send(@AuthenticationPrincipal AppUserPrincipal principal,
                                                        @Valid @RequestBody SendNotificationRequest request) {
        Notification notification = notificationService.send(principal.requireTenantId(), request);
        return ResponseEntity.status(HttpStatus.CREATED).body(NotificationResponse.from(notification));
    }

    @PostMapping("/bulk")
    public ResponseEntity<BulkSendResponse> sendBulk(@AuthenticationPrincipal AppUserPrincipal principal,
                                                        @Valid @RequestBody BulkSendRequest request) {
        BulkSendResponse response = notificationService.sendBulk(principal.requireTenantId(), request);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @PostMapping("/{id}/cancel")
    public NotificationResponse cancel(@AuthenticationPrincipal AppUserPrincipal principal, @PathVariable Long id) {
        return NotificationResponse.from(notificationService.cancel(principal.requireTenantId(), id));
    }

    @GetMapping
    public Page<NotificationResponse> list(@AuthenticationPrincipal AppUserPrincipal principal,
                                             @RequestParam(required = false) NotificationStatus status,
                                             @RequestParam(required = false) Channel channel,
                                             @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
                                             @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
                                             Pageable pageable) {
        NotificationFilter filter = new NotificationFilter(status, channel, from, to);
        return notificationService.list(principal.requireTenantId(), filter, pageable).map(NotificationResponse::from);
    }

    @GetMapping("/{id}")
    public NotificationDetail get(@AuthenticationPrincipal AppUserPrincipal principal, @PathVariable Long id) {
        return notificationService.getDetail(principal.requireTenantId(), id);
    }
}
