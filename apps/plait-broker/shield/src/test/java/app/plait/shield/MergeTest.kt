package app.plait.shield

import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MergeTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun readsHostsAliasesAndPlainDomainsWithComments() {
        assertEquals(listOf("ads.example", "tracker.example"),
            Merge.names("  ::1\tADS.EXAMPLE. Tracker.Example localhost # ignored.example"))
        assertEquals(listOf("plain.example"), Merge.names("Plain.Example. # comment"))
        for (line in listOf("", "# comment", "0.0.0.0", "localhost.localdomain",
            "192.0.2.1 ads.example", "https://ads.example/path", "one.example two.example")) {
            assertTrue(line, Merge.names(line).isEmpty())
        }
    }

    @Test fun enforcesTheMaximumDomainLength() {
        val limit = listOf(63, 63, 63, 61).joinToString(".") { "a".repeat(it) }
        assertTrue(Merge.isName(limit))
        assertFalse(Merge.isName(limit + "a"))
        assertFalse(Merge.isName(""))
    }

    @Test fun mergesDeduplicatesAndRoundTripsHostsWithoutAllowedSubdomains() {
        val first = fetched("first", "0.0.0.0 ADS.example keep.example x.keep.example\n")
        val second = fetched("second", "ads.example.\nnotkeep.example\nx.y.keep.example\n")
        val names = Merge.merge(listOf(first, second), setOf("keep.example"))
        assertEquals(setOf("ads.example", "notkeep.example"), names)

        val out = ByteArrayOutputStream()
        Merge.write(names, listOf(first.list, second.list), setOf("keep.example", "not a name"), out)
        val lines = out.toString(Charsets.UTF_8.name()).lines()
        assertEquals("# Shield: first, second", lines.first())
        assertEquals("# plait-allow keep.example", lines[1])
        assertEquals(1, lines.count { it.startsWith("# plait-allow") })
        assertEquals(names, lines.flatMap(Merge::names).toSet())
    }

    @Test fun mergePreservesNameOrderWithEmptyExactAndAncestorAllowLists() {
        val first = fetched("first", "# ignored.example\n0.0.0.0 ADS.example a.keep.example keep.example\ninvalid name\n")
        val second = fetched("second", "ads.example.\nx.a.keep.example\nnotkeep.example\n")
        val inputs = listOf(first, second)
        for (allow in listOf(emptySet(), HashSet<String>(), setOf("a.keep.example"), setOf("keep.example"))) {
            // Reference: walk the allow-list suffixes for every parsed name before inserting it.
            val expected = HashSet<String>(inputs.sumOf { it.list.approxEntries } * 4 / 3)
            for (input in inputs) {
                input.file.forEachLine { line ->
                    Merge.names(line).forEach { name ->
                        if (!Merge.allowed(name, allow)) expected.add(name)
                    }
                }
            }
            assertEquals(expected.toList(), Merge.merge(inputs, allow).toList())
        }
    }

    @Test fun cacheSignatureIsIndependentOfListAndAllowSetOrder() {
        val a = fetched("a", "ads.example")
        val b = fetched("b", "tracker.example")
        assertEquals(
            ListCache.signature(listOf(a, b), linkedSetOf("one.example", "two.example")),
            ListCache.signature(listOf(b, a), linkedSetOf("two.example", "one.example")),
        )
    }

    private fun fetched(id: String, body: String): ListCache.Fetched {
        val list = Blocklist(id, id, "", "https://example.test", "", 1)
        val file = folder.newFile(id).apply { writeText(body) }
        return ListCache.Fetched(list, file, ListCache.sha256(file), changed = true, note = null)
    }
}
