package com.lumeread.app

import com.lumeread.app.reader.SafeUrlValidator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SafeUrlValidatorTest {

    @Test
    fun allowsSafeHttpHttpsAndMailto() {
        assertEquals("https://example.com/docs", SafeUrlValidator.sanitizeExternalUrl("https://example.com/docs"))
        assertEquals("http://example.org/a?b=1", SafeUrlValidator.sanitizeExternalUrl("  http://example.org/a?b=1 "))
        assertEquals("mailto:hello@example.com", SafeUrlValidator.sanitizeExternalUrl("mailto:hello@example.com"))
    }

    @Test
    fun blocksDangerousSchemesAndMalformedUrls() {
        assertNull(SafeUrlValidator.sanitizeExternalUrl("javascript:alert(1)"))
        assertNull(SafeUrlValidator.sanitizeExternalUrl("JAVASCRIPT:void(0)"))
        assertNull(SafeUrlValidator.sanitizeExternalUrl("file:///etc/passwd"))
        assertNull(SafeUrlValidator.sanitizeExternalUrl("content://com.example/secret"))
        assertNull(SafeUrlValidator.sanitizeExternalUrl("intent://scan/#Intent;end"))
        assertNull(SafeUrlValidator.sanitizeExternalUrl("data:text/html,<script>alert(1)</script>"))
        assertNull(SafeUrlValidator.sanitizeExternalUrl("vbscript:msgbox(1)"))
        assertNull(SafeUrlValidator.sanitizeExternalUrl("https://example.com\r\nInjected: 1"))
        assertNull(SafeUrlValidator.sanitizeExternalUrl("https://"))
        assertNull(SafeUrlValidator.sanitizeExternalUrl("mailto:not-an-email"))
        assertNull(SafeUrlValidator.sanitizeExternalUrl(""))
    }

    @Test
    fun detectsInternalAnchors() {
        assertTrue(SafeUrlValidator.isInternalAnchor("#overview"))
        assertTrue(SafeUrlValidator.isInternalAnchor(" #hindi-शीर्षक"))
        assertFalse(SafeUrlValidator.isInternalAnchor("https://example.com#top"))
        assertFalse(SafeUrlValidator.isInternalAnchor(null))
    }
}
