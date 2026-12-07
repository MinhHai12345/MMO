package com.mmo.module.fb.content.service.impl;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.mmo.module.fb.content.entity.ContentDraftRecordEntity;
import com.mmo.module.fb.content.entity.ContentDraftVersionEntity;
import com.mmo.module.fb.content.provenance.ContentClaimSourceVerificationService;
import com.mmo.module.fb.content.provenance.ContentClaimSourceVerificationService.ClaimSourceCommand;
import com.mmo.module.fb.content.provenance.ContentClaimSourceVerificationService.SourceReference;
import com.mmo.module.fb.content.provenance.ContentClaimSourceVerificationService.VerificationCommand;
import com.mmo.module.fb.content.provenance.ContentClaimSourceVerificationService.VerificationResult;
import com.mmo.module.fb.content.repository.ContentDraftRecordRepository;
import com.mmo.module.fb.content.repository.ContentDraftVersionRepository;
import com.mmo.module.fb.domain.match.entity.MatchFieldProvenance;
import com.mmo.module.fb.domain.match.repository.MatchFieldProvenanceRepository;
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
public class ContentClaimSourceVerificationServiceImpl implements ContentClaimSourceVerificationService {

    private static final String SNAPSHOT_DRAFT = "draftSnapshot";
    private static final String SNAPSHOT_VERIFICATIONS = "claimVerifications";

    private final ContentDraftRecordRepository draftRepository;
    private final ContentDraftVersionRepository versionRepository;
    private final MatchFieldProvenanceRepository matchProvenanceRepository;
    private final ObjectMapper objectMapper;

    @Override
    @Transactional
    public List<VerificationResult> verify(Long draftId, VerificationCommand command) {
        if (draftId == null || draftId <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A positive draftId is required");
        }
        if (command == null || command.changedBy() == null || command.changedBy().isBlank()
                || command.claims().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "changedBy and at least one claim source mapping are required");
        }

        ContentDraftRecordEntity draft = draftRepository.findById(draftId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Draft not found"));
        if ("APPROVED".equalsIgnoreCase(draft.getEditorialStatus())
                || "REJECTED".equalsIgnoreCase(draft.getEditorialStatus())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Source mappings cannot be changed after the draft has a final editorial decision");
        }

        Set<String> draftEvidence = readEvidence(draft.getEvidenceJson());
        Map<String, MatchFieldProvenance> availableSources = new LinkedHashMap<>();
        matchProvenanceRepository.findAllByMatchId(draft.getMatchId()).stream()
                .filter(source -> source.getFieldKey() != null && !source.getFieldKey().isBlank())
                .forEach(source -> availableSources.put(source.getFieldKey(), source));

        Map<String, VerificationResult> updated = readExistingVerifications(draftId);
        Instant now = Instant.now();
        for (ClaimSourceCommand claimCommand : command.claims()) {
            if (claimCommand == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Claim source mapping must not be null");
            }
            String claim = normalize(claimCommand.claim());
            if (claim == null || !draftEvidence.contains(claim)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Claim must exactly match an evidence item stored in the draft");
            }
            Set<String> fieldKeys = normalizeFieldKeys(claimCommand.fieldKeys());
            if (fieldKeys.isEmpty()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "At least one source field is required for each claim");
            }

            List<SourceReference> references = new ArrayList<>();
            for (String fieldKey : fieldKeys) {
                MatchFieldProvenance source = availableSources.get(fieldKey);
                if (source == null || source.getDatasetKey() == null || source.getProvider() == null) {
                    throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                            "Source field is not available for this match: " + fieldKey);
                }
                references.add(new SourceReference(
                        source.getFieldKey(), source.getDatasetKey(), source.getProvider().name(),
                        source.getSourceUpdatedAt(), source.getFetchedAt()));
            }

