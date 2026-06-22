package com.example.notifications.notification;

import java.util.List;

public record BulkSendResponse(String batchId, List<AcceptedRecipient> accepted, List<RejectedRecipient> rejected) {
}
