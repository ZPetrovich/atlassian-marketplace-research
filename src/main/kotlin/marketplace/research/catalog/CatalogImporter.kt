package marketplace.research.catalog

import org.slf4j.LoggerFactory
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import java.nio.file.Files
import java.nio.file.Path
import java.security.DigestInputStream
import java.security.MessageDigest
import java.time.LocalDate
import java.util.HexFormat

sealed interface ImportResult {
    data class Imported(val runId: Long, val rowsRead: Int, val rowsLoaded: Int) : ImportResult
    data object AlreadyImported : ImportResult
}

@Service
class CatalogImporter(
    private val reader: CatalogCsvReader,
    private val runs: ImportRunRepository,
    private val staging: CatalogStaging,
    private val merger: CatalogMerger,
    private val jdbc: JdbcClient,
    private val transaction: TransactionTemplate,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** Imports one snapshot in a single transaction. Files must be imported in date order. */
    fun import(file: Path): ImportResult {
        val snapshotDate = snapshotDate(file)
        val sha256 = sha256(file)
        val previous = runs.latestSuccessful()

        if (previous != null && previous.snapshotDate == snapshotDate && previous.fileSha256 == sha256) {
            log.info("{} is already imported, nothing to do", file.fileName)
            return ImportResult.AlreadyImported
        }
        require(previous == null || snapshotDate > previous.snapshotDate) {
            "Files must be imported in date order: ${file.fileName} is not newer than ${previous?.snapshotDate}"
        }

        val runId = runs.start(file.fileName.toString(), sha256, snapshotDate)
        try {
            val result = transaction.execute {
                val rowsRead = staging.load { write -> reader.forEachRow(file, write) }
                if (rowsRead == 0) throw InvalidCatalogException("The file has no rows")
                val inconsistent = staging.countInconsistentApps()
                if (inconsistent > 0) log.warn("{} apps have details that differ between rows; used the first row", inconsistent)

                merger.merge(runId, snapshotDate, previous?.snapshotDate)

                val rowsLoaded = jdbc.sql("SELECT count(*) FROM new_version").query(Int::class.java).single()
                runs.succeed(runId, rowsRead, rowsLoaded)
                ImportResult.Imported(runId, rowsRead, rowsLoaded)
            }
            log.info("Imported {}: {} rows read, {} versions after removing duplicates", file.fileName, result.rowsRead, result.rowsLoaded)
            return result
        } catch (e: Exception) {
            runs.fail(runId, e.message ?: e.javaClass.name)
            throw e
        }
    }

    private fun snapshotDate(file: Path): LocalDate {
        val date = DATE.find(file.fileName.toString())?.value
        requireNotNull(date) { "The file name needs a date, e.g. catalog-2026-12-29.csv: ${file.fileName}" }
        return LocalDate.parse(date)
    }

    private fun sha256(file: Path): String {
        val digest = MessageDigest.getInstance("SHA-256")
        DigestInputStream(Files.newInputStream(file), digest).use { it.copyTo(java.io.OutputStream.nullOutputStream()) }
        return HexFormat.of().formatHex(digest.digest())
    }

    private companion object {
        val DATE = Regex("""\d{4}-\d{2}-\d{2}""")
    }
}
