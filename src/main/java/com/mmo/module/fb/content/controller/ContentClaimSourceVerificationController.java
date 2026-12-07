package com.mmo.module.fb.content.controller;

import com.mmo.module.fb.content.provenance.ContentClaimSourceVerificationService;
import com.mmo.module.fb.content.provenance.ContentClaimSourceVerificationService.VerificationCommand;
import com.mmo.module.fb.content.provenance.ContentClaimSourceVerificationService.VerificationResult;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/fb/content/workflows/drafts")
@RequiredArgsConstructor
public class ContentClaimSourceVerificationController {

    private final ContentClaimSourceVerificationService verificationService;

    @PostMapping("/{draftId}/claim-source-verifications")
    public List<VerificationResult> verifyClaimSources(
            @PathVariable Long draftId,
            @RequestBody VerificationCommand command) {
        return verificationService.verify(draftId, command);
    }
}
