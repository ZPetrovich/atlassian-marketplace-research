package marketplace.research.catalog

import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import java.nio.file.Path

/** Runs one import at startup when `--import.file=...` is given. */
@Component
@ConditionalOnProperty("import.file")
class ImportCommand(
    private val importer: CatalogImporter,
    @param:Value("\${import.file}") private val file: String,
) : ApplicationRunner {
    override fun run(args: ApplicationArguments) {
        importer.import(Path.of(file))
    }
}
