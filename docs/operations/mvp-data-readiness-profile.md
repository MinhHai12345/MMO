# MVP data-readiness profile

The first product MVP is a goals-based football analysis pipeline. It must be able to produce useful, evidence-backed analysis from finished match scores without waiting for complete xG, advanced team statistics, or provider statistics snapshots.

## Profiles

Configure the profile with `MMO_WORKFLOW_READINESS_PROFILE`:

| Profile | Purpose | Blocking requirements |
|---|---|---|
| `GOALS_BASELINE` | MVP and first controlled release | Active season scope, critical coverage findings, and configured finished-score coverage |
| `FULL_ANALYTICS` | Later release when advanced source coverage is reliable | Goals baseline requirements plus xG coverage, persisted team-statistics coverage, standings/season audit issues, and statistics snapshot freshness |

The default is `GOALS_BASELINE`.

## GOALS_BASELINE behavior

The readiness gate blocks on:

- No active league-season data available to the audit.
- Duplicate fixture signatures and other critical identity findings.
- Finished-score coverage below `mmo.workflow.readiness.minimum-score-coverage` in a current season that has finished matches.

The following remain visible as per-season warnings and do not stop the goals-based model:

- Missing or incomplete standings.
- Missing xG coverage.
- Missing persisted team-match statistics.
- Missing, stale, or future-dated match-statistics snapshots.
- Historical seasons with incomplete score coverage (the baseline reads only valid scored matches from history).
- Seasons without fixtures or without finished matches yet.

A season with no finished matches is not treated as a score-coverage failure. The model may still use eligible historical matches from other seasons; model-level sample checks remain responsible for returning insufficient data when history is genuinely inadequate.

## FULL_ANALYTICS behavior

Set `MMO_WORKFLOW_READINESS_PROFILE=FULL_ANALYTICS` only after the selected competitions and seasons meet the advanced-data requirements. In this profile, low score coverage in historical seasons, missing finished scores, xG/team-statistics gaps, standings issues, and statistics snapshot freshness remain blocking.

## Operational sequence

1. Run the normal core/active-season ingestion workflow.
2. Inspect `GET /api/fb/analytics/data-coverage-audit`.
3. Inspect `GET /api/fb/analytics/data-quality-validation`.
4. Run the walk-forward backtest for a completed historical window and compare the model against the historical baseline.
5. Inspect a scheduled match with `GET /api/fb/analytics/matches/{matchId}/pre-match-analysis`.
6. Generate content in draft/review mode. Do not enable automatic live publishing until the analysis and claims have been reviewed.

## Content source lineage

The production-plan endpoint includes persisted match-level field provenance when available:

- provider and dataset key;
- canonical field key;
- provider observation timestamp and local fetch timestamp.

This lineage is contextual evidence only. It is deliberately not marked as claim-level verification: editors must associate each content claim with the relevant source field before a claim can be marked verified. Missing lineage is reported as a warning and does not silently turn an unverified claim into a verified one.

## Configuration

- `MMO_WORKFLOW_READINESS_PROFILE`: `GOALS_BASELINE` (default) or `FULL_ANALYTICS`.
- `MMO_WORKFLOW_MIN_SCORE_COVERAGE`: default `0.95`.
- `MMO_WORKFLOW_MIN_XG_COVERAGE`: default `0.80`.
- `MMO_WORKFLOW_MIN_TEAM_STATS_COVERAGE`: default `0.80`.
- `MMO_WORKFLOW_MAX_SNAPSHOT_AGE_HOURS`: default `72`.

No database schema change is required. The report keeps blockers in `issues` and non-blocking gaps in `warnings` so operators can distinguish a safe MVP run from incomplete advanced-data coverage.


## Claim-level source verification

The editor can attach exact match-field sources to each stored evidence claim:

`POST /api/fb/content/workflows/drafts/{draftId}/claim-source-verifications`

The request identifies the editor and supplies each claim text with one or more canonical `fieldKeys`. Claim text must exactly match an evidence item stored on that draft, and every selected field must exist in the provenance records for the same match.

- `editorConfirmed=false` records `SOURCE_ATTACHED`; this means traceability is established, not factual correctness.
- `editorConfirmed=true` records `VERIFIED` only when all linked sources have both source-observation and local-fetch timestamps. This is an explicit editor assertion, not an automated truth determination.
- Every change is appended to `fb_content_draft_versions` as `CLAIM_SOURCE_REVIEW`; no new table or schema migration is required.
- A draft with evidence claims cannot transition to `APPROVED` until every evidence claim has a `VERIFIED` record with at least one source.


## Content publication readiness gate

The publication boundary evaluates a persisted draft before publication creation, approval, or dry-run:

`GET /api/fb/content/workflows/drafts/{draftId}/publication-readiness`

The readiness report includes editorial and generation states, quality decision, evidence-claim coverage, verified-claim count, and structured blockers/warnings.

Publication is permitted only when:
- The draft is editorially `APPROVED`.
- Generation and quality decisions are present and are not blocked or failed.
- The persisted quality blocker snapshot exists and contains no blockers.
- Every stored evidence claim has a `VERIFIED` claim-level record.
- Every verified claim has an editor identity, verification timestamp, and at least one source with field key, dataset, provider, source-observation timestamp, and fetch timestamp.

The same readiness service is enforced by `ApprovedContentReader`, so publication creation, publication approval, and dry-run cannot bypass the gate. This remains a deterministic completeness check; it does not independently establish that the editor's factual judgment is correct.
