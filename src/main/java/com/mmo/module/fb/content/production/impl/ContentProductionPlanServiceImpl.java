package com.mmo.module.fb.content.production.impl;

import com.mmo.module.fb.content.service.ContentDraftService.DraftFormat;
import com.mmo.module.fb.content.production.ContentProductionPlanService;
import com.mmo.module.fb.content.production.ContentProductionPlanService.CaptionCue;
import com.mmo.module.fb.content.production.ContentProductionPlanService.MediaCue;
import com.mmo.module.fb.content.production.ContentProductionPlanService.ProductionPlan;
import com.mmo.module.fb.content.production.ContentProductionPlanService.QualityIssue;
import com.mmo.module.fb.content.production.ContentProductionPlanService.SourceReference;
import com.mmo.module.fb.content.provenance.ContentClaimProvenance;
import com.mmo.module.fb.content.provenance.ContentClaimProvenance.ClaimType;
import com.mmo.module.fb.content.provenance.ContentClaimProvenance.VerificationStatus;
import com.mmo.module.fb.content.service.SocialContentPackageService;
import com.mmo.module.fb.content.service.SocialContentPackageService.SocialContentPackage;
import com.mmo.module.fb.domain.match.entity.MatchFieldProvenance;
import com.mmo.module.fb.domain.match.repository.MatchFieldProvenanceRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ContentProductionPlanServiceImpl implements ContentProductionPlanService {

    private static final String HUMAN_REVIEW_NOTICE =
            "A human editor must approve factual claims, media rights, captions and platform-specific copy.";

    private final SocialContentPackageService packageService;
    private final MatchFieldProvenanceRepository provenanceRepository;

    @Override
    public ProductionPlan create(Long matchId, DraftFormat format) {
        if (matchId == null || matchId <= 0 || format == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "A positive matchId and format are required");
        }

        SocialContentPackage content = packageService.generate(matchId, format);
        Instant capturedAt = Instant.now();
        List<ContentClaimProvenance> claims = collectClaims(content);
        List<SourceReference> sources = collectSourceReferences(matchId);
        List<QualityIssue> issues = collectQualityIssues(content, claims, sources);
        List<MediaCue> media = buildMediaCues(content, format);
        List<CaptionCue> captions = buildCaptions(content.shortVideoScript());

        boolean blocked = issues.stream().anyMatch(issue -> "BLOCKER".equals(issue.severity()));
        String readiness = blocked ? "BLOCKED" : "EDITOR_REVIEW_REQUIRED";

        return new ProductionPlan(
                matchId, format, content.editorialStatus(), readiness,
                claims, sources, capturedAt, media, captions, issues, HUMAN_REVIEW_NOTICE);
    }

    private List<SourceReference> collectSourceReferences(Long matchId) {
        return provenanceRepository.findAllByMatchId(matchId).stream()
                .filter(this::hasValidIdentity)
                .map(source -> new SourceReference(
                        matchId,
                        source.getFieldKey(),
                        source.getDatasetKey(),
                        source.getProvider().name(),
                        source.getSourceUpdatedAt(),
                        source.getFetchedAt()))
                .toList();
    }

    private boolean hasValidIdentity(MatchFieldProvenance source) {
        return source != null && source.getFieldKey() != null && !source.getFieldKey().isBlank()
                && source.getDatasetKey() != null && !source.getDatasetKey().isBlank()
                && source.getProvider() != null;
    }

    private static List<ContentClaimProvenance> collectClaims(SocialContentPackage content) {
        List<ContentClaimProvenance> claims = new ArrayList<>();
        content.evidence().stream()
                .filter(value -> value != null && !value.isBlank())
                .forEach(evidence -> claims.add(new ContentClaimProvenance(
                        evidence, ClaimType.STATISTICAL, VerificationStatus.UNVERIFIED,
                        List.of(), "Evidence text is present but has not been verified against a field-level source.")));
        content.analysisPoints().stream()
                .filter(value -> value != null && !value.isBlank())
                .forEach(point -> claims.add(new ContentClaimProvenance(
                        point, ClaimType.ANALYTICAL, VerificationStatus.UNVERIFIED,
                        List.of(), "Editorial inference; validate against source data before publication.")));
        return List.copyOf(claims);
    }

    private static List<QualityIssue> collectQualityIssues(
            SocialContentPackage content, List<ContentClaimProvenance> claims,
            List<SourceReference> sources) {
        List<QualityIssue> issues = new ArrayList<>();

        if (claims.isEmpty()) {
            issues.add(new QualityIssue("BLOCKER", "NO_TRACEABLE_CLAIMS",
                    "No evidence or analysis claims are available for source-level review."));
        } else {
            issues.add(new QualityIssue("WARNING", "CLAIMS_UNVERIFIED",
                    "Claims remain unverified. Match-level source lineage is context only and must not be treated as claim-level verification."));
        }
        if (sources.isEmpty()) {
            issues.add(new QualityIssue("WARNING", "MATCH_PROVENANCE_UNAVAILABLE",
                    "No persisted provider field provenance exists for this match; verify every factual claim against its source before approval."));
        } else {
            issues.add(new QualityIssue("WARNING", "MATCH_LEVEL_PROVENANCE_ONLY",
                    "Provider field lineage is attached at match level. Editors must map each claim to the relevant field before marking it verified."));
        }
        if ("BLOCKED".equalsIgnoreCase(content.editorialStatus())) {
            issues.add(new QualityIssue("BLOCKER", "QUALITY_GATE_BLOCKED",
                    "The content quality gate blocked this package; do not publish."));
        }
        if (content.caveats().isEmpty()) {
            issues.add(new QualityIssue("WARNING", "NO_CAVEATS",
                    "No limitations were supplied. Confirm data coverage and uncertainty before publication."));
        }
        return List.copyOf(issues);
    }

    private static List<MediaCue> buildMediaCues(SocialContentPackage content, DraftFormat format) {
        List<MediaCue> cues = new ArrayList<>();
        boolean shortFormat = format == DraftFormat.SHORTS;
        cues.add(new MediaCue(1, "HOOK", "Licensed match/stadium footage or original animation",
                content.openingHook(), shortFormat ? 3 : 8));

        int sequence = 2;
        for (String point : content.analysisPoints()) {
            if (point == null || point.isBlank()) {
                continue;
            }
            cues.add(new MediaCue(sequence++, "ANALYSIS",
                    "Original tactical board, licensed still, or data visualization",
                    point, shortFormat ? 5 : 12));
        }
        if (content.result() != null && !content.result().isBlank()) {
            cues.add(new MediaCue(sequence, "RESULT",
                    "Score graphic built from verified match data", content.result(), 6));
        }
        return List.copyOf(cues);
    }

    private static List<CaptionCue> buildCaptions(String script) {
        if (script == null || script.isBlank()) {
            return List.of();
        }

        String[] lines = script.split("\\R");
        List<CaptionCue> cues = new ArrayList<>();
        int second = 0;
        for (String line : lines) {
            String text = line.strip();
            if (text.isEmpty()) {
                continue;
            }
            int duration = Math.max(2, Math.min(7, (text.length() + 14) / 15));
            cues.add(new CaptionCue(second, second + duration, text));
            second += duration;
        }
        return List.copyOf(cues);
    }
}
