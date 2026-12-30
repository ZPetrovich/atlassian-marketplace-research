package marketplace.research.catalog

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class ListColumnTest {
    @Test
    fun `reads JSON arrays inside a Python list, sorted and without duplicates`() {
        assertThat(ListColumn.parse("""['["jira","confluence"]']""")).containsExactly("confluence", "jira")
        assertThat(ListColumn.parse("""['["b"]', '["a","b"]']""")).containsExactly("a", "b")
    }

    @Test
    fun `reads quotes, commas and brackets inside values`() {
        assertThat(ListColumn.parse("""["[\"It's\"]"]""")).containsExactly("It's")
        assertThat(ListColumn.parse("""['["a, [b]"]']""")).containsExactly("a, [b]")
    }

    @ParameterizedTest
    @ValueSource(strings = ["", " ", "[]", "['[]']"])
    fun `reads empty lists`(raw: String) {
        assertThat(ListColumn.parse(raw)).isEmpty()
    }

    @ParameterizedTest
    @ValueSource(strings = ["jira", "[jira]", "['[\"jira\"]", "['oops']", "['\\x41']"])
    fun `rejects anything else`(raw: String) {
        assertThatThrownBy { ListColumn.parse(raw) }.isInstanceOf(RuntimeException::class.java)
    }
}
