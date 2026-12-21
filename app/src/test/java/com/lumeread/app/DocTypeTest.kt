package com.lumeread.app.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DocTypeTest {

    @Test
    fun detectsSupportedExtensionsCaseInsensitive() {
        assertEquals(DocType.PDF, DocType.fromFileName("Report.PDF"))
        assertEquals(DocType.MD, DocType.fromFileName("README.md"))
        assertEquals(DocType.MD, DocType.fromFileName("notes.MARKDOWN"))
        assertEquals(DocType.MD, DocType.fromFileName("guide.mdown"))
        assertEquals(DocType.TXT, DocType.fromFileName("todo.txt"))
        assertEquals(DocType.TXT, DocType.fromFileName("server.LOG"))
        assertEquals(DocType.ZIP, DocType.fromFileName("docs-bundle.zip"))
    }

    @Test
    fun handlesPathsAndUnsupportedNames() {
        assertEquals(DocType.MD, DocType.fromFileName("/storage/emulated/0/Download/my.doc.md"))
        assertEquals(DocType.PDF, DocType.fromFileName("C:\\Users\\Demo\\file.pdf"))
        assertNull(DocType.fromFileName("noextension"))
        assertNull(DocType.fromFileName(".md"))
        assertNull(DocType.fromFileName("photo.png"))
        assertNull(DocType.fromFileName("   "))
        assertNull(DocType.fromFileName(null))
    }

    @Test
    fun detectsMimeTypesSafely() {
        assertEquals(DocType.PDF, DocType.fromMimeType("application/pdf"))
        assertEquals(DocType.MD, DocType.fromMimeType("text/markdown; charset=utf-8"))
        assertEquals(DocType.TXT, DocType.fromMimeType("text/plain; charset=UTF-8"))
        assertEquals(DocType.ZIP, DocType.fromMimeType("application/x-zip-compressed"))
        assertNull(DocType.fromMimeType("image/png"))
        assertNull(DocType.fromMimeType(null))
    }
}
