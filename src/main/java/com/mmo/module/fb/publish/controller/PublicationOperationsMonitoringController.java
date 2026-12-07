package com.mmo.module.fb.publish.controller;

import com.mmo.module.fb.publish.service.PublicationOperationsMonitoringService;
import com.mmo.module.fb.publish.service.PublicationOperationsMonitoringService.AttentionItem;
import com.mmo.module.fb.publish.service.PublicationOperationsMonitoringService.OperationsSummary;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;

@RestController
@RequestMapping({"/api/fb/publish/operations", "/api/fb/content/publications/operations"})
@RequiredArgsConstructor
public class PublicationOperationsMonitoringController {
    private final PublicationOperationsMonitoringService monitoringService;

    @Value("${app.content.publishing.api-key:}")
    private String publishingApiKey;

    @GetMapping("/summary")
    public OperationsSummary summary(
            @RequestHeader(value = "X-Publishing-Key", required = false) String suppliedKey) {
        authorize(suppliedKey);
        return monitoringService.getSummary();
    }

    @GetMapping("/attention")
    public List<AttentionItem> attention(
            @RequestHeader(value = "X-Publishing-Key", required = false) String suppliedKey,
            @RequestParam(defaultValue = "20") int limit) {
        authorize(suppliedKey);
        return monitoringService.getAttentionItems(limit);
    }

    private void authorize(String suppliedKey) {
        if (publishingApiKey == null || publishingApiKey.isBlank()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Publication operations are disabled until CONTENT_PUBLISHING_API_KEY is configured");
        }
        if (suppliedKey == null || !MessageDigest.isEqual(
                publishingApiKey.getBytes(StandardCharsets.UTF_8),
                suppliedKey.getBytes(StandardCharsets.UTF_8))) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid publishing credentials");
        }
    }
}
