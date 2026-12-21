package com.lumeread.app.pdf

import com.lumeread.app.reader.SafeUrlValidator
import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.util.zip.Inflater

/**
 * Ultra-lightweight pure-Kotlin PDF link annotation parser (0 KB extra dependency).
 * Extracts `/Subtype /Link` external URIs (`/A /URI`) and internal page jumps (`/Dest`, `/GoTo`)
 * for Android 7–14 devices where `PdfRenderer.Page.getLinkContents()` (API 35) is unavailable.
 *
 * Designed with strict bounds/size caps so malformed or hostile PDFs can never crash or OOM.
 */
object PdfAnnotationParser {

    const val MAX_PDF_BYTES = 24 * 1024 * 1024 // 24 MB safety cap for link scanning
    private const val MAX_DECOMPRESSED_BYTES = 2 * 1024 * 1024
    private const val MAX_OBJSTM_COUNT = 256
    private const val MAX_PAGES_INDEXED = 5000
    private const val MAX_LINKS_PER_PAGE = 300

    private val OBJ_HEADER_REGEX = Regex("""(\d+)\s+\d+\s+obj\b""")
    private val REF_REGEX = Regex("""(\d+)\s+\d+\s+R\b""")
    private val NUM_REGEX = Regex("""-?\d+(?:\.\d+)?""")
    private val ISO_8859_1: Charset = Charsets.ISO_8859_1

    /**
     * Parses a PDF byte array into a map of `pageIndex (0-based) -> List<PdfLink>`.
     */
    fun parseLinks(pdfBytes: ByteArray): Map<Int, List<PdfLink>> {
        if (pdfBytes.isEmpty() || pdfBytes.size > MAX_PDF_BYTES) return emptyMap()
        val text = String(pdfBytes, ISO_8859_1)
        if (!text.startsWith("%PDF-") && !text.take(1024).contains("%PDF-")) return emptyMap()

        val objects = indexObjects(text, pdfBytes)
        if (objects.isEmpty()) return emptyMap()

        val pageObjIds = resolveOrderedPageIds(objects, text)
        if (pageObjIds.isEmpty()) return emptyMap()

        val pageIdToIndex = HashMap<Int, Int>(pageObjIds.size)
        pageObjIds.forEachIndexed { idx, objId -> pageIdToIndex[objId] = idx }

        val namedDests = parseNamedDests(objects, text)
        val result = HashMap<Int, List<PdfLink>>()

        for ((pageIndex, pageObjId) in pageObjIds.withIndex()) {
            val pageBody = getObjectBody(objects, text, pageObjId) ?: continue
            val mediaBox = resolveInheritedBox(objects, text, pageBody) ?: floatArrayOf(0f, 0f, 612f, 792f)
            val rotate = resolveRotate(objects, text, pageBody)

            val annotBodies = resolveAnnotBodies(objects, text, pageBody)
            if (annotBodies.isEmpty()) continue

            val links = ArrayList<PdfLink>()
            for (annot in annotBodies) {
                if (links.size >= MAX_LINKS_PER_PAGE) break
                if (!annot.contains("/Subtype") || !Regex("""/Subtype\s*/Link\b""").containsMatchIn(annot)) {
                    continue
                }
                val rectArray = extractNumberArray(annot, "/Rect") ?: continue
                val normRect = PdfLinkHitTester.normalizePdfRect(rectArray, mediaBox, rotate) ?: continue

                val target = extractTarget(objects, text, annot, pageIdToIndex, namedDests) ?: continue
                val safe = PdfLinkHitTester.validateTarget(target, pageObjIds.size) ?: continue
                links.add(PdfLink(normRect, safe))
            }

            if (links.isNotEmpty()) {
                result[pageIndex] = links
            }
        }
        return result
    }

    private data class ObjSpan(val bodyStart: Int, val bodyEnd: Int)

    private class ObjectIndex(
        private val classic: Map<Int, ObjSpan>,
        private val unpacked: Map<Int, String>
    ) {
        fun isEmpty(): Boolean = classic.isEmpty() && unpacked.isEmpty()
        val keys: Set<Int> get() = classic.keys + unpacked.keys
        fun getBody(text: String, objId: Int): String? {
            classic[objId]?.let { return text.substring(it.bodyStart, it.bodyEnd) }
            return unpacked[objId]
        }
    }

