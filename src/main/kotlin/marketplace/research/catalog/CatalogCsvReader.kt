package marketplace.research.catalog

import org.apache.commons.csv.CSVFormat
import org.apache.commons.csv.CSVRecord
import org.springframework.stereotype.Component
import java.math.BigDecimal
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate
import java.util.UUID

class InvalidCatalogException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

/** Streams the catalog CSV row by row, so file size does not affect memory use. */
@Component
class CatalogCsvReader {

    fun forEachRow(file: Path, action: (CatalogRow) -> Unit) {
        Files.newBufferedReader(file).use { reader ->
            FORMAT.parse(reader).use { parser ->
                val missing = COLUMNS - parser.headerNames.toSet()
                if (missing.isNotEmpty()) throw InvalidCatalogException("Missing CSV columns: $missing")
                for (record in parser) action(parse(record))
            }
        }
    }

    private fun parse(record: CSVRecord): CatalogRow {
        if (!record.isConsistent) {
            throw InvalidCatalogException("CSV record ${record.recordNumber}: wrong number of columns (${record.size()})")
        }

        fun <T> column(name: String, convert: (String) -> T): T = try {
            convert(record.get(name))
        } catch (e: RuntimeException) {
            throw InvalidCatalogException("CSV record ${record.recordNumber}, column $name: ${e.message}", e)
        }

        fun required(name: String) = column(name) { it.also { require(it.isNotBlank()) { "must not be blank" } } }
        fun optional(name: String) = column(name) { it.ifBlank { null } }
        fun boolean(name: String) = column(name) { it.lowercase().toBooleanStrict() }
        fun decimal(name: String) = column(name) { BigDecimal(it) }

        return CatalogRow(
            productId = column("product_id", UUID::fromString),
            appKey = required("marketplace_app_key"),
            name = required("marketplace_app_name"),
            vendorName = required("vendor_name"),
            summary = optional("summary"),
            tagLine = optional("tag_line"),
            categories = column("category_name_list", ListColumn::parse),
            publiclyVisible = boolean("publicly_visible"),
            installCount = column("install_count") { BigDecimal(it).longValueExact() },
            downloadCount = column("download_count") { BigDecimal(it).longValueExact() },
            reviewCount = column("number_of_reviews") { BigDecimal(it).intValueExact() },
            averageStars = decimal("average_stars"),
            reviewScore = decimal("review_score"),
            versionNumber = required("version_number"),
            hosting = required("app_software_hosting"),
            parentSoftware = column("parent_software_list", ListColumn::parse),
            paymentModel = required("supported_payment_model"),
            versionStatus = required("version_status"),
            releasedAt = column("released_at") { if (it.isBlank()) null else LocalDate.parse(it) },
            isBeta = boolean("is_beta"),
            isSupported = boolean("is_supported"),
            isConnect = boolean("is_connect"),
            isAutoUpdate = boolean("is_auto_update_strategy_available"),
        )
    }

    companion object {
        private val FORMAT = CSVFormat.RFC4180.builder().setHeader().setSkipHeaderRecord(true).get()

        val COLUMNS = listOf(
            "is_beta", "summary", "tag_line", "is_connect", "product_id", "released_at", "vendor_name",
            "is_supported", "review_score", "average_stars", "install_count", "download_count", "version_number",
            "version_status", "publicly_visible", "number_of_reviews", "category_name_list", "marketplace_app_key",
            "app_software_hosting", "marketplace_app_name", "parent_software_list", "supported_payment_model",
            "is_auto_update_strategy_available",
        )
    }
}
