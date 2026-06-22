package com.example.notifications.dispatch;

import com.example.notifications.notification.Notification;

import java.time.Instant;
import java.util.List;

// Strategy: how the poller picks the next batch of due jobs - see DECISIONS.md for why
// round-robin-by-tenant is the default instead of strict FIFO or full weighted fair queuing.
public interface JobSelectionStrategy {

    List<Notification> selectDueJobs(Instant now, int batchSize);
}