    private fun indexObjects(text: String, pdfBytes: ByteArray): ObjectIndex {
        val map = HashMap<Int, ObjSpan>()
        val len = text.length
        var match = OBJ_HEADER_REGEX.find(text)
        while (match != null) {
            val id = match.groupValues[1].toIntOrNull()
            val bodyStart = match.range.last + 1
            val endObj = text.indexOf("endobj", startIndex = bodyStart)
            if (id != null && endObj > bodyStart) {
                // Latest object definition wins (handles incremental PDF updates)
                map[id] = ObjSpan(bodyStart, endObj)
                match = OBJ_HEADER_REGEX.find(text, startIndex = (endObj + 6).coerceAtMost(len))
            } else {
                match = match.next()
            }
        }
        val unpacked = extractCompressedObjectStreams(text, pdfBytes, map)
        return ObjectIndex(map, unpacked)
    }

    /**
     * Decompresses `/Type /ObjStm` `/FlateDecode` streams used in modern PDF 1.5+ files
     * so indirect link annotations (`/Subtype /Link`) and page nodes stay readable on Android 7–14.
     */
    private fun extractCompressedObjectStreams(
        text: String,
        pdfBytes: ByteArray,
        classic: Map<Int, ObjSpan>
    ): Map<Int, String> {
        val unpacked = HashMap<Int, String>()
        var processed = 0
        for (span in classic.values) {
            if (processed >= MAX_OBJSTM_COUNT) break
            val headerEnd = text.indexOf("stream", startIndex = span.bodyStart)
            if (headerEnd < 0 || headerEnd >= span.bodyEnd) continue
            val dict = text.substring(span.bodyStart, headerEnd)
            if (!Regex("""/Type\s*/ObjStm\b""").containsMatchIn(dict)) continue
            if (!Regex("""/Filter\s*(?:\[\s*)?/FlateDecode\b""").containsMatchIn(dict)) continue

            val nCount = Regex("""/N\s+(\d+)""").find(dict)?.groupValues?.get(1)?.toIntOrNull() ?: continue
            val firstOff = Regex("""/First\s+(\d+)""").find(dict)?.groupValues?.get(1)?.toIntOrNull() ?: continue
            if (nCount <= 0 || nCount > 2000 || firstOff <= 0) continue

            var dataStart = headerEnd + 6
            if (dataStart < span.bodyEnd && text[dataStart] == '\r') dataStart++
            if (dataStart < span.bodyEnd && text[dataStart] == '\n') dataStart++
            val endStream = text.indexOf("endstream", startIndex = dataStart)
            if (endStream <= dataStart || endStream > span.bodyEnd) continue

            var dataEnd = endStream
            if (dataEnd > dataStart && text[dataEnd - 1] == '\n') dataEnd--
            if (dataEnd > dataStart && text[dataEnd - 1] == '\r') dataEnd--
            if (dataEnd <= dataStart || dataEnd > pdfBytes.size) continue

            processed++
            val inflated = safeInflate(pdfBytes.copyOfRange(dataStart, dataEnd)) ?: continue
            val stmText = String(inflated, ISO_8859_1)
            if (firstOff >= stmText.length) continue

            val headerNums = NUM_REGEX.findAll(stmText.substring(0, firstOff))
                .mapNotNull { it.value.toIntOrNull() }
                .toList()
            val pairs = minOf(nCount, headerNums.size / 2)
            for (i in 0 until pairs) {
                val objId = headerNums[i * 2]
                val relStart = firstOff + headerNums[i * 2 + 1]
                val relEnd = if (i + 1 < pairs) {
                    firstOff + headerNums[(i + 1) * 2 + 1]
                } else {
                    stmText.length
                }
                if (relStart in 0 until relEnd && relEnd <= stmText.length && !classic.containsKey(objId)) {
                    unpacked[objId] = stmText.substring(relStart, relEnd).trim()
                }
            }
        }
        return unpacked
    }

    private fun getObjectBody(objects: ObjectIndex, text: String, objId: Int): String? {
        return objects.getBody(text, objId)
    }