            boolean sourceTimestampsComplete = references.stream()
                    .allMatch(source -> source.sourceUpdatedAt() != null && source.fetchedAt() != null);
            if (claimCommand.editorConfirmed() && !sourceTimestampsComplete) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                        "A claim cannot be editor-verified while a linked source timestamp is missing");
            }
            String status = claimCommand.editorConfirmed() ? "VERIFIED" : "SOURCE_ATTACHED";
            updated.put(claim, new VerificationResult(claim, status, references,
                    claimCommand.editorConfirmed() ? now : null,
                    command.changedBy().strip(), normalize(claimCommand.notes())));
        }

        persistSnapshot(draft, updated);
        return List.copyOf(updated.values());
    }

    private Set<String> readEvidence(String evidenceJson) {
        if (evidenceJson == null || evidenceJson.isBlank()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Draft has no stored evidence claims");
        }
        try {
            JsonNode node = objectMapper.readTree(evidenceJson);
            if (!node.isArray()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Draft evidence snapshot is invalid");
            }
            Set<String> evidence = new LinkedHashSet<>();
            node.forEach(value -> {
                String claim = normalize(value.asText(null));
                if (claim != null) evidence.add(claim);
            });
            return evidence;
        } catch (JsonProcessingException exception) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Draft evidence snapshot cannot be read");
        }
    }

    private Map<String, VerificationResult> readExistingVerifications(Long draftId) {
        List<ContentDraftVersionEntity> versions =
                versionRepository.findByDraftIdOrderByVersionNumberDesc(draftId);
        if (versions.isEmpty()) return new LinkedHashMap<>();
        try {
            JsonNode snapshot = objectMapper.readTree(versions.get(0).getSnapshotJson());
            JsonNode entries = snapshot.path(SNAPSHOT_VERIFICATIONS);
            Map<String, VerificationResult> result = new LinkedHashMap<>();
            if (entries.isArray()) {
                for (JsonNode entry : entries) {
                    String claim = normalize(entry.path("claim").asText(null));
                    if (claim == null) continue;
                    List<SourceReference> sources = new ArrayList<>();
                    JsonNode sourceNodes = entry.path("sources");
                    if (sourceNodes.isArray()) {
                        for (JsonNode source : sourceNodes) {
                            sources.add(new SourceReference(
                                    source.path("fieldKey").asText(null),
                                    source.path("datasetKey").asText(null),
                                    source.path("provider").asText(null),
                                    instant(source.path("sourceUpdatedAt").asText(null)),
                                    instant(source.path("fetchedAt").asText(null))));
                        }
                    }
                    result.put(claim, new VerificationResult(claim,
                            entry.path("verificationStatus").asText("UNVERIFIED"), sources,
                            instant(entry.path("verifiedAt").asText(null)),
                            entry.path("changedBy").asText(null), entry.path("notes").asText(null)));
                }
            }
            return result;
        } catch (JsonProcessingException exception) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Latest draft version snapshot is invalid; refusing to overwrite verification history");
        }
    }

    private void persistSnapshot(ContentDraftRecordEntity draft, Map<String, VerificationResult> verifications) {
        List<ContentDraftVersionEntity> versions =
                versionRepository.findByDraftIdOrderByVersionNumberDesc(draft.getId());
        JsonNode draftSnapshot;
        if (versions.isEmpty()) {
            ObjectNode initial = objectMapper.createObjectNode();
            initial.put("draftId", draft.getId());
            initial.put("matchId", draft.getMatchId());
            initial.put("format", draft.getFormat().name());
            initial.put("title", draft.getTitle());
            initial.put("editorialStatus", draft.getEditorialStatus());
            draftSnapshot = initial;
        } else {
            try {
                JsonNode previous = objectMapper.readTree(versions.get(0).getSnapshotJson());
                draftSnapshot = previous.has(SNAPSHOT_DRAFT)
                        ? previous.get(SNAPSHOT_DRAFT) : previous;
            } catch (JsonProcessingException exception) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "Latest draft version snapshot is invalid; refusing to overwrite verification history");
            }
        }

        ObjectNode snapshot = objectMapper.createObjectNode();
        snapshot.set(SNAPSHOT_DRAFT, draftSnapshot);
        ArrayNode claimNodes = snapshot.putArray(SNAPSHOT_VERIFICATIONS);
        verifications.values().forEach(value -> claimNodes.add(objectMapper.valueToTree(value)));

        draft.setVersionNumber(draft.getVersionNumber() + 1);
        draftRepository.save(draft);
        ContentDraftVersionEntity version = new ContentDraftVersionEntity();
        version.setDraft(draft);
        version.setVersionNumber(draft.getVersionNumber());
        version.setChangeType("CLAIM_SOURCE_REVIEW");
        version.setEditorialStatus(draft.getEditorialStatus());
        version.setChangedBy(verifications.values().stream().reduce((first, second) -> second)
                .map(VerificationResult::changedBy).orElse("Editor"));
        version.setChangeNotes("Claim-level source mapping updated");
        try {
            version.setSnapshotJson(objectMapper.writeValueAsString(snapshot));
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Could not serialize claim source verification snapshot", exception);
        }
        versionRepository.save(version);
    }

    private static Set<String> normalizeFieldKeys(List<String> values) {
        Set<String> result = new LinkedHashSet<>();
        if (values != null) values.stream().map(ContentClaimSourceVerificationServiceImpl::normalize)
                .filter(value -> value != null).forEach(result::add);
        return result;
    }

    private static String normalize(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static Instant instant(String value) {
        if (value == null || value.isBlank()) return null;
        try { return Instant.parse(value); } catch (RuntimeException ignored) { return null; }
    }
}
