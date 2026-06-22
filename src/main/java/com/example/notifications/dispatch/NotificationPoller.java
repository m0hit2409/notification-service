package com.example.notifications.dispatch;

import com.example.notifications.notification.Notification;
import com.example.notifications.notification.NotificationRepository;
import com.example.notifications.notification.NotificationStatus;
import com.example.notifications.ratelimit.RateLimiter;
import com.example.notifications.ratelimit.TenantChannelKey;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.concurrent.Executor;

@Component
public class NotificationPoller {

    private static final Logger log = LoggerFactory.getLogger(NotificationPoller.class);

    private final JobSelectionStrategy jobSelectionStrategy;
    private final RateLimiter rateLimiter;
    private final NotificationRepository notificationRepository;
    private final DispatchWorker dispatchWorker;
    private final Executor dispatchExecutor;

    @Value("${dispatch.batch-size}")
    private int batchSize;

    public NotificationPoller(JobSelectionStrategy jobSelectionStrategy, RateLimiter rateLimiter,
                               NotificationRepository notificationRepository, DispatchWorker dispatchWorker,
                               @Qualifier("dispatchExecutor") Executor dispatchExecutor) {
        this.jobSelectionStrategy = jobSelectionStrategy;
        this.rateLimiter = rateLimiter;
        this.notificationRepository = notificationRepository;
        this.dispatchWorker = dispatchWorker;
        this.dispatchExecutor = dispatchExecutor;
    }

    @Scheduled(fixedDelayString = "${dispatch.poll-interval-ms}")
    public void poll() {
        Instant now = Instant.now();
        for (Notification candidate : jobSelectionStrategy.selectDueJobs(now, batchSize)) {
            TenantChannelKey key = new TenantChannelKey(candidate.getTenantId(), candidate.getChannel());
            if (!rateLimiter.tryAcquire(key)) {
                continue; // throttled - stays due, picked up again next cycle, doesn't block others
            }
            int claimed = notificationRepository.claim(candidate.getId(), candidate.getVersion(), NotificationStatus.IN_PROGRESS, now);
            if (claimed == 1) {
                Long id = candidate.getId();
                dispatchExecutor.execute(() -> dispatchWorker.process(id));
            } else {
                log.debug("Lost claim race for notification {}, skipping this cycle", candidate.getId());
            }
        }
    }
}
