package com.mmo.module.fb.content.production.impl;

import com.mmo.module.fb.content.service.ContentDraftService.DraftFormat;
import com.mmo.module.fb.content.service.SocialContentPackageService;
import com.mmo.module.fb.content.service.SocialContentPackageService.SocialContentPackage;
import com.mmo.module.fb.domain.match.entity.MatchFieldProvenance;
import com.mmo.module.fb.domain.match.enums.MatchProvider;
import com.mmo.module.fb.domain.match.repository.MatchFieldProvenanceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ContentProductionPlanServiceImplTest {

    @Mock
    private SocialContentPackageService packageService;

    @Mock
    private MatchFieldProvenanceRepository provenanceRepository;

    private ContentProductionPlanServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new ContentProductionPlanServiceImpl(packageService, provenanceRepository);
        when(packageService.generate(42L, DraftFormat.PRE_MATCH)).thenReturn(contentPackage());
    }

    @Test
    void includesPersistedMatchFieldLineageWithoutClaimingItVerifiesClaims() {
        Instant fetchedAt = Instant.parse("2026-12-01T10:00:00Z");
        Instant sourceUpdatedAt = Instant.parse("2026-12-01T09:55:00Z");
        MatchFieldProvenance provenance = new MatchFieldProvenance();
        provenance.setFieldKey("home_score");
        provenance.setDatasetKey("MATCH_EVENT");
        provenance.setProvider(MatchProvider.SOFA_SCORE);
        provenance.setFetchedAt(fetchedAt);
        provenance.setSourceUpdatedAt(sourceUpdatedAt);
        when(provenanceRepository.findAllByMatchId(42L)).thenReturn(List.of(provenance));

        var result = service.create(42L, DraftFormat.PRE_MATCH);

        assertThat(result.sourceReferences()).hasSize(1);
        assertThat(result.sourceReferences().getFirst().fieldKey()).isEqualTo("home_score");
        assertThat(result.sourceReferences().getFirst().provider()).isEqualTo("SOFA_SCORE");
        assertThat(result.sourceReferences().getFirst().fetchedAt()).isEqualTo(fetchedAt);
        assertThat(result.evidenceCapturedAt()).isNotNull();
        assertThat(result.claims()).allSatisfy(claim ->
                assertThat(claim.verificationStatus().name()).isEqualTo("UNVERIFIED"));
        assertThat(result.qualityIssues())
                .extracting(issue -> issue.code())
                .contains("MATCH_LEVEL_PROVENANCE_ONLY", "CLAIMS_UNVERIFIED");
        assertThat(result.publicationReadiness()).isEqualTo("EDITOR_REVIEW_REQUIRED");
    }

    @Test
    void reportsMissingMatchLineageAsWarningInsteadOfInventingSources() {
        when(provenanceRepository.findAllByMatchId(42L)).thenReturn(List.of());

        var result = service.create(42L, DraftFormat.PRE_MATCH);

        assertThat(result.sourceReferences()).isEmpty();
        assertThat(result.qualityIssues())
                .extracting(issue -> issue.code())
                .contains("MATCH_PROVENANCE_UNAVAILABLE");
        assertThat(result.claims()).allSatisfy(claim -> {
            assertThat(claim.sources()).isEmpty();
            assertThat(claim.verificationStatus().name()).isEqualTo("UNVERIFIED");
        });
    }

    private static SocialContentPackage contentPackage() {
        return new SocialContentPackage(
                42L, "PRE_MATCH", "Premier League", Instant.parse("2026-12-08T15:00:00Z"),
                "Home FC", "Away FC", null, DraftFormat.PRE_MATCH, "NEEDS_EDITOR_REVIEW",
                "Home FC vs Away FC", "A data-led preview", List.of("Recent form comparison"),
                List.of(), "Model estimates are not guarantees.", List.of("Home FC scored 1.5 goals per match"),
                List.of("Small sample size"), "Instagram", "Facebook", "X", "YouTube",
                "Hook\\nAnalysis\\nConclusion", List.of("#football"));
    }
}
