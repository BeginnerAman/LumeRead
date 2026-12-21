package com.lumeread.app

import com.lumeread.app.pdf.PdfAnnotationParser
import com.lumeread.app.pdf.PdfLinkTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.Deflater

class PdfObjStmParserTest {

    private fun deflate(data: ByteArray): ByteArray {
        val deflater = Deflater()
        deflater.setInput(data)
        deflater.finish()
        val buf = ByteArray(1024)
        val out = ByteArrayOutputStream()
        while (!deflater.finished()) {
            val n = deflater.deflate(buf)
            out.write(buf, 0, n)
        }
        deflater.end()
        return out.toByteArray()
    }

    @Test
    fun extractsLinksFromFlateCompressedObjStm() {
        val obj5 = "<< /Type /Annot /Subtype /Link /Rect [60 700 300 760] /A << /S /URI /URI (https://example.org/objstm) >> >>"
        val header = "5 0 "
        val streamPlain = (header + obj5).toByteArray(Charsets.ISO_8859_1)
        val compressed = deflate(streamPlain)

        val baos = ByteArrayOutputStream()
        val prefix = "%PDF-1.5\n" +
            "1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n" +
            "2 0 obj\n<< /Type /Pages /Kids [3 0 R] /Count 1 >>\nendobj\n" +
            "3 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 600 800] /Annots [5 0 R] >>\nendobj\n" +
            "4 0 obj\n<< /Type /ObjStm /N 1 /First ${header.length} /Filter /FlateDecode /Length ${compressed.size} >>\nstream\n"
        baos.write(prefix.toByteArray(Charsets.ISO_8859_1))
        baos.write(compressed)
        baos.write("\nendstream\nendobj\n%%EOF\n".toByteArray(Charsets.ISO_8859_1))

        val linksMap = PdfAnnotationParser.parseLinks(baos.toByteArray())
        val page0 = linksMap[0]
        assertNotNull(page0)
        assertEquals(1, page0!!.size)
        val target = page0[0].target as PdfLinkTarget.ExternalUri
        assertEquals("https://example.org/objstm", target.url)
    }
}
