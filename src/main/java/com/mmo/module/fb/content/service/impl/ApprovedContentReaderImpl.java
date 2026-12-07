package com.mmo.module.fb.content.service.impl;

import com.mmo.module.fb.content.api.ApprovedContentReader;
import com.mmo.module.fb.content.api.ContentPublicationReadinessService;
import com.mmo.module.fb.content.api.ContentPublicationReadinessService.PublicationReadiness;
import com.mmo.module.fb.content.entity.ContentDraftRecordEntity;
import com.mmo.module.fb.content.repository.ContentDraftRecordRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ApprovedContentReaderImpl implements ApprovedContentReader {
    private final ContentDraftRecordRepository draftRepository;
    private final ContentPublicationReadinessService readinessService;

    @Override
    public ApprovedContent requireApproved(Long draftId) {
        if (draftId == null || draftId <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A positive draftId is required");
        }
        ContentDraftRecordEntity draft = draftRepository.findById(draftId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Content draft not found"));

        PublicationReadiness readiness = readinessService.evaluate(draftId);
        if (!readiness.ready()) {
            String reason = readiness.blockers().isEmpty()
                    ? "The content draft is not ready for publication"
                    : readiness.blockers().get(0).message();
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Publication readiness gate rejected this draft: " + reason);
        }
        return new ApprovedContent(draft.getId(), draft.getVersionNumber(), draft.getTitle());
    }
}
