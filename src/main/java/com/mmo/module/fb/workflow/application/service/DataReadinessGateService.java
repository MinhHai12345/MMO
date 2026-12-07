package com.mmo.module.fb.workflow.application.service;

import com.mmo.module.fb.analytics.service.AnalyticsReadinessGate;
import com.mmo.module.fb.analytics.service.DataCoverageAuditService;
import com.mmo.module.fb.domain.match.repository.MatchStatisticsSourceSnapshotRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

@Slf4j
@Service
@RequiredArgsConstructor
public class DataReadinessGateService implements AnalyticsReadinessGate {
    private static final String GOALS_BASELINE = "GOALS_BASELINE";
    private static final String FULL_ANALYTICS = "FULL_ANALYTICS";

    private final DataCoverageAuditService coverageAuditService;
    private final MatchStatisticsSourceSnapshotRepository snapshotRepository;

    @Value("${mmo.workflow.readiness.profile:GOALS_BASELINE}")
    private String profileName;
    @Value("${mmo.workflow.readiness.minimum-score-coverage:0.95}")
    private double minimumScoreCoverage;
    @Value("${mmo.workflow.readiness.minimum-xg-coverage:0.80}")
    private double minimumXgCoverage;
    @Value("${mmo.workflow.readiness.minimum-team-statistics-coverage:0.80}")
    private double minimumTeamStatisticsCoverage;
    @Value("${mmo.workflow.readiness.maximum-snapshot-age-hours:72}")
    private long maximumSnapshotAgeHours;

    @Transactional(readOnly = true)
    public ReadinessReport evaluate() {
        return evaluate(coverageAuditService.runAudit());
    }

    /**
     * Evaluates an already generated coverage report so callers can share one consistent
     * database snapshot across the audit and workflow readiness decisions.
     */
    @Transactional(readOnly = true)
    public ReadinessReport evaluate(DataCoverageAuditService.DataCoverageAuditReport audit) {
        if (audit == null) {
            throw new IllegalArgumentException("Coverage audit report is required.");
        }
        return evaluateAt(audit, Instant.now());
    }

    @Override
    public AnalyticsReadinessGate.ReadinessDecision evaluateReadiness(
            DataCoverageAuditService.DataCoverageAuditReport audit) {
        ReadinessReport report = evaluate(audit);
        List<String> blockers = new ArrayList<>(report.issues());
        List<String> warnings = new ArrayList<>();
        report.seasons().forEach(season -> {
            String context = season.league() + " " + season.season() + ": ";
            season.issues().forEach(issue -> blockers.add(context + issue));
            season.warnings().forEach(issue -> warnings.add(context + issue));
        });
        return new AnalyticsReadinessGate.ReadinessDecision(
                report.profile(), report.ready(), blockers, warnings);
    }

    ReadinessReport evaluateAt(Instant now) {
        return evaluateAt(coverageAuditService.runAudit(), now);
    }

    ReadinessReport evaluateAt(DataCoverageAuditService.DataCoverageAuditReport audit, Instant now) {
        validateConfiguration();
        boolean requireAdvancedData = FULL_ANALYTICS.equals(normalizedProfile());
        List<SeasonReadiness> results = new ArrayList<>();

        for (DataCoverageAuditService.SeasonCoverage season : audit.seasons()) {
            List<String> blockers = new ArrayList<>();
            List<String> warnings = new ArrayList<>();
            double scoreCoverage = ratio(season.finishedWithScores(), season.finishedMatches());
            double xgCoverage = ratio(season.finishedWithXg(), season.finishedMatches());
            double teamStatsCoverage = season.persistedResources().stream()
                    .filter(resource -> "TEAM_STATISTICS".equals(resource.resource()))
                    .mapToDouble(DataCoverageAuditService.PersistedResourceCoverage::matchCoverageRatio)
                    .findFirst().orElse(0.0);

            if (requireAdvancedData) {
                addAllDistinct(blockers, season.issues());
            } else {
                addAllDistinct(warnings, season.issues());
            }

            if (season.matches() == 0) {
                addIssue(requireAdvancedData ? blockers : warnings, "NO_FIXTURES");
            }
            if (season.finishedMatches() == 0) {
                addIssue(requireAdvancedData ? blockers : warnings, "NO_FINISHED_MATCHES");
            } else if (scoreCoverage < minimumScoreCoverage) {
                boolean scoreCoverageBlocks = requireAdvancedData || season.current();
                addIssue(scoreCoverageBlocks ? blockers : warnings,
                        scoreCoverageBlocks ? "INSUFFICIENT_SCORE_COVERAGE"
                                : "INSUFFICIENT_HISTORICAL_SCORE_COVERAGE");
            }

            if (xgCoverage < minimumXgCoverage) {
                addIssue(requireAdvancedData ? blockers : warnings, "INSUFFICIENT_XG_COVERAGE");
            }
            if (teamStatsCoverage < minimumTeamStatisticsCoverage) {
                addIssue(requireAdvancedData ? blockers : warnings, "INSUFFICIENT_TEAM_STATISTICS_COVERAGE");
            }

            Instant latestSnapshot = snapshotRepository.findLatestFetchedAtBySeasonId(season.seasonId());
            boolean fresh = latestSnapshot != null;
            String snapshotIssue = null;
            if (latestSnapshot == null) {
                snapshotIssue = season.current()
                        ? "STALE_OR_MISSING_STATISTICS_SNAPSHOT"
                        : "MISSING_STATISTICS_SNAPSHOT";
                fresh = false;
            } else if (latestSnapshot.isAfter(now)) {
                snapshotIssue = "FUTURE_STATISTICS_SNAPSHOT";
                fresh = false;
            } else if (season.current()
                    && latestSnapshot.isBefore(now.minus(Duration.ofHours(maximumSnapshotAgeHours)))) {
                snapshotIssue = "STALE_OR_MISSING_STATISTICS_SNAPSHOT";
                fresh = false;
            }
            if (snapshotIssue != null) {
                addIssue(requireAdvancedData ? blockers : warnings, snapshotIssue);
            }

            results.add(new SeasonReadiness(season.seasonId(), season.league(), season.season(),
                    season.matches(), season.finishedMatches(), season.finishedWithScores(),
                    season.finishedWithXg(), teamStatsCoverage, latestSnapshot, fresh, blockers, warnings));
        }

        List<String> reportIssues = new ArrayList<>();
        if (results.isEmpty()) {
            reportIssues.add("NO_ACTIVE_SEASONS");
        }
        audit.findings().stream()
                .filter(finding -> "CRITICAL".equalsIgnoreCase(finding.severity()))
                .filter(finding -> requireAdvancedData
                        || !"FINISHED_MATCHES_WITHOUT_SCORES".equals(finding.code()))
                .map(finding -> "CRITICAL_DATA_QUALITY:" + finding.code())
                .forEach(issue -> addIssue(reportIssues, issue));

        boolean ready = reportIssues.isEmpty()
                && results.stream().allMatch(item -> item.issues().isEmpty());
        long warningCount = results.stream().mapToLong(item -> item.warnings().size()).sum();
        log.info("Workflow data readiness evaluated: profile={} seasons={} ready={} warnings={} generatedAt={} issues={}",
                normalizedProfile(), results.size(), ready, warningCount, now, reportIssues);
        return new ReadinessReport(ready, now, results, reportIssues,
                normalizedProfile());
    }

