# Evidence-Driven AI Agent for B2B Market Research

An autonomous research system that discovers business opportunities in the Atlassian Marketplace, analyzes customer pain points and competitor offerings, and produces evidence-backed opportunity assessments.

Built with a custom agent loop, tool orchestration, evaluation pipelines, cost controls, and observable execution.

## Status

Milestone 1: import the Atlassian Marketplace product catalog (CSV) into PostgreSQL and record what changed between files. Downloading, reviews, prices and the AI agent are not built yet.

## Run it

You need Java 21 and Docker.

```bash
cp .env.example .env      # set your own password
docker compose up -d --wait

./gradlew bootRun --args='--import.file=samples/catalog-2026-01-01.csv'
./gradlew bootRun --args='--import.file=samples/catalog-2026-01-02.csv'
```

The files in `samples/` are fake. Put your own files in `data/`, which git ignores. File names need a date, e.g. `data/catalog-2026-12-29.csv`, and files must be imported in date order, one per day.

Run the tests, which start their own PostgreSQL, with `./gradlew build`.

## Tables

| Table | Contents |
|---|---|
| `app` | One row per app, with its latest details |
| `app_version` | Versions with hosting, products and payment model |
| `app_metrics` | Installs, downloads, ratings and review counts per file date |
| `change_log` | What changed in each import |
| `import_run` | Each import, its row counts and status |

Payment model by version for one app:

```sql
SELECT v.released_at, v.version_number, v.hosting, v.payment_model
FROM app_version v JOIN app a USING (product_id)
WHERE a.app_key = 'com.example.app1'
ORDER BY v.released_at NULLS FIRST;
```

Changes in the latest import:

```sql
SELECT a.name, c.change_type, c.version_number, c.field, c.old_value, c.new_value
FROM change_log c JOIN app a USING (product_id)
WHERE c.import_run_id = (SELECT max(id) FROM import_run WHERE status = 'SUCCESS');
```

## How it works

- The CSV is streamed into a temporary table, compared with the current data, and applied in one transaction. A failed import leaves the old data unchanged.
- The first import is the starting point, so changes are logged from the second file on.
- Apps missing from a newer file are kept. `app.last_seen` shows when they were last present.
- Exact duplicate rows are dropped.

## Limitations

- The catalog has no version ID, and version numbers can repeat within an app. An ambiguous edit is logged as `VERSION_REMOVED` plus `VERSION_ADDED`.
- Some versions have no release date, so the date of a switch to paid may be unknown.
- The catalog has no release notes, prices or review texts.
- Atlassian's [Marketplace Terms](https://www.atlassian.com/licensing/marketplace/termsofuse) (§6.3) restrict bulk data collection. Check that your use is allowed before importing or publishing real data.
