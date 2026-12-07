package com.mmo.module.fb.publish.service.impl;

import com.mmo.module.fb.publish.domain.PublicationStateMachine;
import com.mmo.module.fb.publish.entity.ContentPublicationEntity;
import com.mmo.module.fb.publish.repository.ContentPublicationRepository;
import com.mmo.module.fb.publish.service.PublicationOperationsMonitoringService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class PublicationOperationsMonitoringServiceImpl implements PublicationOperationsMonitoringService {
    private static final List<PublicationStateMachine.State> ATTENTION_STATES = List.of(
            PublicationStateMachine.State.FAILED,
            PublicationStateMachine.State.DELIVERY_UNKNOWN,
            PublicationStateMachine.State.PUBLISHING);
    private static final int MAX_LIMIT = 100;
    private final ContentPublicationRepository publicationRepository;

    @Override
    @Transactional(readOnly = true)
    public OperationsSummary getSummary() {
        Map<PublicationStateMachine.State, Long> counts = new EnumMap<>(PublicationStateMachine.State.class);
        long total = 0;
        for (PublicationStateMachine.State state : PublicationStateMachine.State.values()) {
            long count = publicationRepository.countByState(state);
            counts.put(state, count);
            total += count;
        }
        return new OperationsSummary(total, counts,
                counts.getOrDefault(PublicationStateMachine.State.FAILED, 0L),
                counts.getOrDefault(PublicationStateMachine.State.DELIVERY_UNKNOWN, 0L),
                counts.getOrDefault(PublicationStateMachine.State.PUBLISHING, 0L), Instant.now());
    }

    @Override
    @Transactional(readOnly = true)
    public List<AttentionItem> getAttentionItems(int limit) {
        int normalizedLimit = limit <= 0 ? 20 : Math.min(limit, MAX_LIMIT);
        PageRequest page = PageRequest.of(0, normalizedLimit);
        List<ContentPublicationEntity> publications = new ArrayList<>();
        for (PublicationStateMachine.State state : ATTENTION_STATES) {
            publications.addAll(publicationRepository.findByStateOrderByCreatedAtSnapshotDesc(state, page));
        }
        return publications.stream()
                .sorted(Comparator.comparing(ContentPublicationEntity::getLastAttemptAt,
                        Comparator.nullsLast(Comparator.reverseOrder())))
                .limit(normalizedLimit)
                .map(PublicationOperationsMonitoringServiceImpl::toAttentionItem)
                .toList();
    }

    private static AttentionItem toAttentionItem(ContentPublicationEntity publication) {
        return new AttentionItem(publication.getId(), publication.getDraftId(), publication.getPlatform().name(),
                publication.getState(), publication.getTitle(), publication.getAttemptCount(),
                publication.getLastAttemptStatus(), publication.getLastAttemptMessage(),
                publication.getLastAttemptAt(), publication.getScheduledAt(), publication.getUpdatedAtSnapshot());
    }
}
