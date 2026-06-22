package com.example.notifications.notification;

import com.example.notifications.user.AppUserPrincipal;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/notifications")
@PreAuthorize("hasRole('TENANT_ADMIN')")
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
}
