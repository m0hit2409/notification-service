package com.example.notifications.delivery;

import com.example.notifications.channel.Channel;
import com.example.notifications.user.AppUserPrincipal;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;

@RestController
@RequestMapping("/api/v1/reports")
@PreAuthorize("hasRole('TENANT_ADMIN')")
@Tag(name = "Delivery Reports", description = "Aggregate delivery status summaries (tenant admin)")
public class DeliveryReportController {

    private final DeliveryReportService deliveryReportService;

    public DeliveryReportController(DeliveryReportService deliveryReportService) {
        this.deliveryReportService = deliveryReportService;
    }

    @GetMapping("/summary")
    public ReportSummary summary(@AuthenticationPrincipal AppUserPrincipal principal,
                                   @RequestParam(required = false) Channel channel,
                                   @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
                                   @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to) {
        return deliveryReportService.summarize(principal.requireTenantId(), new ReportFilter(channel, from, to));
    }
}
