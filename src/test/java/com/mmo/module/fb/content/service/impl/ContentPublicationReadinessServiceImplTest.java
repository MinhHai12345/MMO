package com.mmo.module.fb.content.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mmo.module.fb.content.entity.ContentDraftRecordEntity;
import com.mmo.module.fb.content.entity.ContentDraftVersionEntity;
import com.mmo.module.fb.content.repository.ContentDraftRecordRepository;
import com.mmo.module.fb.content.repository.ContentDraftVersionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ContentPublicationReadinessServiceImplTest {

    @Mock private ContentDraftRecordRepository draftRepository;
    @Mock private ContentDraftVersionRepository versionRepository;

    private ContentPublicationReadinessServiceImpl service;
    private ContentDraftRecordEntity draft;

    @BeforeEach
    void setUp() {
        service = new ContentPublicationReadinessServiceImpl(
                draftRepository, versionRepository, new ObjectMapper());
        draft = mock(ContentDraftRecordEntity.class);
        when(draft.getId()).thenReturn(55L);
        when(draft.getEditorialStatus()).thenReturn("APPROVED");
        when(draft.getGenerationStatus()).thenReturn("NEEDS_EDITOR_REVIEW");
        when(draft.getQualityDecision()).thenReturn("NEEDS_EDITOR_REVIEW");
        when(draft.getEvidenceJson()).thenReturn("[\"Home team scored 2 goals\",\"Away team scored 1 goal\"]");
        when(draft.getBlockersJson()).thenReturn("[]");
        when(draftRepository.findById(55L)).thenReturn(Optional.of(draft));
    }

    @Test
    void reportsReadyWhenEveryEvidenceClaimHasCompleteEditorVerifiedSources() {
        when(versionRepository.findByDraftIdOrderByVersionNumberDesc(55L)).thenReturn(List.of(
                version("""
                    {"claimVerifications":[
                      {"claim":"Home team scored 2 goals","verificationStatus":"VERIFIED",
                       "verifiedAt":"2026-12-01T09:00:00Z","changedBy":"editor",
                       "sources":[{"fieldKey":"home_score","datasetKey":"MATCH_EVENT","provider":"SOFA_SCORE",
                                  "sourceUpdatedAt":"2026-12-01T08:55:00Z","fetchedAt":"2026-12-01T09:00:00Z"}]},
                      {"claim":"Away team scored 1 goal","verificationStatus":"VERIFIED",
                       "verifiedAt":"2026-12-01T09:00:00Z","changedBy":"editor",
                       "sources":[{"fieldKey":"away_score","datasetKey":"MATCH_EVENT","provider":"SOFA_SCORE",
                                  "sourceUpdatedAt":"2026-12-01T08:55:00Z","fetchedAt":"2026-12-01T09:00:00Z"}]}
                    ]}
                    """)));

        var report = service.evaluate(55L);

        assertThat(report.ready()).isTrue();
        assertThat(report.evidenceClaimCount()).isEqualTo(2);
        assertThat(report.verifiedClaimCount()).isEqualTo(2);
        assertThat(report.blockers()).isEmpty();
    }

    @Test
    void blocksWhenAnyEvidenceClaimIsNotVerified() {
        when(versionRepository.findByDraftIdOrderByVersionNumberDesc(55L)).thenReturn(List.of(
                version("""
                    {"claimVerifications":[
                      {"claim":"Home team scored 2 goals","verificationStatus":"VERIFIED",
                       "verifiedAt":"2026-12-01T09:00:00Z","changedBy":"editor",
                       "sources":[{"fieldKey":"home_score","datasetKey":"MATCH_EVENT","provider":"SOFA_SCORE",
                                  "sourceUpdatedAt":"2026-12-01T08:55:00Z","fetchedAt":"2026-12-01T09:00:00Z"}]}
                    ]}
                    """)));

        var report = service.evaluate(55L);

        assertThat(report.ready()).isFalse();
        assertThat(report.verifiedClaimCount()).isEqualTo(1);
        assertThat(report.blockers()).anyMatch(issue ->
                issue.code().equals("CLAIM_SOURCE_VERIFICATION_MISSING"));
    }

    @Test
    void blocksWhenSourceTimestampOrEditorConfirmationIsMissing() {
        when(versionRepository.findByDraftIdOrderByVersionNumberDesc(55L)).thenReturn(List.of(
                version("""
                    {"claimVerifications":[
                      {"claim":"Home team scored 2 goals","verificationStatus":"VERIFIED",
                       "verifiedAt":"2026-12-01T09:00:00Z","changedBy":"editor",
                       "sources":[{"fieldKey":"home_score","datasetKey":"MATCH_EVENT","provider":"SOFA_SCORE",
                                  "fetchedAt":"2026-12-01T09:00:00Z"}]},
                      {"claim":"Away team scored 1 goal","verificationStatus":"SOURCE_ATTACHED",
                       "sources":[{"fieldKey":"away_score","datasetKey":"MATCH_EVENT","provider":"SOFA_SCORE",
                                  "sourceUpdatedAt":"2026-12-01T08:55:00Z","fetchedAt":"2026-12-01T09:00:00Z"}]}
                    ]}
                    """)));

        var report = service.evaluate(55L);

        assertThat(report.ready()).isFalse();
        assertThat(report.verifiedClaimCount()).isZero();
        assertThat(report.blockers()).anyMatch(issue ->
                issue.code().equals("CLAIM_SOURCE_VERIFICATION_INCOMPLETE"));
    }

    @Test
    void blocksDraftWithQualityBlockersEvenWhenClaimsAreVerified() {
        when(draft.getBlockersJson()).thenReturn("[\"Missing team identity\"]");
        when(versionRepository.findByDraftIdOrderByVersionNumberDesc(55L)).thenReturn(List.of(
                version("""
                    {"claimVerifications":[
                      {"claim":"Home team scored 2 goals","verificationStatus":"VERIFIED",
                       "verifiedAt":"2026-12-01T09:00:00Z","changedBy":"editor",
                       "sources":[{"fieldKey":"home_score","datasetKey":"MATCH_EVENT","provider":"SOFA_SCORE",
                                  "sourceUpdatedAt":"2026-12-01T08:55:00Z","fetchedAt":"2026-12-01T09:00:00Z"}]},
                      {"claim":"Away team scored 1 goal","verificationStatus":"VERIFIED",
                       "verifiedAt":"2026-12-01T09:00:00Z","changedBy":"editor",
                       "sources":[{"fieldKey":"away_score","datasetKey":"MATCH_EVENT","provider":"SOFA_SCORE",
                                  "sourceUpdatedAt":"2026-12-01T08:55:00Z","fetchedAt":"2026-12-01T09:00:00Z"}]}
                    ]}
                    """)));

        var report = service.evaluate(55L);

        assertThat(report.ready()).isFalse();
        assertThat(report.blockers()).anyMatch(issue -> issue.code().equals("QUALITY_BLOCKERS_PRESENT"));
    }

    private static ContentDraftVersionEntity version(String snapshot) {
        ContentDraftVersionEntity version = new ContentDraftVersionEntity();
        version.setSnapshotJson(snapshot);
        return version;
    }
}