    private void validateConfiguration() {
        String profile = normalizedProfile();
        if (!GOALS_BASELINE.equals(profile) && !FULL_ANALYTICS.equals(profile)) {
            throw new IllegalStateException("Workflow readiness profile must be GOALS_BASELINE or FULL_ANALYTICS.");
        }
        validateCoverageThreshold("minimum-score-coverage", minimumScoreCoverage);
        validateCoverageThreshold("minimum-xg-coverage", minimumXgCoverage);
        validateCoverageThreshold("minimum-team-statistics-coverage", minimumTeamStatisticsCoverage);
        if (maximumSnapshotAgeHours <= 0) {
            throw new IllegalStateException("Workflow readiness maximum-snapshot-age-hours must be greater than zero.");
        }
    }

    private String normalizedProfile() {
        return profileName == null ? "" : profileName.trim().toUpperCase(Locale.ROOT);
    }

    private void validateCoverageThreshold(String name, double value) {
        if (!Double.isFinite(value) || value < 0.0 || value > 1.0) {
            throw new IllegalStateException("Workflow readiness " + name + " must be between 0.0 and 1.0.");
        }
    }

    private void addAllDistinct(List<String> target, List<String> values) {
        if (values != null) {
            values.forEach(value -> addIssue(target, value));
        }
    }

    private void addIssue(List<String> target, String issue) {
        if (issue != null && !issue.isBlank() && !target.contains(issue)) {
            target.add(issue);
        }
    }

    private double ratio(long numerator, long denominator) {
        return denominator == 0 ? 0.0 : (double) numerator / denominator;
    }

    public record ReadinessReport(boolean ready, Instant evaluatedAt, List<SeasonReadiness> seasons,
                                  List<String> issues, String profile) {
        public ReadinessReport(boolean ready, Instant evaluatedAt, List<SeasonReadiness> seasons,
                               List<String> issues) {
            this(ready, evaluatedAt, seasons, issues, GOALS_BASELINE);
        }

        public ReadinessReport(boolean ready, Instant evaluatedAt, List<SeasonReadiness> seasons) {
            this(ready, evaluatedAt, seasons, List.of(), GOALS_BASELINE);
        }

        public ReadinessReport {
            seasons = seasons == null ? List.of() : List.copyOf(seasons);
            issues = issues == null ? List.of() : List.copyOf(issues);
            profile = profile == null || profile.isBlank()
                    ? GOALS_BASELINE : profile.trim().toUpperCase(Locale.ROOT);
        }
    }

    public record SeasonReadiness(Long seasonId, String league, String season,
                                  long fixtures, long finishedFixtures, long scoredFixtures,
                                  long fixturesWithXg, double teamStatisticsCoverage,
                                  Instant latestStatisticsSnapshotAt, boolean fresh,
                                  List<String> issues, List<String> warnings) {
        public SeasonReadiness(Long seasonId, String league, String season,
                               long fixtures, long finishedFixtures, long scoredFixtures,
                               long fixturesWithXg, double teamStatisticsCoverage,
                               Instant latestStatisticsSnapshotAt, boolean fresh,
                               List<String> issues) {
            this(seasonId, league, season, fixtures, finishedFixtures, scoredFixtures,
                    fixturesWithXg, teamStatisticsCoverage, latestStatisticsSnapshotAt,
                    fresh, issues, List.of());
        }

        public SeasonReadiness {
            issues = issues == null ? List.of() : List.copyOf(issues);
            warnings = warnings == null ? List.of() : List.copyOf(warnings);
        }
    }
}
