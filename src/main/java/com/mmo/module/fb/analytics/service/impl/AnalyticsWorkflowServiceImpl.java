package com.mmo.module.fb.analytics.service.impl;

import com.mmo.module.fb.analytics.service.AnalyticsDataReadinessService;
import com.mmo.module.fb.analytics.service.AnalyticsWorkflowService;
import com.mmo.module.fb.analytics.service.DataCoverageAuditService;
import com.mmo.module.fb.analytics.service.DataQualityValidationService;
import com.mmo.module.fb.analytics.service.TeamFormBackTestService;
import com.mmo.module.fb.analytics.service.WalkForwardBackTestService;
import com.mmo.module.fb.analytics.service.AnalyticsWorkflowService.AnalyticsWorkflowReport;
import com.mmo.module.fb.analytics.service.AnalyticsWorkflowService.WorkflowStep;
import com.mmo.module.fb.analytics.service.DataCoverageAuditService.DataCoverageAuditReport;
import com.mmo.module.fb.analytics.service.DataQualityValidationService.DataQualityValidationReport;
import com.mmo.module.fb.workflow.application.service.DataReadinessGateService;
import com.mmo.module.fb.workflow.application.service.DataReadinessGateService.ReadinessReport;
import com.mmo.module.fb.analytics.service.TeamFormBackTestService.TeamFormBackTestReport;
import com.mmo.module.fb.analytics.service.WalkForwardBackTestService.BackTestReport;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

@Service
@RequiredArgsConstructor
public class AnalyticsWorkflowServiceImpl implements AnalyticsWorkflowService {
    private static final String GOALS_BASELINE = "GOALS_BASELINE";
    private static final String FINISHED_MATCHES_WITHOUT_SCORES = "FINISHED_MATCHES_WITHOUT_SCORES";
    private static final String FINISHED_MATCH_MISSING_SCORE = "FINISHED_MATCH_MISSING_SCORE";

    private final DataCoverageAuditService coverageAuditService;
    private final DataQualityValidationService dataQualityValidationService;
    private final AnalyticsDataReadinessService readinessService;
    private final DataReadinessGateService readinessGateService;
    private final TeamFormBackTestService teamFormBackTestService;
    private final WalkForwardBackTestService walkForwardBackTestService;

