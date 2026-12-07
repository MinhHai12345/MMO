package com.mmo.module.fb.workflow.application.service;

import com.mmo.module.fb.analytics.service.DataCoverageAuditService;
import com.mmo.module.fb.domain.match.repository.MatchStatisticsSourceSnapshotRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DataReadinessGateServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-07T03:00:00Z");

    @Mock
    private DataCoverageAuditService coverageAuditService;

    @Mock
    private MatchStatisticsSourceSnapshotRepository snapshotRepository;

    @InjectMocks
    private DataReadinessGateService readinessGateService;

    @BeforeEach
    void configureDefaults() {
        ReflectionTestUtils.setField(readinessGateService, "profileName", "GOALS_BASELINE");
        ReflectionTestUtils.setField(readinessGateService, "minimumScoreCoverage", 0.95);
        ReflectionTestUtils.setField(readinessGateService, "minimumXgCoverage", 0.80);
        ReflectionTestUtils.setField(readinessGateService, "minimumTeamStatisticsCoverage", 0.80);
        ReflectionTestUtils.setField(readinessGateService, "maximumSnapshotAgeHours", 72L);
    }

    @Test
    void goalsBaselineDoesNotBlockOnMissingXgTeamStatisticsOrStatisticsSnapshot() {
        when(coverageAuditService.runAudit()).thenReturn(auditReport(
                season(20, 20, 0, 0.0), List.of()));

        DataReadinessGateService.ReadinessReport report = readinessGateService.evaluateAt(NOW);

        assertTrue(report.ready());
        assertTrue(report.issues().isEmpty());
        DataReadinessGateService.SeasonReadiness season = report.seasons().get(0);
        assertTrue(season.issues().isEmpty());
        assertTrue(season.warnings().contains("NO_STANDINGS"));
        assertTrue(season.warnings().contains("INSUFFICIENT_XG_COVERAGE"));
        assertTrue(season.warnings().contains("INSUFFICIENT_TEAM_STATISTICS_COVERAGE"));
        assertTrue(season.warnings().contains("STALE_OR_MISSING_STATISTICS_SNAPSHOT"));
        assertFalse(season.fresh());
    }

    @Test
    void analyticsReadinessPortReturnsConfiguredProfileAndWarnings() {
        DataCoverageAuditService.DataCoverageAuditReport audit = auditReport(
                season(20, 20, 0, 0.0), List.of());

        var decision = readinessGateService.evaluateReadiness(audit);

        assertEquals("GOALS_BASELINE", decision.profile());
        assertTrue(decision.ready());
        assertFalse(decision.warnings().isEmpty());
        assertTrue(decision.blockers().isEmpty());
    }

    @Test
    void goalsBaselineBlocksWhenFinishedScoreCoverageIsBelowThreshold() {
        when(coverageAuditService.runAudit()).thenReturn(auditReport(
                season(20, 18, 0, 0.0), List.of()));

        DataReadinessGateService.ReadinessReport report = readinessGateService.evaluateAt(NOW);

        assertFalse(report.ready());
        assertTrue(report.seasons().get(0).issues().contains("INSUFFICIENT_SCORE_COVERAGE"));
    }

    @Test
    void goalsBaselineDoesNotBlockOnHistoricalScoreGapsWhenCurrentSeasonIsReady() {
        DataCoverageAuditService.AuditFinding missingHistoricalScores =
                new DataCoverageAuditService.AuditFinding(
                        "CRITICAL", "FINISHED_MATCHES_WITHOUT_SCORES",
                        "Historical finished fixtures are missing scores.", 2, "Premier League 2024");
        when(coverageAuditService.runAudit()).thenReturn(auditReport(
                season(false, 20, 18, 0, 0.0), List.of(missingHistoricalScores)));

        DataReadinessGateService.ReadinessReport report = readinessGateService.evaluateAt(NOW);

        assertTrue(report.ready());
        assertTrue(report.issues().isEmpty());
        assertTrue(report.seasons().get(0).issues().isEmpty());
        assertTrue(report.seasons().get(0).warnings().contains("INSUFFICIENT_HISTORICAL_SCORE_COVERAGE"));
        assertTrue(report.seasons().get(0).warnings().contains("FINISHED_MATCHES_MISSING_SCORES"));
    }

    @Test
    void goalsBaselineBlocksOnCriticalDuplicateFixtureFinding() {
        DataCoverageAuditService.AuditFinding duplicate = new DataCoverageAuditService.AuditFinding(
                "CRITICAL", "DUPLICATE_FIXTURE_GROUPS",
                "Duplicate fixture signatures exist.", 1, "Premier League 2026");
        when(coverageAuditService.runAudit()).thenReturn(auditReport(
                season(20, 20, 0, 0.0), List.of(duplicate)));

        DataReadinessGateService.ReadinessReport report = readinessGateService.evaluateAt(NOW);

        assertFalse(report.ready());
        assertTrue(report.issues().contains("CRITICAL_DATA_QUALITY:DUPLICATE_FIXTURE_GROUPS"));
    }

    @Test
    void fullAnalyticsProfileRequiresAdvancedCoverageAndFreshStatisticsSnapshot() {
        ReflectionTestUtils.setField(readinessGateService, "profileName", "FULL_ANALYTICS");
        when(coverageAuditService.runAudit()).thenReturn(auditReport(
                season(20, 20, 0, 0.0), List.of()));

        DataReadinessGateService.ReadinessReport report = readinessGateService.evaluateAt(NOW);

        assertFalse(report.ready());
        List<String> issues = report.seasons().get(0).issues();
        assertTrue(issues.contains("INSUFFICIENT_XG_COVERAGE"));
        assertTrue(issues.contains("INSUFFICIENT_TEAM_STATISTICS_COVERAGE"));
        assertTrue(issues.contains("STALE_OR_MISSING_STATISTICS_SNAPSHOT"));
    }

    @Test
    void noActiveSeasonsBlocksBothProfiles() {
        when(coverageAuditService.runAudit()).thenReturn(auditReport(null, List.of()));

        DataReadinessGateService.ReadinessReport report = readinessGateService.evaluateAt(NOW);

        assertFalse(report.ready());
        assertEquals(List.of("NO_ACTIVE_SEASONS"), report.issues());
    }

    @Test
    void unsupportedReadinessProfileIsRejected() {
        ReflectionTestUtils.setField(readinessGateService, "profileName", "UNKNOWN");

        IllegalStateException exception = assertThrows(IllegalStateException.class,
                () -> readinessGateService.evaluateAt(NOW));

        assertTrue(exception.getMessage().contains("profile"));
    }

    private DataCoverageAuditService.SeasonCoverage season(
            long finishedMatches, long finishedWithScores, long finishedWithXg,
            double teamStatisticsCoverage) {
        return season(true, finishedMatches, finishedWithScores, finishedWithXg, teamStatisticsCoverage);
    }

    private DataCoverageAuditService.SeasonCoverage season(
            boolean current, long finishedMatches, long finishedWithScores, long finishedWithXg,
            double teamStatisticsCoverage) {
        List<String> issues = finishedWithScores < finishedMatches
                ? List.of("FINISHED_MATCHES_MISSING_SCORES", "NO_STANDINGS")
                : List.of("NO_STANDINGS");
        return new DataCoverageAuditService.SeasonCoverage(
                1L, "Premier League", "2026", current,
                20, finishedMatches, finishedWithScores,
                finishedMatches - finishedWithScores, finishedWithXg,
                0, 0, 0, 0, 0, 20L, 0, 0, "OK",
                List.of(),
                List.of(new DataCoverageAuditService.PersistedResourceCoverage(
                        "TEAM_STATISTICS", 0, 0, teamStatisticsCoverage)),
                issues);
    }

    private DataCoverageAuditService.DataCoverageAuditReport auditReport(
            DataCoverageAuditService.SeasonCoverage season,
            List<DataCoverageAuditService.AuditFinding> findings) {
        List<DataCoverageAuditService.SeasonCoverage> seasons =
                season == null ? List.of() : List.of(season);
        long finished = season == null ? 0 : season.finishedMatches();
        long scored = season == null ? 0 : season.finishedWithScores();
        long withXg = season == null ? 0 : season.finishedWithXg();
        return new DataCoverageAuditService.DataCoverageAuditReport(
                NOW,
                findings.stream().anyMatch(finding -> "CRITICAL".equals(finding.severity())) ? "CRITICAL" : "OK",
                new DataCoverageAuditService.Totals(
                        1, 1, 0, seasons.size(), seasons.size(), 2, 0,
                        20, finished, scored, finished - scored,
                        withXg, finished - withXg, 0, 0, 0, 0, 0, 0),
                new DataCoverageAuditService.ProviderCoverage(
                        "FOOTBALL_DATA", "FOOTBALL_DATA", "FOOTBALL_DATA",
                        "FOOTBALL_DATA", Map.of()),
                seasons,
                findings);
    }
}
