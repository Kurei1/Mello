package com.mealbooker.app.data.log

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MelloLoggerSanitizeTest {

    @Test
    fun `redacts key-value credential and token assignments`() {
        val raw = "login attempt password=SuperSecret123! passwd:abc pwd=xyz token:tok_999 apikey=key123 api_key=key456 secret=s1"
        val cleaned = MelloLogger.sanitize(raw)

        assertFalse(cleaned.contains("SuperSecret123!"))
        assertFalse(cleaned.contains("abc"))
        assertFalse(cleaned.contains("xyz"))
        assertFalse(cleaned.contains("tok_999"))
        assertFalse(cleaned.contains("key123"))
        assertFalse(cleaned.contains("key456"))
        assertFalse(cleaned.contains("s1"))
        assertTrue(cleaned.contains("[REDACTED]"))
    }

    @Test
    fun `redacts jwt supabase github tokens ticket ids and UN codes`() {
        val fakeJwt = "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.signaturepart"
        val raw = "auth authorization=Bearer\t$fakeJwt sb_publishable_testKey_12345 ghp_AbCdEf123456 " +
            "TICKET:abcdef|extra code=UN202612030098"
        val cleaned = MelloLogger.sanitize(raw)

        assertFalse(cleaned.contains("eyJhbGciOi"))
        assertFalse(cleaned.contains("sb_publishable_testKey_12345"))
        assertFalse(cleaned.contains("ghp_AbCdEf123456"))
        assertFalse(cleaned.contains("TICKET:abcdef"))
        assertFalse(cleaned.contains("UN202612030098"))
    }

    @Test
    fun `preserves non-sensitive Arabic booking diagnostics and strips carriage returns`() {
        val raw = "date='الخميس 3 ديسمبر' meal='غداء' rest='الاقامة الجامعية عين الباي 15'\r\n"
        val cleaned = MelloLogger.sanitize(raw)

        assertEquals(
            "date='الخميس 3 ديسمبر' meal='غداء' rest='الاقامة الجامعية عين الباي 15'\n",
            cleaned
        )
    }
}
