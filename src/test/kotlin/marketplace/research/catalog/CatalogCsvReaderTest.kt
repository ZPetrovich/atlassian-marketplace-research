package marketplace.research.catalog

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate

class CatalogCsvReaderTest {
    @TempDir
    lateinit var dir: Path

    private fun read(file: Path) = buildList { CatalogCsvReader().forEachRow(file, ::add) }

    @Test
    fun `reads typed values, quoted text and blanks`() {
        val text = "Line one\nline \"two\", with comma"
        val rows = read(dir.writeCatalog("2026-01-01", row("summary" to text), row("released_at" to "", "tag_line" to "")))

        assertThat(rows[0].summary).isEqualTo(text)
        assertThat(rows[0].releasedAt).isEqualTo(LocalDate.of(2025, 1, 1))
        assertThat(rows[0].installCount).isEqualTo(100)
        assertThat(rows[0].isSupported).isTrue()
        assertThat(rows[1].releasedAt).isNull()
        assertThat(rows[1].tagLine).isNull()
    }

    @Test
    fun `names the record and column of a bad value`() {
        val file = dir.writeCatalog("2026-01-01", row(), row("install_count" to "many"))
        assertThatThrownBy { read(file) }.isInstanceOf(InvalidCatalogException::class.java)
            .hasMessageContaining("record 2").hasMessageContaining("install_count")
    }

    @Test
    fun `rejects missing columns and cut-off rows`() {
        val file = dir.resolve("bad.csv")
        Files.writeString(file, "product_id,summary\n")
        assertThatThrownBy { read(file) }.hasMessageContaining("Missing CSV columns")

        Files.writeString(file, CatalogCsvReader.COLUMNS.joinToString(",") + "\r\nFalse,cut off")
        assertThatThrownBy { read(file) }.hasMessageContaining("wrong number of columns")
    }
}
