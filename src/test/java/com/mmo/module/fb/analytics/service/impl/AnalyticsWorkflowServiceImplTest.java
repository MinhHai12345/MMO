package com.mmo.module.fb.analytics.service.impl;

import com.mmo.module.fb.analytics.service.AnalyticsDataReadinessService;
import com.mmo.module.fb.analytics.service.DataCoverageAuditService;
import com.mmo.module.fb.analytics.service.DataQualityValidationService;
import com.mmo.module.fb.analytics.service.TeamFormBackTestService;
import com.mmo.module.fb.analytics.service.WalkForwardBackTestService;
import com.mmo.module.fb.workflow.application.service.DataReadinessGateService;
import com.mmo.module.fb.workflow.application.service.DataReadinessGateService.ReadinessReport;
import com.mmo.module.fb.workflow.application.service.DataReadinessGateService.SeasonReadiness;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AnalyticsWorkflowServiceImplTest {

    private static final Instant FROM = Instant.parse("2025-08-01T00:00:00Z");
    private static final Instant TO = Instant.parse("2026-06-01T00:00:00Z");
    private static final Instant NOW = Instant.parse("2026-12-07T00:00:00Z");

    @Mock
    private DataCoverageAuditService coverageAuditService;
    @Mock
    private DataQualityValidationService dataQualityValidationService;
    @Mock
    private AnalyticsDataReadinessService readinessService;
    @Mock
    private DataReadinessGateService readinessGateService;
    @Mock
    private TeamFormBackTestService teamFormBackTestService;
    @Mock
    private WalkForwardBackTestService walkForwardBackTestService;

    @InjectMocks
    private AnalyticsWorkflowServiceImpl workflowService;

    @Test
    void goalsBaselineRunsBacktestsWhenOnlyHistoricalFinishedScoresAreMissing() {
        DataCoverageAuditService.DataCoverageAuditReport coverage = coverageWithHistoricalScoreGaps(0);
        DataQualityValidationService.DataQualityValidationReport quality = qualityWithMissingScores();
        when(coverageAuditService.runAudit()).thenReturn(coverage);
        when(dataQualityValidationService.validate()).thenReturn(quality);
        when(readinessService.getReadiness()).thenReturn(emptyLegacyReadiness());
        when(readinessGateService.evaluate(coverage)).thenReturn(readyGoalsBaseline());
        when(teamFormBackTestService.run(FROM, TO)).thenReturn(teamFormReport("OK"));
        when(walkForwardBackTestService.run(FROM, TO)).thenReturn(walkForwardReport("OK"));

        var report = workflowService.run(FROM, TO);

        assertEquals("COMPLETED_WITH_LIMITATIONS", report.status());
        assertEquals("GOALS_BASELINE", report.readinessGate().profile());
        assertEquals("COMPLETED_WITH_LIMITATIONS", stepStatus(report, "DATA_COVERAGE_AUDIT"));
        assertEquals("COMPLETED_WITH_LIMITATIONS", stepStatus(report, "DATA_QUALITY_VALIDATION"));
        verify(teamFormBackTestService).run(FROM, TO);
        verify(walkForwardBackTestService).run(FROM, TO);
    }

    @Test
    void fullAnalyticsProfileBlocksOnHistoricalFinishedScoreGaps() {
        DataCoverageAuditService.DataCoverageAuditReport coverage = coverageWithHistoricalScoreGaps(0);
        when(coverageAuditService.runAudit()).thenReturn(coverage);
        when(dataQualityValidationService.validate()).thenReturn(qualityWithMissingScores());
        when(readinessService.getReadiness()).thenReturn(emptyLegacyReadiness());
        when(readinessGateService.evaluate(coverage)).thenReturn(new ReadinessReport(
                false, NOW, List.of(), List.of("CRITICAL_DATA_QUALITY:FINISHED_MATCHES_WITHOUT_SCORES"),
                "FULL_ANALYTICS"));

        var report = workflowService.run(FROM, TO);

        assertEquals("BLOCKED_DATA_QUALITY", report.status());
        assertEquals("FAILED", stepStatus(report, "DATA_READINESS"));
        verifyNoInteractions(teamFormBackTestService, walkForwardBackTestService);
    }

    @Test
    void goalsBaselineStillBlocksOnDuplicateFixtures() {
        DataCoverageAuditService.DataCoverageAuditReport coverage = coverageWithHistoricalScoreGaps(1);
        when(coverageAuditService.runAudit()).thenReturn(coverage);
        when(dataQualityValidationService.validate()).thenReturn(qualityWithMissingScores());
        when(readinessService.getReadiness()).thenReturn(emptyLegacyReadiness());
        when(readinessGateService.evaluate(coverage)).thenReturn(readyGoalsBaseline());

        var report = workflowService.run(FROM, TO);

        assertEquals("BLOCKED_DATA_QUALITY", report.status());
        assertEquals("FAILED", stepStatus(report, "DATA_COVERAGE_AUDIT"));
        verifyNoInteractions(teamFormBackTestService, walkForwardBackTestService);
    }

    @Test
    void rejectsInvalidEvaluationWindowBeforeCallingDependencies() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> workflowService.run(TO, FROM));
        verifyNoInteractions(coverageAuditService, dataQualityValidationService,
                readinessService, readinessGateService, teamFormBackTestService, walkForwardBackTestService);
    }

    private DataCoverageAuditService.DataCoverageAuditReport coverageWithHistoricalScoreGaps(
            long duplicateGroups) {
        return new DataCoverageAuditService.DataCoverageAuditReport(
                NOW, "CRITICAL",
                new DataCoverageAuditService.Totals(
                        1, 1, 0, 1, 0, 20, 0, 380,
                        300, 296, 4, 0, 300,
                        0, 0, 0, 0, duplicateGroups, duplicateGroups),
                new DataCoverageAuditService.ProviderCoverage(
                        "SOFASCORE", "SOFASCORE", "SOFASCORE", "SOFASCORE", Map.of()),
                List.of(),
                List.of(new DataCoverageAuditService.AuditFinding(
                        "CRITICAL", "FINISHED_MATCHES_WITHOUT_SCORES",
                        "Finished matches are missing scores.", 4, "Historical seasons")));
    }

    private DataQualityValidationService.DataQualityValidationReport qualityWithMissingScores() {
        return new DataQualityValidationService.DataQualityValidationReport(
                NOW, "CRITICAL", 1, 0,
                List.of(new DataQualityValidationService.ValidationFinding(
                        "CRITICAL", "FINISHED_MATCH_MISSING_SCORE",
                        "Finished matches must have both scores.", 4)));
    }

    private ReadinessReport readyGoalsBaseline() {
        SeasonReadiness season = new SeasonReadiness(
                1L, "Premier League", "2025/2026",
                380, 300, 296, 0, 0.0, null, false,
                List.of(), List.of("INSUFFICIENT_HISTORICAL_SCORE_COVERAGE"));
        return new ReadinessReport(true, NOW, List.of(season), List.of(), "GOALS_BASELINE");
    }

    private AnalyticsDataReadinessService.DataReadinessReport emptyLegacyReadiness() {
        return new AnalyticsDataReadinessService.DataReadinessReport(
                NOW, 0, 0, 0, 0, 0, 0, List.of());
    }

    private TeamFormBackTestService.TeamFormBackTestReport teamFormReport(String status) {
        TeamFormBackTestService.MetricSnapshot metric =
                new TeamFormBackTestService.MetricSnapshot(0, 0.0, 0.0, 0.0);
        return new TeamFormBackTestService.TeamFormBackTestReport(
                FROM, TO, 0, 0, 0, metric, metric, status);
    }

    private WalkForwardBackTestService.BackTestReport walkForwardReport(String status) {
        return new WalkForwardBackTestService.BackTestReport(
                FROM, TO, 0, 0, 0,
                null, null, null, 0, null, null, null, null, null,
                0.0, 0, List.of(), status);
    }

    private String stepStatus(AnalyticsWorkflowServiceImplTestReport report, String name) {
        return report.steps().stream()
                .filter(step -> name.equals(step.name()))
                .map(com.mmo.module.fb.analytics.service.AnalyticsWorkflowService.WorkflowStep::status)
                .findFirst().orElseThrow();
    }

    private String stepStatus(
            com.mmo.module.fb.analytics.service.AnalyticsWorkflowService.AnalyticsWorkflowReport report,
            String name) {
        return report.steps().stream()
                .filter(step -> name.equals(step.name()))
                .map(com.mmo.module.fb.analytics.service.AnalyticsWorkflowService.WorkflowStep::status)
                .findFirst().orElseThrow();
    }
}
