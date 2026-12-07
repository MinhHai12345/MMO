package com.mmo.module.fb.content.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mmo.module.fb.content.entity.ContentDraftRecordEntity;
import com.mmo.module.fb.content.entity.ContentDraftVersionEntity;
import com.mmo.module.fb.content.provenance.ContentClaimSourceVerificationService.ClaimSourceCommand;
import com.mmo.module.fb.content.provenance.ContentClaimSourceVerificationService.VerificationCommand;
import com.mmo.module.fb.content.repository.ContentDraftRecordRepository;
import com.mmo.module.fb.content.repository.ContentDraftVersionRepository;
import com.mmo.module.fb.domain.match.entity.MatchFieldProvenance;
import com.mmo.module.fb.domain.match.enums.MatchProvider;
import com.mmo.module.fb.domain.match.repository.MatchFieldProvenanceRepository;
import com.mmo.module.fb.content.service.ContentDraftService.DraftFormat;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ContentClaimSourceVerificationServiceImplTest {

    @Mock private ContentDraftRecordRepository draftRepository;
    @Mock private ContentDraftVersionRepository versionRepository;
    @Mock private MatchFieldProvenanceRepository provenanceRepository;

    private ContentClaimSourceVerificationServiceImpl service;
    private ContentDraftRecordEntity draft;

    @BeforeEach
    void setUp() {
        service = new ContentClaimSourceVerificationServiceImpl(
                draftRepository, versionRepository, provenanceRepository, new ObjectMapper().findAndRegisterModules());
        draft = mock(ContentDraftRecordEntity.class);
        when(draft.getId()).thenReturn(100L);
        when(draft.getMatchId()).thenReturn(42L);
        when(draft.getEvidenceJson()).thenReturn("[\"Home FC scored 2 goals\"]");
        when(draft.getEditorialStatus()).thenReturn("PENDING_REVIEW");
        when(draft.getFormat()).thenReturn(DraftFormat.PRE_MATCH);
        when(draft.getTitle()).thenReturn("Match preview");
        when(draft.getVersionNumber()).thenReturn(1);
        when(draftRepository.findById(100L)).thenReturn(Optional.of(draft));
        when(versionRepository.findByDraftIdOrderByVersionNumberDesc(100L)).thenReturn(List.of());
        when(draftRepository.save(any(ContentDraftRecordEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void persistsEditorConfirmedClaimWithExactMatchFieldSource() {
        Instant observedAt = Instant.parse("2026-12-01T09:00:00Z");
        Instant fetchedAt = Instant.parse("2026-12-01T09:05:00Z");
        MatchFieldProvenance source = new MatchFieldProvenance();
        source.setFieldKey("home_score");
        source.setDatasetKey("MATCH_EVENT");
        source.setProvider(MatchProvider.SOFA_SCORE);
        source.setSourceUpdatedAt(observedAt);
        source.setFetchedAt(fetchedAt);
        when(provenanceRepository.findAllByMatchId(42L)).thenReturn(List.of(source));

        var result = service.verify(100L, new VerificationCommand("editor-1", List.of(
                new ClaimSourceCommand("Home FC scored 2 goals", List.of("home_score"), true, "Checked against match record"))));

        assertThat(result).hasSize(1);
        assertThat(result.get(0).verificationStatus()).isEqualTo("VERIFIED");
        assertThat(result.get(0).sources()).containsExactly(
                new com.mmo.module.fb.content.provenance.ContentClaimSourceVerificationService.SourceReference(
                        "home_score", "MATCH_EVENT", "SOFA_SCORE", observedAt, fetchedAt));

        ArgumentCaptor<ContentDraftVersionEntity> versionCaptor =
                ArgumentCaptor.forClass(ContentDraftVersionEntity.class);
        verify(versionRepository).save(versionCaptor.capture());
        assertThat(versionCaptor.getValue().getChangeType()).isEqualTo("CLAIM_SOURCE_REVIEW");
        assertThat(versionCaptor.getValue().getSnapshotJson()).contains("\"verificationStatus\":\"VERIFIED\"");
    }

    @Test
    void rejectsSourceFieldThatDoesNotBelongToTheDraftMatch() {
        when(provenanceRepository.findAllByMatchId(42L)).thenReturn(List.of());

        assertThatThrownBy(() -> service.verify(100L, new VerificationCommand("editor-1", List.of(
                new ClaimSourceCommand("Home FC scored 2 goals", List.of("away_score"), true, null)))))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("Source field is not available");
        verify(versionRepository, never()).save(any());
    }

    @Test
    void refusesToVerifyWhenSourceObservationTimestampIsMissing() {
        MatchFieldProvenance source = new MatchFieldProvenance();
        source.setFieldKey("home_score");
        source.setDatasetKey("MATCH_EVENT");
        source.setProvider(MatchProvider.SOFA_SCORE);
        source.setFetchedAt(Instant.parse("2026-12-01T09:05:00Z"));
        when(provenanceRepository.findAllByMatchId(42L)).thenReturn(List.of(source));

        assertThatThrownBy(() -> service.verify(100L, new VerificationCommand("editor-1", List.of(
                new ClaimSourceCommand("Home FC scored 2 goals", List.of("home_score"), true, null)))))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("source timestamp is missing");
        verify(versionRepository, never()).save(any());
    }
}