    private fun resolveOrderedPageIds(objects: ObjectIndex, text: String): List<Int> {
        // Locate /Root catalog -> /Pages node
        var pagesRootId: Int? = null
        val rootMatch = Regex("""/Root\s+(\d+)\s+\d+\s+R""").findAll(text).lastOrNull()
        if (rootMatch != null) {
            val catalogId = rootMatch.groupValues[1].toIntOrNull()
            val catalogBody = catalogId?.let { getObjectBody(objects, text, it) }
            pagesRootId = catalogBody?.let { extractSingleRef(it, "/Pages") }
        }

        // Fallback: find an object with /Type /Pages and no /Parent
        if (pagesRootId == null) {
            for (id in objects.keys) {
                val body = getObjectBody(objects, text, id) ?: continue
                if (Regex("""/Type\s*/Pages\b""").containsMatchIn(body) && !body.contains("/Parent")) {
                    pagesRootId = id
                    break
                }
            }
        }

        val ordered = ArrayList<Int>()
        if (pagesRootId != null) {
            val visited = HashSet<Int>()
            collectPageIds(objects, text, pagesRootId, visited, ordered)
        }

        // Fallback if tree lookup yielded nothing: keep object-id order of /Type /Page
        if (ordered.isEmpty()) {
            for (id in objects.keys.sorted()) {
                val body = getObjectBody(objects, text, id) ?: continue
                if (Regex("""/Type\s*/Page(?!\s*s)\b""").containsMatchIn(body)) {
                    ordered.add(id)
                    if (ordered.size >= MAX_PAGES_INDEXED) break
                }
            }
        }
        return ordered
    }

    private fun collectPageIds(
        objects: ObjectIndex,
        text: String,
        nodeId: Int,
        visited: MutableSet<Int>,
        out: MutableList<Int>
    ) {
        if (out.size >= MAX_PAGES_INDEXED || !visited.add(nodeId)) return
        val body = getObjectBody(objects, text, nodeId) ?: return
        val kidsContent = extractBracketContent(body, "/Kids")
        if (kidsContent != null) {
            for (m in REF_REGEX.findAll(kidsContent)) {
                val childId = m.groupValues[1].toIntOrNull() ?: continue
                collectPageIds(objects, text, childId, visited, out)
            }
        } else if (Regex("""/Type\s*/Page(?!\s*s)\b""").containsMatchIn(body)) {
            out.add(nodeId)
        }
    }

    private fun resolveInheritedBox(objects: ObjectIndex, text: String, pageBody: String): FloatArray? {
        extractNumberArray(pageBody, "/CropBox")?.let { if (it.size >= 4) return it }
        extractNumberArray(pageBody, "/MediaBox")?.let { if (it.size >= 4) return it }

        var parentId = extractSingleRef(pageBody, "/Parent")
        var guard = 0
        while (parentId != null && guard < 12) {
            guard++
            val parentBody = getObjectBody(objects, text, parentId) ?: break
            extractNumberArray(parentBody, "/CropBox")?.let { if (it.size >= 4) return it }
            extractNumberArray(parentBody, "/MediaBox")?.let { if (it.size >= 4) return it }
            parentId = extractSingleRef(parentBody, "/Parent")
        }
        return null
    }

    private fun resolveRotate(objects: ObjectIndex, text: String, pageBody: String): Int {
        Regex("""/Rotate\s+(-?\d+)""").find(pageBody)?.groupValues?.get(1)?.toIntOrNull()?.let { return it }
        var parentId = extractSingleRef(pageBody, "/Parent")
        var guard = 0
        while (parentId != null && guard < 12) {
            guard++
            val parentBody = getObjectBody(objects, text, parentId) ?: break
            Regex("""/Rotate\s+(-?\d+)""").find(parentBody)?.groupValues?.get(1)?.toIntOrNull()?.let { return it }
            parentId = extractSingleRef(parentBody, "/Parent")
        }
        return 0
    }

    private fun resolveAnnotBodies(objects: ObjectIndex, text: String, pageBody: String): List<String> {
        val directBracket = extractBracketContent(pageBody, "/Annots")
        val content = if (directBracket != null) {
            directBracket
        } else {
            val annotsRef = extractSingleRef(pageBody, "/Annots") ?: return emptyList()
            val refBody = getObjectBody(objects, text, annotsRef) ?: return emptyList()
            val s = refBody.indexOf('[')
            val e = refBody.lastIndexOf(']')
            if (s >= 0 && e > s) refBody.substring(s + 1, e) else refBody
        }

        val out = ArrayList<String>()
        // Indirect annotation objects
        for (m in REF_REGEX.findAll(content)) {
            val id = m.groupValues[1].toIntOrNull() ?: continue
            getObjectBody(objects, text, id)?.let { out.add(it) }
            if (out.size >= MAX_LINKS_PER_PAGE) return out
        }
        // Inline annotation dictionaries `<< ... >>`
        var pos = 0
        while (out.size < MAX_LINKS_PER_PAGE) {
            val start = content.indexOf("<<", pos)
            if (start < 0) break
            val end = findMatchingDictEnd(content, start)
            if (end < 0) break
            out.add(content.substring(start, end + 2))
            pos = end + 2
        }
        return out
    }

