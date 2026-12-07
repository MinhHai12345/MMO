package com.mmo.module.fb.content.provenance;

import java.time.Instant;
import java.util.List;

public interface ContentClaimSourceVerificationService {

    List<VerificationResult> verify(Long draftId, VerificationCommand command);

    record VerificationCommand(String changedBy, List<ClaimSourceCommand> claims) {
        public VerificationCommand {
            claims = claims == null ? List.of() : List.copyOf(claims);
        }
    }

    record ClaimSourceCommand(String claim, List<String> fieldKeys, boolean editorConfirmed, String notes) {
        public ClaimSourceCommand {
            fieldKeys = fieldKeys == null ? List.of() : List.copyOf(fieldKeys);
        }
    }

    record VerificationResult(
            String claim,
            String verificationStatus,
            List<SourceReference> sources,
            Instant verifiedAt,
            String changedBy,
            String notes) {
        public VerificationResult {
            sources = sources == null ? List.of() : List.copyOf(sources);
        }
    }

    record SourceReference(
            String fieldKey,
            String datasetKey,
            String provider,
            Instant sourceUpdatedAt,
            Instant fetchedAt) {}
}
