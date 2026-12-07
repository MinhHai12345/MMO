package com.mmo.module.fb.analytics.service.impl;

import com.mmo.module.fb.analytics.service.AnalyticsDataReadinessService;
import com.mmo.module.fb.analytics.service.AnalyticsReadinessGate;
import com.mmo.module.fb.analytics.service.AnalyticsReadinessGate.ReadinessDecision;
import com.mmo.module.fb.analytics.service.AnalyticsWorkflowService;
import com.mmo.module.fb.analytics.service.DataCoverageAuditService;
import com.mmo.module.fb.analytics.service.DataQualityValidationService;
import com.mmo.module.fb.analytics.service.TeamFormBackTestService;
import com.mmo.module.fb.analytics.service.WalkForwardBackTestService;
import com.mmo.module.fb.analytics.service.AnalyticsWorkflowService.AnalyticsWorkflowReport;
import com.mmo.module.fb.analytics.service.AnalyticsWorkflowService.WorkflowStep;
import com.mmo.module.fb.analytics.service.DataCoverageAuditService.DataCoverageAuditReport;
import com.mmo.module.fb.analytics.service.DataQualityValidationService.DataQualityValidationReport;
import com.mmo.module.fb.analytics.service.TeamFormBackTestService.TeamFormBackTestReport;
import com.mmo.module.fb.analytics.service.WalkForwardBackTestService.BackTestReport;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

@Service
@RequiredArgsConstructor
public class AnalyticsWorkflowServiceImpl implements AnalyticsWorkflowService {
    private static final String GOALS_BASELINE = "GOALS_BASELINE";
    private static final String FINISHED_MATCHES_WITHOUT_SCORES = "FINISHED_MATCHES_WITHOUT_SCORES";
    private static final String FINISHED_MATCH_MISSING_SCORE = "FINISHED_MATCH_MISSING_SCORE";

    private final DataCoverageAuditService coverageAuditService;
    private final DataQualityValidationService dataQualityValidationService;
    private final AnalyticsDataReadinessService readinessService;
    private final AnalyticsReadinessGate readinessGate;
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
        ReadinessDecision readinessDecision = readinessGate.evaluateReadiness(coverage);
        var readiness = readinessService.getReadiness();

        boolean goalsBaseline = GOALS_BASELINE.equalsIgnoreCase(readinessDecision.profile());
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
                readinessDecision.ready() ? "COMPLETED" : "FAILED",
                readinessMessage(readinessDecision)));

        boolean blocked = blockingCoverage || blockingDataQuality || duplicateFixtures || !readinessDecision.ready();
        if (blocked) {
            steps.add(new WorkflowStep("TEAM_FORM_BACKTEST", "SKIPPED",
                    "Resolve blocking data-quality or active-season readiness findings before evaluating the model."));
            steps.add(new WorkflowStep("PREDICTION_WALK_FORWARD_BACKTEST", "SKIPPED",
                    "Resolve blocking data-quality or active-season readiness findings before evaluating persisted predictions."));
            return new AnalyticsWorkflowReport(Instant.now(), fromInclusive, toExclusive,
                    "BLOCKED_DATA_QUALITY", steps, coverage, dataQuality, readiness, null, null, readinessDecision);
        }

        TeamFormBackTestReport teamForm = teamFormBackTestService.run(fromInclusive, toExclusive);
        steps.add(new WorkflowStep("TEAM_FORM_BACKTEST", stepStatus(teamForm.status()),
                "Evaluates the point-in-time team-form baseline across eligible finished fixtures in [from, to)."));

        BackTestReport predictionWalkForward = walkForwardBackTestService.run(fromInclusive, toExclusive);
        steps.add(new WorkflowStep("PREDICTION_WALK_FORWARD_BACKTEST", stepStatus(predictionWalkForward.status()),
                "Evaluates persisted pre-kickoff predictions with historical outcomes matured using a conservative lag."));

        boolean limited = !"OK".equals(coverage.status())
                || !"OK".equals(dataQuality.status())
                || !readinessDecision.warnings().isEmpty()
                || !"OK".equals(teamForm.status())
                || !"OK".equals(predictionWalkForward.status());
        return new AnalyticsWorkflowReport(Instant.now(), fromInclusive, toExclusive,
                limited ? "COMPLETED_WITH_LIMITATIONS" : "COMPLETED",
                steps, coverage, dataQuality, readiness, teamForm, predictionWalkForward, readinessDecision);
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

    private String readinessMessage(ReadinessDecision report) {
        return "profile=" + report.profile()
                + ", ready=" + report.ready()
                + ", warnings=" + report.warnings().size()
                + (report.blockers().isEmpty() ? ""
                : ", blockers=" + String.join("; ", report.blockers()));
    }

    private String stepStatus(String status) {
        return "OK".equals(status) ? "COMPLETED" : "COMPLETED_WITH_LIMITATIONS";
    }
}