    private fun extractTarget(
        objects: ObjectIndex,
        text: String,
        annotBody: String,
        pageIdToIndex: Map<Int, Int>,
        namedDests: Map<String, Int>
    ): PdfLinkTarget? {
        // Resolve action dictionary `/A` (inline or indirect)
        val actionBody = resolveDictValue(objects, text, annotBody, "/A")
        if (actionBody != null) {
            if (Regex("""/S\s*/URI\b""").containsMatchIn(actionBody)) {
                val uri = extractPdfString(actionBody, "/URI")
                val safe = SafeUrlValidator.sanitizeExternalUrl(uri)
                if (safe != null) return PdfLinkTarget.ExternalUri(safe)
            }
            if (Regex("""/S\s*/GoTo\b""").containsMatchIn(actionBody)) {
                resolveDestToPageIndex(objects, text, actionBody, "/D", pageIdToIndex, namedDests)
                    ?.let { return PdfLinkTarget.InternalPage(it) }
            }
        }

        // Direct `/Dest` entry on the annotation dictionary
        resolveDestToPageIndex(objects, text, annotBody, "/Dest", pageIdToIndex, namedDests)
            ?.let { return PdfLinkTarget.InternalPage(it) }

        return null
    }

    private fun resolveDestToPageIndex(
        objects: ObjectIndex,
        text: String,
        dict: String,
        key: String,
        pageIdToIndex: Map<Int, Int>,
        namedDests: Map<String, Int>
    ): Int? {
        val arrayContent = extractBracketContent(dict, key)
        if (arrayContent != null) {
            val pageObjId = REF_REGEX.find(arrayContent)?.groupValues?.get(1)?.toIntOrNull()
            if (pageObjId != null) return pageIdToIndex[pageObjId]
        }

        val refId = extractSingleRef(dict, key)
        if (refId != null) {
            val body = getObjectBody(objects, text, refId) ?: return null
            val pageObjId = REF_REGEX.find(body)?.groupValues?.get(1)?.toIntOrNull()
            if (pageObjId != null) return pageIdToIndex[pageObjId]
        }

        val destName = extractPdfString(dict, key)
        if (!destName.isNullOrEmpty()) {
            val targetObjId = namedDests[destName] ?: return null
            return pageIdToIndex[targetObjId]
        }
        return null
    }

    private fun parseNamedDests(objects: ObjectIndex, text: String): Map<String, Int> {
        val map = HashMap<String, Int>()
        val destEntry = Regex("""\(([^()]{1,120})\)\s*\[\s*(\d+)\s+\d+\s+R""")
        for (m in destEntry.findAll(text)) {
            val name = decodePdfLiteral(m.groupValues[1])
            val pageObjId = m.groupValues[2].toIntOrNull() ?: continue
            if (name.isNotEmpty() && !map.containsKey(name)) {
                map[name] = pageObjId
            }
            if (map.size > 500) break
        }
        return map
    }

    private fun resolveDictValue(objects: ObjectIndex, text: String, body: String, key: String): String? {
        val keyRegex = Regex("""${Regex.escape(key)}\s*(<<|\d+\s+\d+\s+R)""")
        val m = keyRegex.find(body) ?: return null
        val token = m.groupValues[1]
        return if (token == "<<") {
            val start = body.indexOf("<<", m.range.first)
            val end = findMatchingDictEnd(body, start)
            if (start >= 0 && end > start) body.substring(start, end + 2) else null
        } else {
            val refId = REF_REGEX.find(token)?.groupValues?.get(1)?.toIntOrNull() ?: return null
            getObjectBody(objects, text, refId)
        }
    }

    private fun extractSingleRef(body: String, key: String): Int? {
        return Regex("""${Regex.escape(key)}\s+(\d+)\s+\d+\s+R\b""")
            .find(body)?.groupValues?.get(1)?.toIntOrNull()
    }

    private fun extractBracketContent(body: String, key: String): String? {
        val m = Regex("""${Regex.escape(key)}\s*\[""").find(body) ?: return null
        val start = m.range.last + 1
        var depth = 1
        var i = start
        while (i < body.length && depth > 0) {
            when (body[i]) {
                '[' -> depth++
                ']' -> depth--
            }
            i++
        }
        return if (depth == 0) body.substring(start, i - 1) else null
    }

