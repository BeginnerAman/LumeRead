package com.lumeread.app

import com.lumeread.app.pdf.PdfAnnotationParser
import com.lumeread.app.pdf.PdfLinkTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale

class PdfAntiHangTest {

    @Test
    fun parsesLinksInHuge20MbPdfViaSeekWithoutLoadingFullFile() {
        val tempFile = File.createTempFile("lumeread_20mb_test", ".pdf")
        try {
            val offsets = ArrayList<Long>()
            val out = ByteArrayOutputStream()
            fun writeObj(objNum: Int, body: String) {
                offsets.add(out.size().toLong())
                out.write("$objNum 0 obj\n$body\nendobj\n".toByteArray(Charsets.ISO_8859_1))
            }

            out.write("%PDF-1.4\n".toByteArray(Charsets.ISO_8859_1))
            writeObj(1, "<< /Type /Catalog /Pages 2 0 R >>")
            writeObj(2, "<< /Type /Pages /Kids [3 0 R] /Count 1 >>")
            writeObj(3, "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 600 800] /Annots [4 0 R] >>")
            writeObj(4, "<< /Type /Annot /Subtype /Link /Rect [60 700 300 760] /A << /S /URI /URI (https://github.com/BeginnerAman/LumeRead) >> >>")

            // Write object 5 header to file, then stream 20 MB of binary image-like payload directly to disk
            val obj5Offset = out.size().toLong()
            offsets.add(obj5Offset)
            tempFile.outputStream().buffered().use { fos ->
                fos.write(out.toByteArray())
                val noiseChunk = ByteArray(1024 * 1024) { i -> ((i * 31) and 0xFF).toByte() }
                val totalNoiseBytes = 20 * 1024 * 1024
                fos.write("5 0 obj\n<< /Length $totalNoiseBytes >>\nstream\n".toByteArray(Charsets.ISO_8859_1))
                repeat(20) { fos.write(noiseChunk) }
                fos.write("\nendstream\nendobj\n".toByteArray(Charsets.ISO_8859_1))

                fos.flush()
                val xrefOffset = tempFile.length()
                val xref = buildString {
                    append("xref\n")
                    append("0 ${offsets.size + 1}\n")
                    append("0000000000 65535 f \n")
                    for (off in offsets) {
                        append(String.format(Locale.US, "%010d 00000 n \n", off))
                    }
                    append("trailer\n<< /Size ${offsets.size + 1} /Root 1 0 R >>\n")
                    append("startxref\n$xrefOffset\n%%EOF\n")
                }
                fos.write(xref.toByteArray(Charsets.ISO_8859_1))
            }

            assertTrue(tempFile.length() > 20L * 1024 * 1024)

            val startNs = System.nanoTime()
            val links = PdfAnnotationParser.parseLinksFromFile(tempFile)
            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L

            assertTrue("Expected fast seek-based parse (<1500ms), took ${elapsedMs}ms", elapsedMs < 1500L)
            val page0 = links[0]
            assertNotNull(page0)
            assertEquals(1, page0!!.size)
            assertEquals(
                "https://github.com/BeginnerAman/LumeRead",
                (page0[0].target as PdfLinkTarget.ExternalUri).url
            )
        } finally {
            tempFile.delete()
        }
    }

    @Test
    fun respectsImmediateCancellationAndOversizedInMemoryCap() {
        val sample = "%PDF-1.4\n1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n%%EOF".toByteArray()
        assertTrue(PdfAnnotationParser.parseLinks(sample, isCancelled = { true }).isEmpty())

        // In-memory linear parser refuses > 4 MB arrays immediately
        val oversized = ByteArray(PdfAnnotationParser.MAX_PDF_BYTES + 1)
        assertTrue(PdfAnnotationParser.parseLinks(oversized).isEmpty())
    }
}
