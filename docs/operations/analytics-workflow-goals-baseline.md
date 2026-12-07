# Analytics workflow and GOALS_BASELINE readiness

## Why this exists

The application has two analytics entry points:

- `GET /api/fb/analytics/workflow?from=<ISO-8601>&to=<ISO-8601>`
- The durable football workflow coordinated by `FootballWorkflowCoordinator`.

Both must apply the configured readiness profile. The read-only analytics workflow must not reintroduce the old global rule that every finished fixture in every historical season must have a score.

## GOALS_BASELINE

The default MVP profile permits historical seasons to contain finished fixtures without scores. Those rows remain visible as audit findings and limitations, but they are not used as scored observations by the goals-based model.

The configured readiness gate remains responsible for blocking an active season when its finished-score coverage falls below `MMO_WORKFLOW_MIN_SCORE_COVERAGE` (default 95%). Critical identity/data issues such as duplicate fixtures, team collisions, invalid counters, and other critical validation findings continue to block evaluation.

Missing xG, team statistics, standings and statistics snapshots remain warnings for the goals-only baseline.

## FULL_ANALYTICS

When `MMO_WORKFLOW_READINESS_PROFILE=FULL_ANALYTICS`, historical missing scores and advanced-data coverage requirements remain blocking. This profile is intended for a later stage after the selected competitions have reliable advanced-data coverage.

## Workflow response

The analytics workflow response retains the raw coverage and data-quality reports so operators can see all findings. It also adds `readinessGate`, containing:

- `profile`: active readiness profile.
- `ready`: whether configured blocking requirements are satisfied.
- `blockers`: findings that stop backtests.
- `warnings`: non-blocking findings with league-season context.

A raw audit can therefore report `CRITICAL` for historical missing scores while the workflow still proceeds under `GOALS_BASELINE`. The audit is not rewritten or suppressed; only the workflow's gate decision is profile-aware.

## Operational check

Run a bounded historical window:

```http
GET /api/fb/analytics/workflow?from=2025-08-01T00:00:00Z&to=2026-06-01T00:00:00Z
```

Expected behavior:

- Historical score gaps alone: backtests run and the workflow reports `COMPLETED_WITH_LIMITATIONS`.
- Current-season score coverage below the configured threshold: workflow reports `BLOCKED_DATA_QUALITY`.
- Duplicate fixtures or other critical data-quality findings: workflow reports `BLOCKED_DATA_QUALITY`.
- Under `FULL_ANALYTICS`, historical score gaps remain blocking.

This endpoint is read-only; it does not repair fixtures, write predictions, or mutate analytics records.
