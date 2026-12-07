package com.mmo.module.fb.content.service.impl;

import com.mmo.module.fb.content.api.ContentPublicationReadinessService;
import com.mmo.module.fb.content.api.ContentPublicationReadinessService.PublicationReadiness;
import com.mmo.module.fb.content.entity.ContentDraftRecordEntity;
import com.mmo.module.fb.content.repository.ContentDraftRecordRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ApprovedContentReaderImplTest {

    @Mock private ContentDraftRecordRepository draftRepository;
    @Mock private ContentPublicationReadinessService readinessService;

    @InjectMocks private ApprovedContentReaderImpl reader;

    @Test
    void rejectsApprovedDraftWhenPublicationReadinessGateHasBlockers() {
        ContentDraftRecordEntity draft = mock(ContentDraftRecordEntity.class);
        when(draft.getId()).thenReturn(10L);
        when(draft.getEditorialStatus()).thenReturn("APPROVED");
        when(draftRepository.findById(10L)).thenReturn(Optional.of(draft));
        when(readinessService.evaluate(10L)).thenReturn(new PublicationReadiness(
                10L, false, "APPROVED", "NEEDS_EDITOR_REVIEW", "NEEDS_EDITOR_REVIEW",
                1, 0, Instant.now(), List.of(), List.of(
                new ContentPublicationReadinessService.ReadinessIssue(
                        "CLAIM_SOURCE_VERIFICATION_MISSING", "A claim is not verified.")), List.of()));

        assertThatThrownBy(() -> reader.requireApproved(10L))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("Publication readiness gate rejected");
        verify(readinessService).evaluate(10L);
    }
}
