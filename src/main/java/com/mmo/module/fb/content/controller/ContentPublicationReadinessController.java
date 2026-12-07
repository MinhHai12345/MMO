package com.mmo.module.fb.content.controller;

import com.mmo.module.fb.content.api.ContentPublicationReadinessService;
import com.mmo.module.fb.content.api.ContentPublicationReadinessService.PublicationReadiness;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/fb/content/workflows/drafts")
@RequiredArgsConstructor
public class ContentPublicationReadinessController {

    private final ContentPublicationReadinessService readinessService;

    @GetMapping("/{draftId}/publication-readiness")
    public PublicationReadiness getPublicationReadiness(@PathVariable Long draftId) {
        return readinessService.evaluate(draftId);
    }
}
