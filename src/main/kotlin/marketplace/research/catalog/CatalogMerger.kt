package marketplace.research.catalog

import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.time.LocalDate

/** Compares the staged file with the current data, records the differences and applies them. */
@Component
class CatalogMerger(private val jdbc: JdbcClient) {

    /** [previousDate] is the last imported snapshot, or null for the first import, which logs no changes. */
    fun merge(runId: Long, snapshotDate: LocalDate, previousDate: LocalDate?) {
        if (previousDate != null) logExistingAppChanges(runId, previousDate)
        upsertApps(snapshotDate)
        if (previousDate != null) logAddedApps(runId, snapshotDate)

        findVersionDifferences()
        if (previousDate != null) logVersionChanges(runId, snapshotDate)
        applyVersionDifferences()

        insertMetrics(snapshotDate)
    }

    private fun logExistingAppChanges(runId: Long, previousDate: LocalDate) {
        // last_seen = previousDate means the app was in the previous file, so it is logged as missing only once.
        jdbc.sql(
            """
            INSERT INTO change_log (import_run_id, product_id, change_type)
            SELECT :runId, a.product_id, CASE WHEN n.product_id IS NULL THEN 'APP_MISSING' ELSE 'APP_RETURNED' END
            FROM app a LEFT JOIN new_app n USING (product_id)
            WHERE (n.product_id IS NULL AND a.last_seen = :previousDate)
               OR (n.product_id IS NOT NULL AND a.last_seen < :previousDate)
            """,
        ).param("runId", runId).param("previousDate", previousDate).update()

        jdbc.sql(
            """
            INSERT INTO change_log (import_run_id, product_id, change_type, field, old_value, new_value)
            SELECT :runId, a.product_id, 'APP_CHANGED', f.field, f.old_value, f.new_value
            FROM app a JOIN new_app n USING (product_id)
            CROSS JOIN LATERAL (VALUES
              ('app_key', a.app_key, n.app_key),
              ('name', a.name, n.name),
              ('vendor_name', a.vendor_name, n.vendor_name),
              ('summary', a.summary, n.summary),
              ('tag_line', a.tag_line, n.tag_line),
              ('categories', a.categories::text, n.categories::text),
              ('publicly_visible', a.publicly_visible::text, n.publicly_visible::text)
            ) f(field, old_value, new_value)
            WHERE f.old_value IS DISTINCT FROM f.new_value
            """,
        ).param("runId", runId).update()
    }

    private fun upsertApps(snapshotDate: LocalDate) {
        jdbc.sql(
            """
            INSERT INTO app (product_id, app_key, name, vendor_name, summary, tag_line, categories, publicly_visible,
              first_seen, last_seen)
            SELECT product_id, app_key, name, vendor_name, summary, tag_line, categories, publicly_visible,
              :snapshotDate, :snapshotDate
            FROM new_app
            ON CONFLICT (product_id) DO UPDATE SET
              app_key = excluded.app_key, name = excluded.name, vendor_name = excluded.vendor_name,
              summary = excluded.summary, tag_line = excluded.tag_line, categories = excluded.categories,
              publicly_visible = excluded.publicly_visible, last_seen = excluded.last_seen
            """,
        ).param("snapshotDate", snapshotDate).update()
    }

    private fun logAddedApps(runId: Long, snapshotDate: LocalDate) {
        jdbc.sql(
            """
            INSERT INTO change_log (import_run_id, product_id, change_type)
            SELECT :runId, product_id, 'APP_ADDED' FROM app WHERE first_seen = :snapshotDate
            """,
        ).param("runId", runId).param("snapshotDate", snapshotDate).update()
    }

    private fun findVersionDifferences() {
        // Versions of apps missing from the file are kept, like the apps themselves.
        jdbc.sql(
            """
            CREATE TEMP TABLE removed_version ON COMMIT DROP AS
            SELECT v.* FROM app_version v
            WHERE EXISTS (SELECT 1 FROM new_app a WHERE a.product_id = v.product_id)
              AND NOT EXISTS (SELECT 1 FROM new_version o WHERE $SAME_VERSION)
            """,
        ).update()
        jdbc.sql(
            """
            CREATE TEMP TABLE added_version ON COMMIT DROP AS
            SELECT v.* FROM new_version v
            WHERE NOT EXISTS (SELECT 1 FROM app_version o WHERE $SAME_VERSION)
            """,
        ).update()
        jdbc.sql("ANALYZE removed_version").update()
        jdbc.sql("ANALYZE added_version").update()
    }

