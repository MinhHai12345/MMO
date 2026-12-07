package com.mmo.module.fb.content.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mmo.module.fb.content.api.ContentPublicationReadinessService;
import com.mmo.module.fb.content.api.ContentPublicationReadinessService.ClaimReadiness;
import com.mmo.module.fb.content.api.ContentPublicationReadinessService.PublicationReadiness;
import com.mmo.module.fb.content.api.ContentPublicationReadinessService.ReadinessIssue;
import com.mmo.module.fb.content.entity.ContentDraftRecordEntity;
import com.mmo.module.fb.content.entity.ContentDraftVersionEntity;
import com.mmo.module.fb.content.repository.ContentDraftRecordRepository;
import com.mmo.module.fb.content.repository.ContentDraftVersionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ContentPublicationReadinessServiceImpl implements ContentPublicationReadinessService {

    private final ContentDraftRecordRepository draftRepository;
    private final ContentDraftVersionRepository versionRepository;
    private final ObjectMapper objectMapper;

    @Override
    public PublicationReadiness evaluate(Long draftId) {
        if (draftId == null || draftId <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A positive draftId is required");
        }
        ContentDraftRecordEntity draft = draftRepository.findById(draftId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Content draft not found"));

        List<ReadinessIssue> blockers = new ArrayList<>();
        List<ReadinessIssue> warnings = new ArrayList<>();
        if (!"APPROVED".equalsIgnoreCase(draft.getEditorialStatus())) {
            blockers.add(issue("EDITORIAL_APPROVAL_REQUIRED",
                    "The content draft must be editorially APPROVED before publication."));
        }
        if (draft.getGenerationStatus() == null || draft.getGenerationStatus().isBlank()
                || "BLOCKED".equalsIgnoreCase(draft.getGenerationStatus())
                || "FAILED".equalsIgnoreCase(draft.getGenerationStatus())
                || "BLOCKED".equalsIgnoreCase(draft.getQualityDecision())) {
            blockers.add(issue("QUALITY_GATE_BLOCKED",
                    "The content quality gate is unavailable or BLOCKED; resolve its blockers before publication."));
        }
        if (draft.getQualityDecision() == null || draft.getQualityDecision().isBlank()) {
            blockers.add(issue("QUALITY_DECISION_UNAVAILABLE",
                    "A persisted quality decision is required before publication."));
        }
        if (draft.getBlockersJson() == null || draft.getBlockersJson().isBlank()) {
            blockers.add(issue("QUALITY_BLOCKER_SNAPSHOT_MISSING",
                    "A persisted quality blocker snapshot is required before publication."));
        } else {
            try {
                JsonNode storedBlockers = objectMapper.readTree(draft.getBlockersJson());
                if (storedBlockers.isArray() && !storedBlockers.isEmpty()) {
                    blockers.add(issue("QUALITY_BLOCKERS_PRESENT",
                            "The stored quality review still contains blocking issues."));
                } else if (!storedBlockers.isArray()) {
                    blockers.add(issue("QUALITY_BLOCKER_SNAPSHOT_INVALID",
                            "The stored quality blocker snapshot is invalid."));
                }
            } catch (Exception exception) {
                blockers.add(issue("QUALITY_BLOCKER_SNAPSHOT_INVALID",
                        "The stored quality blocker snapshot cannot be read."));
            }
        }

        Set<String> evidenceClaims = readEvidence(draft.getEvidenceJson(), blockers);
        Map<String, ClaimReadiness> claimStatuses = readClaimVerifications(draft.getId(), blockers);
        int verifiedCount = 0;
        List<ClaimReadiness> claimResults = new ArrayList<>();

        for (String claim : evidenceClaims) {
            ClaimReadiness verification = claimStatuses.get(claim);
            if (verification == null) {
                claimResults.add(new ClaimReadiness(claim, "UNVERIFIED", 0, null, null, List.of()));
                blockers.add(issue("CLAIM_SOURCE_VERIFICATION_MISSING",
                        "An evidence claim has no persisted source verification."));
                continue;
            }

            boolean verified = "VERIFIED".equalsIgnoreCase(verification.verificationStatus())
                    && verification.verifiedAt() != null
                    && verification.changedBy() != null && !verification.changedBy().isBlank()
                    && verification.sourceCount() > 0
                    && verification.sourceFieldKeys().size() == verification.sourceCount();
            if (verified) {
                verifiedCount++;
                claimResults.add(verification);
            } else {
                claimResults.add(verification);
                blockers.add(issue("CLAIM_SOURCE_VERIFICATION_INCOMPLETE",
                        "An evidence claim is not fully editor-verified with traceable source fields."));
            }
        }

        if (evidenceClaims.isEmpty()) {
            blockers.add(issue("NO_EVIDENCE_CLAIMS",
                    "At least one factual evidence claim is required for publication readiness."));
        }
        return new PublicationReadiness(draft.getId(), blockers.isEmpty(),
                draft.getEditorialStatus(), draft.getGenerationStatus(), draft.getQualityDecision(),
                evidenceClaims.size(), verifiedCount, Instant.now(), claimResults,
                blockers.stream().distinct().toList(), warnings.stream().distinct().toList());
    }

    private Set<String> readEvidence(String evidenceJson, List<ReadinessIssue> blockers) {
        if (evidenceJson == null || evidenceJson.isBlank()) {
            blockers.add(issue("EVIDENCE_SNAPSHOT_MISSING", "The draft has no stored evidence snapshot."));
            return Set.of();
        }
        try {
            JsonNode evidence = objectMapper.readTree(evidenceJson);
            if (!evidence.isArray()) {
                blockers.add(issue("EVIDENCE_SNAPSHOT_INVALID", "The draft evidence snapshot must be an array."));
                return Set.of();
            }
            Set<String> claims = new LinkedHashSet<>();
            evidence.forEach(node -> {
                String claim = node.asText("").strip();
                if (!claim.isEmpty()) claims.add(claim);
            });
            return claims;
        } catch (Exception exception) {
            blockers.add(issue("EVIDENCE_SNAPSHOT_INVALID", "The draft evidence snapshot cannot be read."));
            return Set.of();
        }
    }

    private Map<String, ClaimReadiness> readClaimVerifications(Long draftId, List<ReadinessIssue> blockers) {
        List<ContentDraftVersionEntity> versions =
                versionRepository.findByDraftIdOrderByVersionNumberDesc(draftId);
        if (versions.isEmpty()) {
            blockers.add(issue("CLAIM_VERIFICATION_HISTORY_MISSING",
                    "No claim-level source verification history exists."));
            return Map.of();
        }
        try {
            JsonNode snapshot = objectMapper.readTree(versions.get(0).getSnapshotJson());
            JsonNode verifications = snapshot.path("claimVerifications");
            if (!verifications.isArray()) {
                blockers.add(issue("CLAIM_VERIFICATION_HISTORY_MISSING",
                        "The latest draft version does not contain claim-level source verification."));
                return Map.of();
            }
            Map<String, ClaimReadiness> result = new LinkedHashMap<>();
            for (JsonNode verification : verifications) {
                String claim = verification.path("claim").asText("").strip();
                if (claim.isEmpty()) continue;
                JsonNode sources = verification.path("sources");
                List<String> fieldKeys = new ArrayList<>();
                boolean completeSources = sources.isArray() && !sources.isEmpty();
                if (sources.isArray()) {
                    for (JsonNode source : sources) {
                        String fieldKey = source.path("fieldKey").asText("");
                        String datasetKey = source.path("datasetKey").asText("");
                        String provider = source.path("provider").asText("");
                        boolean timestampsPresent = !source.path("sourceUpdatedAt").isMissingNode()
                                && !source.path("sourceUpdatedAt").isNull()
                                && !source.path("fetchedAt").isMissingNode()
                                && !source.path("fetchedAt").isNull();
                        if (fieldKey.isBlank() || datasetKey.isBlank() || provider.isBlank() || !timestampsPresent) {
                            completeSources = false;
                        }
                        if (!fieldKey.isBlank()) fieldKeys.add(fieldKey);
                    }
                }
                String status = verification.path("verificationStatus").asText("UNVERIFIED");
                if (!completeSources && "VERIFIED".equalsIgnoreCase(status)) {
                    status = "INCOMPLETE_SOURCE";
                }
                result.put(claim, new ClaimReadiness(claim, status, fieldKeys.size(),
                        instant(verification.path("verifiedAt").asText(null)),
                        verification.path("changedBy").asText(null), fieldKeys));
            }
            return result;
        } catch (Exception exception) {
            blockers.add(issue("CLAIM_VERIFICATION_HISTORY_INVALID",
                    "The latest draft source verification history cannot be read."));
            return Map.of();
        }
    }

    private static Instant instant(String value) {
        if (value == null || value.isBlank()) return null;
        try { return Instant.parse(value); } catch (RuntimeException exception) { return null; }
    }

    private static ReadinessIssue issue(String code, String message) {
        return new ReadinessIssue(code, message);
    }
}
