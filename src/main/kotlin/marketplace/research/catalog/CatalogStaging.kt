package marketplace.research.catalog

import org.postgresql.PGConnection
import org.postgresql.copy.PGCopyOutputStream
import org.springframework.jdbc.core.ConnectionCallback
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component

/** Bulk-loads rows into temporary tables that live until the surrounding transaction ends. */
@Component
class CatalogStaging(private val jdbc: JdbcTemplate) {

    /** [produce] receives a function that writes one row. Returns the number of rows written. */
    fun load(produce: ((CatalogRow) -> Unit) -> Unit): Int {
        jdbc.execute(
            """
            CREATE TEMP TABLE staging (
              row_no int, product_id uuid, app_key text, name text, vendor_name text, summary text, tag_line text,
              categories text[], publicly_visible boolean, install_count bigint, download_count bigint,
              review_count int, average_stars numeric, review_score numeric, version_number text, hosting text,
              parent_software text[], payment_model text, version_status text, released_at date, is_beta boolean,
              is_supported boolean, is_connect boolean, is_auto_update boolean
            ) ON COMMIT DROP
            """,
        )
        val count = jdbc.execute(ConnectionCallback { connection ->
            var rowNo = 0
            val copy = PGCopyOutputStream(connection.unwrap(PGConnection::class.java), "COPY staging FROM STDIN (FORMAT csv)")
            copy.bufferedWriter().use { out ->
                produce { row -> out.append(csvLine(++rowNo, row)) }
            }
            rowNo
        })

        // App details repeat on every version row, so the first row represents the app.
        jdbc.execute(
            """
            CREATE TEMP TABLE new_app ON COMMIT DROP AS
            SELECT DISTINCT ON (product_id) product_id, app_key, name, vendor_name, summary, tag_line, categories,
              publicly_visible, install_count, download_count, review_count, average_stars, review_score
            FROM staging ORDER BY product_id, row_no
            """,
        )
        jdbc.execute(
            """
            CREATE TEMP TABLE new_version ON COMMIT DROP AS
            SELECT DISTINCT product_id, version_number, hosting, parent_software, payment_model, version_status,
              released_at, is_beta, is_supported, is_connect, is_auto_update
            FROM staging
            """,
        )
        jdbc.execute("ANALYZE new_app")
        jdbc.execute("ANALYZE new_version")
        return count
    }

    /** Apps whose repeated details differ between rows, which would make "the first row" a guess. */
    fun countInconsistentApps(): Int = jdbc.queryForObject(
        """
        SELECT count(*) FROM (
          SELECT product_id FROM (
            SELECT DISTINCT product_id, app_key, name, vendor_name, summary, tag_line, categories, publicly_visible,
              install_count, download_count, review_count, average_stars, review_score
            FROM staging
          ) d GROUP BY product_id HAVING count(*) > 1
        ) x
        """,
        Int::class.java,
    )!!

    private fun csvLine(rowNo: Int, row: CatalogRow): String = with(row) {
        listOf(
            rowNo, productId, appKey, name, vendorName, summary, tagLine, arrayLiteral(categories), publiclyVisible,
            installCount, downloadCount, reviewCount, averageStars, reviewScore, versionNumber, hosting,
            arrayLiteral(parentSoftware), paymentModel, versionStatus, releasedAt, isBeta, isSupported, isConnect,
            isAutoUpdate,
        ).joinToString(",", postfix = "\n") { value ->
            // In COPY's CSV format an unquoted empty field is NULL.
            if (value == null) "" else "\"" + value.toString().replace("\"", "\"\"") + "\""
        }
    }

    private fun arrayLiteral(values: List<String>) = values.joinToString(",", "{", "}") {
        "\"" + it.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
    }
}