    @Override
    @Transactional(readOnly = true)
    public AnalyticsWorkflowReport run(Instant fromInclusive, Instant toExclusive) {
        if (fromInclusive == null || toExclusive == null || !fromInclusive.isBefore(toExclusive)) {
            throw new IllegalArgumentException("fromInclusive must be before toExclusive");
        }

        List<WorkflowStep> steps = new ArrayList<>();
        DataCoverageAuditReport coverage = coverageAuditService.runAudit();
        DataQualityValidationReport dataQuality = dataQualityValidationService.validate();
        ReadinessReport readinessGate = readinessGateService.evaluate(coverage);
        var readiness = readinessService.getReadiness();

        boolean goalsBaseline = GOALS_BASELINE.equalsIgnoreCase(readinessGate.profile());
        boolean blockingCoverage = hasBlockingCoverageFindings(coverage, goalsBaseline);
        boolean blockingDataQuality = hasBlockingDataQualityFindings(dataQuality, goalsBaseline);
        boolean duplicateFixtures = coverage.totals() != null
                && coverage.totals().duplicateFixtureGroups() > 0;

        steps.add(new WorkflowStep("DATA_COVERAGE_AUDIT",
                blockingCoverage || duplicateFixtures ? "FAILED" : auditStepStatus(coverage.status()),
                "Audits persisted fixture, score, duplicate and provider-mapping coverage."));
        steps.add(new WorkflowStep("DATA_QUALITY_VALIDATION",
                blockingDataQuality ? "FAILED" : auditStepStatus(dataQuality.status()),
                "Validates score consistency, statistics, standings and source values without modifying stored data."));
        steps.add(new WorkflowStep("DATA_READINESS",
                readinessGate.ready() ? "COMPLETED" : "FAILED",
                readinessMessage(readinessGate)));

        boolean blocked = blockingCoverage || blockingDataQuality || duplicateFixtures || !readinessGate.ready();
        if (blocked) {
            steps.add(new WorkflowStep("TEAM_FORM_BACKTEST", "SKIPPED",
                    "Resolve blocking data-quality or active-season readiness findings before evaluating the model."));
            steps.add(new WorkflowStep("PREDICTION_WALK_FORWARD_BACKTEST", "SKIPPED",
                    "Resolve blocking data-quality or active-season readiness findings before evaluating persisted predictions."));
            return new AnalyticsWorkflowReport(Instant.now(), fromInclusive, toExclusive,
                    "BLOCKED_DATA_QUALITY", steps, coverage, dataQuality, readiness, null, null, readinessGate);
        }

        TeamFormBackTestReport teamForm = teamFormBackTestService.run(fromInclusive, toExclusive);
        steps.add(new WorkflowStep("TEAM_FORM_BACKTEST", stepStatus(teamForm.status()),
                "Evaluates the point-in-time team-form baseline across eligible finished fixtures in [from, to)."));

        BackTestReport predictionWalkForward = walkForwardBackTestService.run(fromInclusive, toExclusive);
        steps.add(new WorkflowStep("PREDICTION_WALK_FORWARD_BACKTEST", stepStatus(predictionWalkForward.status()),
                "Evaluates persisted pre-kickoff predictions with historical outcomes matured using a conservative lag."));

        boolean limited = !"OK".equals(coverage.status())
                || !"OK".equals(dataQuality.status())
                || !readinessGate.seasons().stream().allMatch(season -> season.warnings().isEmpty())
                || !"OK".equals(teamForm.status())
                || !"OK".equals(predictionWalkForward.status());
        return new AnalyticsWorkflowReport(Instant.now(), fromInclusive, toExclusive,
                limited ? "COMPLETED_WITH_LIMITATIONS" : "COMPLETED",
                steps, coverage, dataQuality, readiness, teamForm, predictionWalkForward, readinessGate);
    }

    private boolean hasBlockingCoverageFindings(DataCoverageAuditReport report, boolean goalsBaseline) {
        return report.findings().stream()
                .filter(finding -> "CRITICAL".equalsIgnoreCase(finding.severity()))
                .anyMatch(finding -> !(goalsBaseline
                        && FINISHED_MATCHES_WITHOUT_SCORES.equals(finding.code())));
    }

    private boolean hasBlockingDataQualityFindings(DataQualityValidationReport report, boolean goalsBaseline) {
        return report.findings().stream()
                .filter(finding -> "CRITICAL".equalsIgnoreCase(finding.severity()))
                .anyMatch(finding -> !(goalsBaseline
                        && FINISHED_MATCH_MISSING_SCORE.equals(finding.code())));
    }

    private String auditStepStatus(String status) {
        return "OK".equalsIgnoreCase(status) ? "COMPLETED" : "COMPLETED_WITH_LIMITATIONS";
    }

    private String readinessMessage(ReadinessReport report) {
        long warningCount = report.seasons().stream()
                .mapToLong(season -> season.warnings().size()).sum();
        List<String> blockers = new ArrayList<>(report.issues());
        report.seasons().stream()
                .filter(season -> !season.issues().isEmpty())
                .limit(5)
                .map(season -> season.league() + " " + season.season() + ": "
                        + String.join(",", season.issues()))
                .forEach(blockers::add);
        return "profile=" + report.profile()
                + ", ready=" + report.ready()
                + ", warnings=" + warningCount
                + (blockers.isEmpty() ? "" : ", blockers=" + String.join("; ", blockers));
    }

    private String stepStatus(String status) {
        return "OK".equals(status) ? "COMPLETED" : "COMPLETED_WITH_LIMITATIONS";
    }
}
