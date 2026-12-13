package app.plait.backup

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PersonalFormatTest {
    @Test
    fun rowEncodingPreservesNullsBlobsAndExactIntegers() {
        val photo = byteArrayOf(0, 127, -1)
        val fields = mapOf("data1" to "\"Ada\"\n雪", "nullable" to null, "date" to Long.MAX_VALUE)
        val encoded = PersonalFormat.rowsToJson(listOf(fields + ("photo" to photo), emptyMap()))

        val (row, empty) = PersonalFormat.jsonToRows(encoded)
        assertEquals(fields, row - "photo")
        assertArrayEquals(photo, row["photo"] as ByteArray)
        assertEquals(emptyMap<String, Any?>(), empty)
    }

    @Test
    fun absentAndEmptyRowListsDecodeAsEmpty() {
        for (text in listOf(null, "", "[]")) {
            assertEquals(emptyList<Map<String, Any?>>(), PersonalFormat.jsonToRows(text))
        }
    }

    @Test
    fun numericFieldsAcceptExactLegacyNumbersAndDropInvalidValues() {
        val values = mapOf(
            "min" to "-9.223372036854775808e18",
            "max" to "9223372036854775807.0",
            "tooSmall" to "-9223372036854775809",
            "tooLarge" to "9223372036854775808.0",
            "fraction" to 1.5,
            "nan" to Double.NaN,
            "missing" to null,
            "unknown" to "discard",
        )
        assertEquals(mapOf("min" to Long.MIN_VALUE, "max" to Long.MAX_VALUE, "missing" to null),
            PersonalFormat.sanitize(values, emptySet(), values.keys - "unknown"))
    }

    @Test
    fun providerIdsAllowTrailingSlashAndQueryButRejectOverflow() {
        assertEquals(Long.MAX_VALUE, PersonalFormat.idOf("content://sms/${Long.MAX_VALUE}/?ignored=/42"))
        assertNull(PersonalFormat.idOf("content://sms/9223372036854775808"))
        assertNull(PersonalFormat.idOf("content://sms/?id=42"))
        assertNull(PersonalFormat.idOf(null))
    }
}
