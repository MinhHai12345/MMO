package com.mmo.module.fb.analytics.service;

import com.mmo.module.fb.analytics.service.DataCoverageAuditService.DataCoverageAuditReport;

import java.util.List;
import java.util.Locale;

/**
 * Port used by analytics workflows to apply the application's configured readiness policy
 * without depending on the workflow module implementation.
 */
public interface AnalyticsReadinessGate {

    ReadinessDecision evaluateReadiness(DataCoverageAuditReport audit);

    record ReadinessDecision(String profile, boolean ready,
                             List<String> blockers, List<String> warnings) {
        public ReadinessDecision {
            profile = profile == null || profile.isBlank()
                    ? "GOALS_BASELINE" : profile.trim().toUpperCase(Locale.ROOT);
            blockers = blockers == null ? List.of() : List.copyOf(blockers);
            warnings = warnings == null ? List.of() : List.copyOf(warnings);
        }
    }
}
