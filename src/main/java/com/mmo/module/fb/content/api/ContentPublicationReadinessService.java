package com.mmo.module.fb.content.api;

import java.time.Instant;
import java.util.List;

public interface ContentPublicationReadinessService {

    PublicationReadiness evaluate(Long draftId);

    record PublicationReadiness(
            Long draftId,
            boolean ready,
            String editorialStatus,
            String generationStatus,
            String qualityDecision,
            int evidenceClaimCount,
            int verifiedClaimCount,
            Instant evaluatedAt,
            List<ClaimReadiness> claims,
            List<ReadinessIssue> blockers,
            List<ReadinessIssue> warnings) {
        public PublicationReadiness {
            claims = claims == null ? List.of() : List.copyOf(claims);
            blockers = blockers == null ? List.of() : List.copyOf(blockers);
            warnings = warnings == null ? List.of() : List.copyOf(warnings);
        }
    }

    record ClaimReadiness(String claim, String verificationStatus, int sourceCount,
                          Instant verifiedAt, String changedBy, List<String> sourceFieldKeys) {
        public ClaimReadiness {
            sourceFieldKeys = sourceFieldKeys == null ? List.of() : List.copyOf(sourceFieldKeys);
        }
    }

    record ReadinessIssue(String code, String message) {}
}
