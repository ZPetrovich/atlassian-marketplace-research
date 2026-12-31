package marketplace.research.catalog

import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import java.time.LocalDate

data class CompletedImport(val fileSha256: String, val snapshotDate: LocalDate)

@Repository
class ImportRunRepository(private val jdbc: JdbcClient) {

    fun latestSuccessful(): CompletedImport? =
        jdbc.sql(
            """
            SELECT file_sha256, snapshot_date FROM import_run
            WHERE status = 'SUCCESS' ORDER BY snapshot_date DESC LIMIT 1
            """,
        ).query { rs, _ -> CompletedImport(
            fileSha256 = rs.getString(1),
            snapshotDate = rs.getObject(2, LocalDate::class.java)) }
            .optional()
            .orElse(null)

    fun start(fileName: String, sha256: String, snapshotDate: LocalDate): Long =
        jdbc.sql(
            """
            INSERT INTO import_run (file_name, file_sha256, snapshot_date, status, started_at)
            VALUES (:fileName, :sha256, :snapshotDate, 'RUNNING', now()) RETURNING id
            """,
        ).param("fileName", fileName)
            .param("sha256", sha256)
            .param("snapshotDate", snapshotDate)
            .query(Long::class.java)
            .single()

    fun succeed(id: Long, rowsRead: Int, rowsLoaded: Int) {
        jdbc.sql(
            """
            UPDATE import_run SET status = 'SUCCESS', rows_read = :rowsRead, rows_loaded = :rowsLoaded,
              finished_at = clock_timestamp()
            WHERE id = :id
            """,
        ).param("id", id)
            .param("rowsRead", rowsRead)
            .param("rowsLoaded", rowsLoaded)
            .update()
    }

    fun fail(id: Long, error: String) {
        jdbc.sql("UPDATE import_run SET status = 'FAILED', error = :error, finished_at = now() WHERE id = :id")
            .param("id", id)
            .param("error", error)
            .update()
    }
}
