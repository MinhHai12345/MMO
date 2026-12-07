package com.mmo.module.fb.analytics.service;

import com.mmo.module.fb.analytics.service.AnalyticsDataReadinessService.DataReadinessReport;
import com.mmo.module.fb.analytics.service.DataCoverageAuditService.DataCoverageAuditReport;
import com.mmo.module.fb.analytics.service.DataQualityValidationService.DataQualityValidationReport;
import com.mmo.module.fb.analytics.service.TeamFormBackTestService.TeamFormBackTestReport;
import com.mmo.module.fb.analytics.service.WalkForwardBackTestService.BackTestReport;
import com.mmo.module.fb.workflow.application.service.DataReadinessGateService.ReadinessReport;

import java.time.Instant;
import java.util.List;

public interface AnalyticsWorkflowService {
    AnalyticsWorkflowReport run(Instant fromInclusive, Instant toExclusive);

    record AnalyticsWorkflowReport(
            Instant generatedAt, Instant from, Instant to, String status,
            List<WorkflowStep> steps, DataCoverageAuditReport coverage,
            DataQualityValidationReport dataQuality, DataReadinessReport readiness,
            TeamFormBackTestReport teamFormBacktest,
            BackTestReport predictionWalkForwardBacktest,
            ReadinessReport readinessGate) {
        public AnalyticsWorkflowReport(
                Instant generatedAt, Instant from, Instant to, String status,
                List<WorkflowStep> steps, DataCoverageAuditReport coverage,
                DataQualityValidationReport dataQuality, DataReadinessReport readiness,
                TeamFormBackTestReport teamFormBacktest,
                BackTestReport predictionWalkForwardBacktest) {
            this(generatedAt, from, to, status, steps, coverage, dataQuality, readiness,
                    teamFormBacktest, predictionWalkForwardBacktest, null);
        }

        public AnalyticsWorkflowReport {
            steps = steps == null ? List.of() : List.copyOf(steps);
        }
    }

    record WorkflowStep(String name, String status, String message) {}
}
