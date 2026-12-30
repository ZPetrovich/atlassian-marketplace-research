package marketplace.research.catalog

import tools.jackson.databind.json.JsonMapper

/**
 * Parses the catalog's list columns. They are Python lists of JSON arrays, e.g. `['["jira","confluence"]']`.
 * Values are de-duplicated and sorted, so a different order between files is not seen as a change.
 */
internal object ListColumn {
    private val json = JsonMapper.builder().build()

    fun parse(raw: String): List<String> {
        if (raw.isBlank()) return emptyList()
        return pythonStrings(raw.trim())
            .flatMap { json.readValue(it, Array<String>::class.java).asList() }
            .distinct()
            .sorted()
    }

    private fun pythonStrings(raw: String): List<String> {
        require(raw.length >= 2 && raw.first() == '[' && raw.last() == ']') { "not a list: $raw" }
        val end = raw.length - 1
        val result = mutableListOf<String>()
        var i = 1
        while (i < end) {
            val quote = raw[i++]
            if (quote == ' ' || quote == ',') continue
            require(quote == '\'' || quote == '"') { "expected a quoted string: $raw" }
            val value = StringBuilder()
            while (i < end && raw[i] != quote) {
                if (raw[i] == '\\') {
                    i++
                    // Python's repr only needs these two here; reject the rest instead of guessing.
                    require(i < end && raw[i] in "\\'\"") { "unsupported escape: $raw" }
                }
                value.append(raw[i++])
            }
            require(i < end) { "unterminated string: $raw" }
            i++
            result += value.toString()
        }
        return result
    }
}