    private fun extractNumberArray(body: String, key: String): FloatArray? {
        val content = extractBracketContent(body, key) ?: return null
        val nums = NUM_REGEX.findAll(content).mapNotNull { it.value.toFloatOrNull() }.toList()
        return if (nums.size >= 4) nums.take(4).toFloatArray() else null
    }

    private fun extractPdfString(body: String, key: String): String? {
        val m = Regex("""${Regex.escape(key)}\s*(\(|<)""").find(body) ?: return null
        val delim = m.groupValues[1]
        val start = m.range.last + 1
        if (delim == "(") {
            val sb = StringBuilder()
            var depth = 1
            var i = start
            while (i < body.length && depth > 0) {
                val c = body[i]
                if (c == '\\' && i + 1 < body.length) {
                    sb.append(c)
                    sb.append(body[i + 1])
                    i += 2
                    continue
                }
                if (c == '(') depth++
                else if (c == ')') {
                    depth--
                    if (depth == 0) break
                }
                sb.append(c)
                i++
            }
            return decodePdfLiteral(sb.toString())
        } else {
            val end = body.indexOf('>', start)
            if (end < 0) return null
            return decodeHexString(body.substring(start, end))
        }
    }

    private fun decodePdfLiteral(raw: String): String {
        val bytes = ByteArrayOutputStream(raw.length)
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            if (c == '\\' && i + 1 < raw.length) {
                val next = raw[i + 1]
                when (next) {
                    'n' -> { bytes.write('\n'.code); i += 2 }
                    'r' -> { bytes.write('\r'.code); i += 2 }
                    't' -> { bytes.write('\t'.code); i += 2 }
                    'b' -> { bytes.write('\b'.code); i += 2 }
                    'f' -> { bytes.write(0x0C); i += 2 }
                    '(', ')', '\\' -> { bytes.write(next.code); i += 2 }
                    '\r', '\n' -> {
                        i += if (next == '\r' && i + 2 < raw.length && raw[i + 2] == '\n') 3 else 2
                    }
                    in '0'..'7' -> {
                        var oct = next - '0'
                        var consumed = 1
                        while (consumed < 3 && i + 1 + consumed < raw.length) {
                            val d = raw[i + 1 + consumed]
                            if (d in '0'..'7') {
                                oct = (oct * 8) + (d - '0')
                                consumed++
                            } else break
                        }
                        bytes.write(oct and 0xFF)
                        i += 1 + consumed
                    }
                    else -> { bytes.write(next.code); i += 2 }
                }
            } else {
                bytes.write(c.code and 0xFF)
                i++
            }
        }
        return decodePdfBytes(bytes.toByteArray())
    }

    private fun decodeHexString(hex: String): String {
        val clean = hex.filter { !it.isWhitespace() }
        val padded = if (clean.length % 2 == 1) clean + "0" else clean
        val out = ByteArray(padded.length / 2)
        for (i in out.indices) {
            val v = padded.substring(i * 2, i * 2 + 2).toIntOrNull(16) ?: return ""
            out[i] = v.toByte()
        }
        return decodePdfBytes(out)
    }

    private fun decodePdfBytes(bytes: ByteArray): String {
        return if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        } else {
            String(bytes, ISO_8859_1)
        }
    }

    private fun findMatchingDictEnd(text: String, start: Int): Int {
        var depth = 0
        var i = start
        while (i < text.length - 1) {
            if (text[i] == '<' && text[i + 1] == '<') {
                depth++
                i += 2
            } else if (text[i] == '>' && text[i + 1] == '>') {
                depth--
                if (depth == 0) return i
                i += 2
            } else {
                i++
            }
        }
        return -1
    }

    /**
     * Bounded FlateDecode helper kept ready for compressed stream parsing with zip-bomb guard.
     */
    fun safeInflate(compressed: ByteArray): ByteArray? {
        if (compressed.isEmpty()) return null
        val inflater = Inflater()
        return try {
            inflater.setInput(compressed)
            val buffer = ByteArray(4096)
            val out = ByteArrayOutputStream()
            while (!inflater.finished()) {
                val count = inflater.inflate(buffer)
                if (count == 0) {
                    if (inflater.needsInput() || inflater.needsDictionary()) break
                }
                if (out.size() + count > MAX_DECOMPRESSED_BYTES) return null
                out.write(buffer, 0, count)
            }
            out.toByteArray()
        } catch (_: Exception) {
            null
        } finally {
            inflater.end()
        }
    }
}