    private fun logVersionChanges(runId: Long, snapshotDate: LocalDate) {
        // One removed and one added row with the same key is an edit. Anything else is ambiguous,
        // because version numbers can repeat, so it is logged as separate removals and additions.
        jdbc.sql(
            """
            CREATE TEMP TABLE edited_version ON COMMIT DROP AS
            SELECT product_id, hosting, version_number
            FROM (SELECT product_id, hosting, version_number, 1 AS removed, 0 AS added FROM removed_version
                  UNION ALL
                  SELECT product_id, hosting, version_number, 0, 1 FROM added_version) d
            GROUP BY product_id, hosting, version_number
            HAVING sum(removed) = 1 AND sum(added) = 1
            """,
        ).update()

        jdbc.sql(
            """
            INSERT INTO change_log (import_run_id, product_id, change_type, hosting, version_number, field,
              old_value, new_value)
            SELECT :runId, product_id, 'VERSION_CHANGED', hosting, version_number, f.field, f.old_value, f.new_value
            FROM edited_version
            JOIN removed_version r USING (product_id, hosting, version_number)
            JOIN added_version a USING (product_id, hosting, version_number)
            CROSS JOIN LATERAL (VALUES
              ('parent_software', r.parent_software::text, a.parent_software::text),
              ('payment_model', r.payment_model, a.payment_model),
              ('version_status', r.version_status, a.version_status),
              ('released_at', r.released_at::text, a.released_at::text),
              ('is_beta', r.is_beta::text, a.is_beta::text),
              ('is_supported', r.is_supported::text, a.is_supported::text),
              ('is_connect', r.is_connect::text, a.is_connect::text),
              ('is_auto_update', r.is_auto_update::text, a.is_auto_update::text)
            ) f(field, old_value, new_value)
            WHERE f.old_value IS DISTINCT FROM f.new_value
            """,
        ).param("runId", runId).update()

        // APP_ADDED already covers the versions of new apps.
        jdbc.sql(
            """
            INSERT INTO change_log (import_run_id, product_id, change_type, hosting, version_number, old_value, new_value)
            SELECT :runId, d.product_id, d.change_type, d.hosting, d.version_number, d.old_value, d.new_value
            FROM (
              SELECT product_id, hosting, version_number, 'VERSION_REMOVED' AS change_type,
                (to_jsonb(r) - 'id' - 'product_id')::text AS old_value, NULL AS new_value
              FROM removed_version r
              UNION ALL
              SELECT product_id, hosting, version_number, 'VERSION_ADDED',
                NULL, (to_jsonb(a) - 'product_id')::text
              FROM added_version a
            ) d
            JOIN app USING (product_id)
            WHERE app.first_seen < :snapshotDate
              AND NOT EXISTS (SELECT 1 FROM edited_version e
                WHERE (e.product_id, e.hosting, e.version_number) = (d.product_id, d.hosting, d.version_number))
            """,
        ).param("runId", runId).param("snapshotDate", snapshotDate).update()
    }

    private fun applyVersionDifferences() {
        jdbc.sql("DELETE FROM app_version v USING removed_version r WHERE v.id = r.id").update()
        jdbc.sql(
            """
            INSERT INTO app_version (product_id, version_number, hosting, parent_software, payment_model,
              version_status, released_at, is_beta, is_supported, is_connect, is_auto_update)
            SELECT product_id, version_number, hosting, parent_software, payment_model, version_status, released_at,
              is_beta, is_supported, is_connect, is_auto_update
            FROM added_version
            """,
        ).update()
    }

    private fun insertMetrics(snapshotDate: LocalDate) {
        jdbc.sql(
            """
            INSERT INTO app_metrics (product_id, snapshot_date, install_count, download_count, review_count,
              average_stars, review_score)
            SELECT product_id, :snapshotDate, install_count, download_count, review_count, average_stars, review_score
            FROM new_app
            """,
        ).param("snapshotDate", snapshotDate).update()
    }

    private companion object {
        const val SAME_VERSION = """
            (o.product_id, o.hosting, o.version_number, o.parent_software, o.payment_model, o.version_status,
             o.is_beta, o.is_supported, o.is_connect, o.is_auto_update)
          = (v.product_id, v.hosting, v.version_number, v.parent_software, v.payment_model, v.version_status,
             v.is_beta, v.is_supported, v.is_connect, v.is_auto_update)
            AND o.released_at IS NOT DISTINCT FROM v.released_at"""
    }
}
