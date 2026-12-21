package com.lumeread.app

import com.lumeread.app.data.ZipDocResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ZipDocResolverTest {

    private fun buildZip(entries: Map<String, ByteArray>): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            for ((name, data) in entries) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(data)
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }

    @Test
    fun blocksZipSlipTraversalAndInvalidPaths() {
        assertNull(ZipDocResolver.normalizeZipPath("../secret.txt"))
        assertNull(ZipDocResolver.normalizeZipPath("docs/../../etc/passwd"))
        assertNull(ZipDocResolver.normalizeZipPath("/abs/path.md"))
        assertNull(ZipDocResolver.normalizeZipPath("C:\\Windows\\system32\\a.md"))
        assertNull(ZipDocResolver.normalizeZipPath("bad\u0000name.md"))
        assertEquals("docs/img/diagram.png", ZipDocResolver.normalizeZipPath("./docs\\img/./diagram.png"))
    }

    @Test
    fun prioritizesRootReadmeAndFiltersNonDocs() {
        val zip = buildZip(
            mapOf(
                "notes/chapter1.md" to "# Ch1".toByteArray(),
                "notes/README.md" to "# Nested".toByteArray(),
                "README.md" to "# Root".toByteArray(),
                "todo.txt" to "hi".toByteArray(),
                "assets/pic.png" to byteArrayOf(1, 2, 3)
            )
        )
        val docs = ZipDocResolver.listDocEntries { ByteArrayInputStream(zip) }
        assertEquals(listOf("README.md", "notes/README.md", "notes/chapter1.md", "todo.txt"), docs)
    }

    @Test
    fun readsDocAndImageSafelyAndRejectsOversizedOrNonImage() {
        val pngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)
        val zip = buildZip(
            mapOf(
                "guide/index.md" to "# Guide ![img](../img/logo.png)".toByteArray(),
                "img/logo.png" to pngBytes,
                "evil.html" to "<script>alert(1)</script>".toByteArray()
            )
        )

        val md = ZipDocResolver.readEntryBytes({ ByteArrayInputStream(zip) }, "guide/index.md", ZipDocResolver.MAX_TEXT_BYTES)
        assertNotNull(md)
        assertEquals("guide", ZipDocResolver.parentDir("guide/index.md"))

        val img = ZipDocResolver.readImageEntry(null, { ByteArrayInputStream(zip) }, "img/logo.png")
        assertNotNull(img)
        assertEquals("image/png", img!!.mimeType)
        assertEquals(4, img.bytes.size)

        assertNull(ZipDocResolver.readImageEntry(null, { ByteArrayInputStream(zip) }, "evil.html"))
        assertNull(ZipDocResolver.readImageEntry(null, { ByteArrayInputStream(zip) }, "../img/logo.png"))
        assertNull(ZipDocResolver.readEntryBytes({ ByteArrayInputStream(zip) }, "guide/index.md", 4))
    }
}
