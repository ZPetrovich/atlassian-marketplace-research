package marketplace.research.catalog

import org.apache.commons.csv.CSVFormat
import org.apache.commons.csv.CSVPrinter
import java.nio.file.Files
import java.nio.file.Path

const val APP_A = "00000000-0000-0000-0000-00000000000a"
const val APP_B = "00000000-0000-0000-0000-00000000000b"

private val DEFAULTS = mapOf(
    "is_beta" to "False", "summary" to "A summary", "tag_line" to "A tag line", "is_connect" to "False",
    "product_id" to APP_A, "released_at" to "2025-01-01", "vendor_name" to "Vendor", "is_supported" to "True",
    "review_score" to "3.5", "average_stars" to "4", "install_count" to "100", "download_count" to "200",
    "version_number" to "1.0.0", "version_status" to "APPROVED", "publicly_visible" to "True",
    "number_of_reviews" to "5", "category_name_list" to """['["Design","Content"]']""",
    "marketplace_app_key" to "app-a", "app_software_hosting" to "CLOUD", "marketplace_app_name" to "App A",
    "parent_software_list" to """['["confluence"]']""", "supported_payment_model" to "FREE",
    "is_auto_update_strategy_available" to "False",
)

fun row(vararg overrides: Pair<String, String>): Map<String, String> {
    require(overrides.all { it.first in DEFAULTS }) { "unknown column" }
    return DEFAULTS + overrides
}

fun rowB(vararg overrides: Pair<String, String>) =
    row("product_id" to APP_B, "marketplace_app_key" to "app-b", "marketplace_app_name" to "App B", *overrides)

fun Path.writeCatalog(date: String, vararg rows: Map<String, String>): Path {
    val file = resolve("catalog-$date.csv")
    Files.newBufferedWriter(file).use { out ->
        val printer = CSVPrinter(out, CSVFormat.RFC4180)
        printer.printRecord(CatalogCsvReader.COLUMNS)
        rows.forEach { row -> printer.printRecord(CatalogCsvReader.COLUMNS.map(row::getValue)) }
    }
    return file
}
