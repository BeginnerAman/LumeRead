package com.lumeread.app

import com.lumeread.app.pdf.NormalizedRect
import com.lumeread.app.pdf.PageCropMeta
import com.lumeread.app.pdf.PdfAnnotationParser
import com.lumeread.app.pdf.PdfLink
import com.lumeread.app.pdf.PdfLinkHitTester
import com.lumeread.app.pdf.PdfLinkTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfLinkParserAndHitTestTest {

    private val samplePdf = """
        %PDF-1.4
        1 0 obj
        << /Type /Catalog /Pages 2 0 R >>
        endobj
        2 0 obj
        << /Type /Pages /Kids [3 0 R 4 0 R] /Count 2 >>
        endobj
        3 0 obj
        << /Type /Page /Parent 2 0 R /MediaBox [0 0 600 800] /Annots [5 0 R 6 0 R 7 0 R] >>
        endobj
        4 0 obj
        << /Type /Page /Parent 2 0 R /MediaBox [0 0 600 800] >>
        endobj
        5 0 obj
        << /Type /Annot /Subtype /Link /Rect [60 700 300 760] /A << /S /URI /URI (https://github.com/BeginnerAman/LumeRead) >> >>
        endobj
        6 0 obj
        << /Type /Annot /Subtype /Link /Rect [60 500 240 540] /A << /S /GoTo /D [4 0 R /Fit] >> >>
        endobj
        7 0 obj
        << /Type /Annot /Subtype /Link /Rect [60 300 200 340] /A << /S /URI /URI (javascript:alert\(1\)) >> >>
        endobj
        %%EOF
    """.trimIndent().toByteArray(Charsets.ISO_8859_1)

    @Test
    fun extractsSafeExternalAndInternalLinksAndDropsDangerousOnes() {
        val map = PdfAnnotationParser.parseLinks(samplePdf)
        val page0Links = map[0]
        assertNotNull(page0Links)
        // Dangerous javascript: URI must be dropped -> only 2 links remain
        assertEquals(2, page0Links!!.size)

        val external = page0Links.first { it.target is PdfLinkTarget.ExternalUri }
        assertEquals(
            "https://github.com/BeginnerAman/LumeRead",
            (external.target as PdfLinkTarget.ExternalUri).url
        )
        // Rect [60 700 300 760] inside [0 0 600 800] -> left=0.1, top=0.05, right=0.5, bottom=0.125
        assertEquals(0.1f, external.bounds.left, 0.005f)
        assertEquals(0.05f, external.bounds.top, 0.005f)
        assertEquals(0.5f, external.bounds.right, 0.005f)
        assertEquals(0.125f, external.bounds.bottom, 0.005f)

        val internal = page0Links.first { it.target is PdfLinkTarget.InternalPage }
        assertEquals(1, (internal.target as PdfLinkTarget.InternalPage).pageIndex)
    }

    @Test
    fun hitTesterHandlesZoomPanAndMarginCropAccurately() {
        val link = PdfLink(
            bounds = NormalizedRect(0.2f, 0.2f, 0.6f, 0.4f),
            target = PdfLinkTarget.ExternalUri("https://example.com")
        )
        // Zoomed 2x, panned (-100, -50). Content point (300, 300) appears on screen at (500, 550)
        val (cx, cy) = PdfLinkHitTester.invertZoom(500f, 550f, scaleFactor = 2f, panX = -100f, panY = -50f)
        assertEquals(300f, cx, 0.01f)
        assertEquals(300f, cy, 0.01f)

        // With crop keeping [0.1..0.9] horizontally & [0.1..0.9] vertically:
        // visual (0.5, 0.25) -> uncropped (0.5, 0.3) -> hits link!
        val crop = PageCropMeta(leftRatio = 0.1f, topRatio = 0.1f, widthRatio = 0.8f, heightRatio = 0.8f)
        val hit = PdfLinkHitTester.findLinkAt(listOf(link), 500f, 250f, 1000f, 1000f, crop)
        assertNotNull(hit)

        val miss = PdfLinkHitTester.findLinkAt(listOf(link), 50f, 50f, 1000f, 1000f, crop)
        assertNull(miss)
    }

    @Test
    fun normalizesRotatedPdfRects() {
        val rect = floatArrayOf(0f, 0f, 100f, 200f)
        val media = floatArrayOf(0f, 0f, 500f, 1000f)
        val r0 = PdfLinkHitTester.normalizePdfRect(rect, media, 0)!!
        assertEquals(0.0f, r0.left, 0.001f)
        assertEquals(0.8f, r0.top, 0.001f)
        assertEquals(0.2f, r0.right, 0.001f)
        assertEquals(1.0f, r0.bottom, 0.001f)

        val r180 = PdfLinkHitTester.normalizePdfRect(rect, media, 180)!!
        assertEquals(0.8f, r180.left, 0.001f)
        assertEquals(0.0f, r180.top, 0.001f)
        assertEquals(1.0f, r180.right, 0.001f)
        assertEquals(0.2f, r180.bottom, 0.001f)
    }

    @Test
    fun malformedOrEmptyInputReturnsEmptyMapWithoutCrashing() {
        assertTrue(PdfAnnotationParser.parseLinks(ByteArray(0)).isEmpty())
        assertTrue(PdfAnnotationParser.parseLinks("not a pdf at all".toByteArray()).isEmpty())
        assertTrue(PdfAnnotationParser.parseLinks("%PDF-1.4\n1 0 obj\n<< /Broken".toByteArray()).isEmpty())
        assertNull(PdfAnnotationParser.safeInflate(byteArrayOf(1, 2, 3, 4)))
    }
}
