package com.mmo.module.fb.publish.service.impl;

import com.mmo.module.fb.publish.domain.PublicationPlatform;
import com.mmo.module.fb.publish.domain.PublicationStateMachine;
import com.mmo.module.fb.publish.entity.ContentPublicationEntity;
import com.mmo.module.fb.publish.repository.ContentPublicationRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Pageable;
import java.time.Instant;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PublicationOperationsMonitoringServiceImplTest {
    @Mock private ContentPublicationRepository publicationRepository;
    @InjectMocks private PublicationOperationsMonitoringServiceImpl monitoringService;

    @Test
    void summaryIncludesEveryStateAndAggregatesAttentionCounts() {
        when(publicationRepository.countByState(any())).thenAnswer(invocation ->
                invocation.getArgument(0) == PublicationStateMachine.State.FAILED ? 2L
                        : invocation.getArgument(0) == PublicationStateMachine.State.DELIVERY_UNKNOWN ? 1L : 0L);
        var summary = monitoringService.getSummary();
        assertThat(summary.total()).isEqualTo(3);
        assertThat(summary.failed()).isEqualTo(2);
        assertThat(summary.deliveryUnknown()).isEqualTo(1);
        assertThat(summary.publishing()).isZero();
        assertThat(summary.countsByState()).containsEntry(PublicationStateMachine.State.FAILED, 2L);
    }

    @Test
    void attentionItemsAreSortedByLatestAttemptAndRespectLimit() {
        ContentPublicationEntity older = publication(1L, PublicationStateMachine.State.FAILED,
                Instant.parse("2026-12-01T10:00:00Z"));
        ContentPublicationEntity newer = publication(2L, PublicationStateMachine.State.DELIVERY_UNKNOWN,
                Instant.parse("2026-12-02T10:00:00Z"));
        when(publicationRepository.findByStateOrderByCreatedAtSnapshotDesc(
                eq(PublicationStateMachine.State.FAILED), any(Pageable.class))).thenReturn(List.of(older));
        when(publicationRepository.findByStateOrderByCreatedAtSnapshotDesc(
                eq(PublicationStateMachine.State.DELIVERY_UNKNOWN), any(Pageable.class))).thenReturn(List.of(newer));
        when(publicationRepository.findByStateOrderByCreatedAtSnapshotDesc(
                eq(PublicationStateMachine.State.PUBLISHING), any(Pageable.class))).thenReturn(List.of());
        var result = monitoringService.getAttentionItems(1);
        assertThat(result).hasSize(1);
        assertThat(result.get(0).publicationId()).isEqualTo(2L);
    }

    private static ContentPublicationEntity publication(Long id, PublicationStateMachine.State state, Instant lastAttemptAt) {
        ContentPublicationEntity publication = new ContentPublicationEntity();
        publication.setId(id);
        publication.setDraftId(100L + id);
        publication.setPlatform(PublicationPlatform.TELEGRAM);
        publication.setState(state);
        publication.setTitle("Publication " + id);
        publication.setAttemptCount(1);
        publication.setLastAttemptAt(lastAttemptAt);
        publication.setUpdatedAtSnapshot(lastAttemptAt);
        return publication;
    }
}
