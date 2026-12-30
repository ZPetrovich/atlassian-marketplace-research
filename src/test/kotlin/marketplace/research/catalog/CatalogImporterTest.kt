package marketplace.research.catalog

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.testcontainers.service.connection.ServiceConnection
import org.springframework.context.annotation.Bean
import org.springframework.jdbc.core.simple.JdbcClient
import org.testcontainers.postgresql.PostgreSQLContainer
import java.nio.file.Path

@SpringBootTest
class CatalogImporterTest @Autowired constructor(
    private val importer: CatalogImporter,
    private val jdbc: JdbcClient,
) {
    @TestConfiguration(proxyBeanMethods = false)
    class Containers {
        @Bean
        @ServiceConnection
        fun postgres() = PostgreSQLContainer("postgres:17-alpine")
    }

    @TempDir
    lateinit var dir: Path

    @BeforeEach
    fun clean() {
        jdbc.sql("TRUNCATE import_run, app, app_version, app_metrics, change_log").update()
    }

    private fun import(date: String, vararg rows: Map<String, String>) = importer.import(dir.writeCatalog(date, *rows))

    private fun count(table: String) = jdbc.sql("SELECT count(*) FROM $table").query(Int::class.java).single()

    private fun changes(): List<String> = jdbc.sql(
        """
        SELECT concat_ws(' ', change_type, version_number, field, old_value, '->', new_value) FROM change_log
        WHERE change_type NOT IN ('VERSION_ADDED', 'VERSION_REMOVED')
        UNION ALL
        SELECT concat_ws(' ', change_type, version_number, coalesce(new_value, old_value)::jsonb ->> 'payment_model')
        FROM change_log WHERE change_type IN ('VERSION_ADDED', 'VERSION_REMOVED')
        ORDER BY 1
        """,
    ).query(String::class.java).list().filterNotNull()

    @Test
    fun `first import stores every app and hosting, drops exact duplicates and logs no changes`() {
        val result = import(
            "2026-01-01",
            row(), row(), row("version_number" to "0.9", "app_software_hosting" to "SERVER", "released_at" to ""),
            rowB("parent_software_list" to """['["jira"]']""", "summary" to "Tab\t\\ \"quoted\"\nБ"),
        )

        assertThat(result).isInstanceOfSatisfying(ImportResult.Imported::class.java) {
            assertThat(it.rowsRead).isEqualTo(4)
            assertThat(it.rowsLoaded).isEqualTo(3)
        }
        assertThat(count("app")).isEqualTo(2)
        assertThat(count("app_version")).isEqualTo(3)
        assertThat(count("app_metrics")).isEqualTo(2)
        assertThat(changes()).isEmpty()
        assertThat(jdbc.sql("SELECT summary FROM app WHERE app_key = 'app-b'").query(String::class.java).single())
            .isEqualTo("Tab\t\\ \"quoted\"\nБ")
        assertThat(jdbc.sql("SELECT array_to_string(categories, '|') FROM app LIMIT 1").query(String::class.java).single())
            .isEqualTo("Content|Design")
    }

    @Test
    fun `importing the same file again changes nothing`() {
        import("2026-01-01", row())
        assertThat(import("2026-01-01", row())).isEqualTo(ImportResult.AlreadyImported)
        assertThat(count("import_run")).isEqualTo(1)
        assertThat(count("app_version")).isEqualTo(1)
    }

    @Test
    fun `a newer file with the same data only adds metrics`() {
        import("2026-01-01", row(), row("version_number" to "2", "released_at" to ""))
        import("2026-01-02", row(), row("version_number" to "2", "released_at" to ""))
        assertThat(changes()).isEmpty()
        assertThat(count("app_version")).isEqualTo(2)
        assertThat(count("app_metrics")).isEqualTo(2)
    }

    @Test
    fun `logs app and version changes`() {
        import("2026-01-01", row(), row("version_number" to "1.1"))
        import(
            "2026-01-02",
            row("summary" to "New", "supported_payment_model" to "PAID_VIA_ATLASSIAN"),
            row("summary" to "New", "version_number" to "2.0", "supported_payment_model" to "PAID_VIA_ATLASSIAN"),
            rowB(),
        )
        assertThat(changes()).containsExactlyInAnyOrder(
            "APP_ADDED ->",
            "APP_CHANGED summary A summary -> New",
            "VERSION_ADDED 2.0 PAID_VIA_ATLASSIAN",
            "VERSION_CHANGED 1.0.0 payment_model FREE -> PAID_VIA_ATLASSIAN",
            "VERSION_REMOVED 1.1 FREE",
        )
        assertThat(count("app_version")).isEqualTo(3)
    }

    @Test
    fun `logs repeated version numbers as removed and added when the match is ambiguous`() {
        import("2026-01-01", row(), row("released_at" to "2025-02-02"))
        import("2026-01-02", row("supported_payment_model" to "PAID_VIA_VENDOR"))
        assertThat(changes()).containsExactlyInAnyOrder(
            "VERSION_ADDED 1.0.0 PAID_VIA_VENDOR", "VERSION_REMOVED 1.0.0 FREE", "VERSION_REMOVED 1.0.0 FREE",
        )
    }

    @Test
    fun `keeps missing apps, logs them once, and notices when they return`() {
        import("2026-01-01", row(), rowB())
        import("2026-01-02", row())
        import("2026-01-03", row())
        assertThat(changes()).containsExactly("APP_MISSING ->")
        assertThat(count("app")).isEqualTo(2)
        assertThat(count("app_version")).isEqualTo(2)

        import("2026-01-04", row(), rowB())
        assertThat(changes()).containsExactly("APP_MISSING ->", "APP_RETURNED ->")
    }

    @Test
    fun `a failed import keeps the old data and can be retried`() {
        import("2026-01-01", row())
        assertThatThrownBy { import("2026-01-02", row("summary" to "New"), row("is_beta" to "maybe")) }
            .isInstanceOf(InvalidCatalogException::class.java)

        assertThat(jdbc.sql("SELECT summary FROM app").query(String::class.java).single()).isEqualTo("A summary")
        assertThat(jdbc.sql("SELECT error FROM import_run WHERE status = 'FAILED'").query(String::class.java).single())
            .contains("is_beta")

        import("2026-01-02", row("summary" to "New"))
        assertThat(changes()).containsExactly("APP_CHANGED summary A summary -> New")
    }

    @Test
    fun `rejects older files, changed files for the same day, empty files and names without a date`() {
        import("2026-01-02", row())
        assertThatThrownBy { import("2026-01-01", row()) }.hasMessageContaining("date order")
        assertThatThrownBy { import("2026-01-02", rowB()) }.hasMessageContaining("date order")
        assertThatThrownBy { import("2026-01-03") }.hasMessageContaining("no rows")
        assertThatThrownBy { importer.import(dir.writeCatalog("latest", row())) }.hasMessageContaining("needs a date")
    }

    @Test
    fun `sample files import and show a switch to paid`() {
        importer.import(Path.of("samples/catalog-2026-01-01.csv"))
        importer.import(Path.of("samples/catalog-2026-01-02.csv"))
        assertThat(changes()).contains("VERSION_ADDED 2.0.0 PAID_VIA_ATLASSIAN", "APP_ADDED ->")
    }
}
