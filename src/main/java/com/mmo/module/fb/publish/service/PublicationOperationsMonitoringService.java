package com.mmo.module.fb.publish.service;

import com.mmo.module.fb.publish.domain.PublicationStateMachine;
import java.time.Instant;
import java.util.List;
import java.util.Map;

public interface PublicationOperationsMonitoringService {
    OperationsSummary getSummary();
    List<AttentionItem> getAttentionItems(int limit);

    record OperationsSummary(long total, Map<PublicationStateMachine.State, Long> countsByState,
                             long failed, long deliveryUnknown, long publishing, Instant evaluatedAt) {
        public OperationsSummary { countsByState = Map.copyOf(countsByState); }
    }

    record AttentionItem(Long publicationId, Long draftId, String platform,
                         PublicationStateMachine.State state, String title, int attemptCount,
                         String lastAttemptStatus, String lastAttemptMessage, Instant lastAttemptAt,
                         Instant scheduledAt, Instant updatedAt) {}
}
