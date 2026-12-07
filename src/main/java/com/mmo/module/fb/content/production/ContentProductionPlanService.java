package com.mmo.module.fb.content.production;

import com.mmo.module.fb.content.service.ContentDraftService.DraftFormat;
import com.mmo.module.fb.content.provenance.ContentClaimProvenance;

import java.time.Instant;
import java.util.List;

public interface ContentProductionPlanService {
    ProductionPlan create(Long matchId, DraftFormat format);

    record ProductionPlan(
            Long matchId,
            DraftFormat format,
            String editorialStatus,
            String publicationReadiness,
            List<ContentClaimProvenance> claims,
            List<SourceReference> sourceReferences,
            Instant evidenceCapturedAt,
            List<MediaCue> mediaCues,
            List<CaptionCue> captions,
            List<QualityIssue> qualityIssues,
            String humanReviewRequired) {
        public ProductionPlan {
            claims = claims == null ? List.of() : List.copyOf(claims);
            sourceReferences = sourceReferences == null ? List.of() : List.copyOf(sourceReferences);
            mediaCues = mediaCues == null ? List.of() : List.copyOf(mediaCues);
            captions = captions == null ? List.of() : List.copyOf(captions);
            qualityIssues = qualityIssues == null ? List.of() : List.copyOf(qualityIssues);
        }

        /** Compatibility constructor for callers that do not yet supply source lineage. */
        public ProductionPlan(Long matchId, DraftFormat format, String editorialStatus,
                              String publicationReadiness, List<ContentClaimProvenance> claims,
                              List<MediaCue> mediaCues, List<CaptionCue> captions,
                              List<QualityIssue> qualityIssues, String humanReviewRequired) {
            this(matchId, format, editorialStatus, publicationReadiness, claims,
                    List.of(), null, mediaCues, captions, qualityIssues, humanReviewRequired);
        }
    }

    /**
     * Match-level provider lineage. This is context for editorial verification,
     * not proof that every generated claim maps to every listed source field.
     */
    record SourceReference(Long matchId, String fieldKey, String datasetKey, String provider,
                           Instant sourceUpdatedAt, Instant fetchedAt) {}

    record MediaCue(int sequence, String segment, String visualSuggestion,
                    String onScreenText, int suggestedDurationSeconds) {}

    record CaptionCue(int startSecond, int endSecond, String text) {}

    record QualityIssue(String severity, String code, String message) {}
}
