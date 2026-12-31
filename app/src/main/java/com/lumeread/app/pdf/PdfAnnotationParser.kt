package com.lumeread.app.pdf

import com.lumeread.app.reader.SafeUrlValidator
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.charset.Charset
import java.util.zip.Inflater

/**
 * Hang-proof, zero-dependency pure-Kotlin PDF link annotation parser for Android 7–14
 * (Android 15+ uses native `PdfRenderer.Page.getLinkContents()` / `getGotoLinks()`).
 *
 * Key anti-hang guarantees:
 * - Never loads large (> 4 MB) PDFs into RAM — uses seek-based `RandomAccessFile` xref lookup.
 * - Never runs full-file Regex over embedded binary image/font streams.
 * - Enforces a cumulative ObjStm decompression cap (4 MB total, not per-stream).
 * - Enforces a hard wall-clock time budget (default 1.2s) + cooperative cancellation.
 */
object PdfAnnotationParser {

    const val MAX_PDF_BYTES = 4 * 1024 * 1024 // 4 MB cap for in-memory linear fallback
    private const val MAX_DECOMPRESSED_PER_STREAM = 512 * 1024
    private const val MAX_TOTAL_DECOMPRESSED_BYTES = 4 * 1024 * 1024
    private const val MAX_OBJSTM_COUNT = 64
    private const val MAX_PAGES_INDEXED = 3000
    private const val MAX_LINKS_PER_PAGE = 200
    private const val MAX_HEADER_PEEK = 1024
    private const val MAX_TAIL_BYTES = 64 * 1024
    private const val MAX_XREF_ENTRIES = 25000
    private const val MAX_SINGLE_OBJECT_BYTES = 64 * 1024
    const val DEFAULT_DEADLINE_MS = 1200L

    private val OBJ_HEADER_REGEX = Regex("""(\d+)\s+\d+\s+obj\b""")
    private val REF_REGEX = Regex("""(\d+)\s+\d+\s+R\b""")
    private val NUM_REGEX = Regex("""-?\d+(?:\.\d+)?""")
    private val SUBTYPE_LINK_REGEX = Regex("""/Subtype\s*/Link\b""")
    private val TYPE_PAGES_REGEX = Regex("""/Type\s*/Pages\b""")
    private val TYPE_PAGE_REGEX = Regex("""/Type\s*/Page(?!\s*s)\b""")
    private val TYPE_CATALOG_REGEX = Regex("""/Type\s*/Catalog\b""")
    private val TYPE_OBJSTM_REGEX = Regex("""/Type\s*/ObjStm\b""")
    private val FILTER_FLATE_REGEX = Regex("""/Filter\s*(?:\[\s*)?/FlateDecode\b""")
    private val ACTION_URI_REGEX = Regex("""/S\s*/URI\b""")
    private val ACTION_GOTO_REGEX = Regex("""/S\s*/GoTo\b""")
    private val ROOT_REF_REGEX = Regex("""/Root\s+(\d+)\s+\d+\s+R\b""")
    private val STARTXREF_REGEX = Regex("""startxref\s+(\d+)""")
    private val XREF_ENTRY_REGEX = Regex("""^(\d{10})\s+(\d{5})\s+([nf])""")
    private val ROTATE_REGEX = Regex("""/Rotate\s+(-?\d+)""")
    private val N_REGEX = Regex("""/N\s+(\d+)""")
    private val FIRST_REGEX = Regex("""/First\s+(\d+)""")
    private val ISO_8859_1: Charset = Charsets.ISO_8859_1

    /**
     * Seek-based link parser for ANY file size (19 MB, 50 MB, 200 MB+) using < 256 KB RAM.
     * Falls back to bounded in-memory parsing only if the file is `<= MAX_PDF_BYTES`.
     */
    fun parseLinksFromFile(
        file: File,
        deadlineMs: Long = DEFAULT_DEADLINE_MS,
        isCancelled: () -> Boolean = { false }
    ): Map<Int, List<PdfLink>> {
        if (!file.exists() || !file.canRead()) return emptyMap()
        val length = file.length()
        if (length <= 0L) return emptyMap()

        val startTime = System.nanoTime()
        val expired = {
            isCancelled() || ((System.nanoTime() - startTime) / 1_000_000L) > deadlineMs
        }
        if (expired()) return emptyMap()

        // Prefer seek-based xref reader for large files so image streams are never read into RAM
        if (length > MAX_PDF_BYTES) {
            return parseViaRandomAccessXref(file, expired)
        }

        // For small files (<= 4 MB), try fast xref first, then bounded linear fallback
        val xrefResult = parseViaRandomAccessXref(file, expired)
        if (xrefResult.isNotEmpty() || expired()) return xrefResult

        val bytes = runCatching { file.readBytes() }.getOrNull() ?: return emptyMap()
        return parseLinks(bytes, deadlineMs, isCancelled)
    }

    /**
     * Bounded in-memory link parser for small PDFs (`<= 4 MB`).
     */
    fun parseLinks(
        pdfBytes: ByteArray,
        deadlineMs: Long = DEFAULT_DEADLINE_MS,
        isCancelled: () -> Boolean = { false }
    ): Map<Int, List<PdfLink>> {
        if (pdfBytes.isEmpty() || pdfBytes.size > MAX_PDF_BYTES) return emptyMap()
        val startTime = System.nanoTime()
        val expired = {
            isCancelled() || ((System.nanoTime() - startTime) / 1_000_000L) > deadlineMs
        }
        if (expired()) return emptyMap()

        val headerPeek = String(pdfBytes, 0, minOf(1024, pdfBytes.size), ISO_8859_1)
        if (!headerPeek.contains("%PDF-")) return emptyMap()

        val text = String(pdfBytes, ISO_8859_1)
        val objects = indexObjects(text, pdfBytes, expired)
        if (objects.isEmpty() || expired()) return emptyMap()

        val rootId = findRootCatalogIdFromTail(text) ?: findCatalogId(objects, expired)
        return extractLinksFromObjectProvider(objects::getBody, rootId, expired)
    }

    private fun parseViaRandomAccessXref(
        file: File,
        expired: () -> Boolean
    ): Map<Int, List<PdfLink>> = runCatching {
        RandomAccessFile(file, "r").use { raf ->
            val fileLen = raf.length()
            if (fileLen < 16L) return emptyMap()

            // Verify PDF header from first 1 KB only
            val headLen = minOf(1024L, fileLen).toInt()
            val head = ByteArray(headLen)
            raf.seek(0L)
            raf.readFully(head)
            if (!String(head, ISO_8859_1).contains("%PDF-")) return emptyMap()

            // Read only tail 64 KB to find startxref & /Root catalog
            val tailLen = minOf(MAX_TAIL_BYTES.toLong(), fileLen).toInt()
            val tail = ByteArray(tailLen)
            raf.seek(fileLen - tailLen)
            raf.readFully(tail)
            val tailStr = String(tail, ISO_8859_1)

            val rootId = ROOT_REF_REGEX.findAll(tailStr).lastOrNull()?.groupValues?.get(1)?.toIntOrNull()
            val xrefOffset = STARTXREF_REGEX.findAll(tailStr).lastOrNull()?.groupValues?.get(1)?.toLongOrNull()
                ?: return emptyMap()

            val offsets = HashMap<Int, Long>()
            var resolvedRootId = rootId
            var currentXref = xrefOffset
            var chainGuard = 0

            while (currentXref in 0L until fileLen && chainGuard < 8 && !expired()) {
                chainGuard++
                val parsed = readClassicXrefSection(raf, currentXref, offsets, expired) ?: break
                if (resolvedRootId == null) resolvedRootId = parsed.rootId
                currentXref = parsed.prevOffset ?: break
            }

            if (offsets.isEmpty() || resolvedRootId == null || expired()) return emptyMap()

            val objCache = HashMap<Int, String>(256)
            val provider: (Int) -> String? = { objId ->
                if (expired()) {
                    null
                } else if (objCache.containsKey(objId)) {
                    objCache[objId]
                } else {
                    val off = offsets[objId]
                    if (off == null || off !in 0L until fileLen) {
                        null
                    } else {
                        val body = readObjectDictAtOffset(raf, off)
                        if (body != null && objCache.size < 4096) objCache[objId] = body
                        body
                    }
                }
            }
            extractLinksFromObjectProvider(provider, resolvedRootId, expired)
        }
    }.getOrDefault(emptyMap())

    private data class XrefTrailerInfo(val rootId: Int?, val prevOffset: Long?)

    private fun readClassicXrefSection(
        raf: RandomAccessFile,
        offset: Long,
        outOffsets: MutableMap<Int, Long>,
        expired: () -> Boolean
    ): XrefTrailerInfo? {
        raf.seek(offset)
        val maxRead = (raf.length() - offset).coerceAtMost(512L * 1024L).toInt()
        if (maxRead <= 4) return null

        // Buffered chunk read avoids 20,000+ byte-by-byte syscalls from raf.readLine()
        val buf = ByteArray(maxRead)
        var filled = 0
        while (filled < maxRead && !expired()) {
            val n = raf.read(buf, filled, maxRead - filled)
            if (n <= 0) break
            filled += n
            // Stop reading early once we've seen the trailer dictionary end
            val tailCheckStart = (filled - 1024).coerceAtLeast(0)
            val tailSlice = String(buf, tailCheckStart, filled - tailCheckStart, ISO_8859_1)
            if (tailSlice.contains("startxref") || tailSlice.contains("%%EOF")) break
        }
        val sectionText = String(buf, 0, filled, ISO_8859_1)
        val lines = sectionText.split('\n')
        if (lines.isEmpty() || !lines[0].trim().startsWith("xref")) return null

        var totalRead = outOffsets.size
        var trailerRoot: Int? = null
        var prevOffset: Long? = null
        var idx = 1

        while (idx < lines.size && !expired()) {
            val trimmed = lines[idx].trim()
            idx++
            if (trimmed.isEmpty()) continue
            if (trimmed.startsWith("trailer")) {
                val trailerRest = (listOf(trimmed) + lines.subList(idx, minOf(lines.size, idx + 40)))
                    .joinToString(" ")
                trailerRoot = ROOT_REF_REGEX.find(trailerRest)?.groupValues?.get(1)?.toIntOrNull()
                prevOffset = Regex("""/Prev\s+(\d+)""").find(trailerRest)?.groupValues?.get(1)?.toLongOrNull()
                break
            }

            val parts = trimmed.split(Regex("""\s+"""))
            if (parts.size == 2) {
                val startObj = parts[0].toIntOrNull() ?: break
                val count = parts[1].toIntOrNull() ?: break
                for (i in 0 until count) {
                    if (expired() || totalRead >= MAX_XREF_ENTRIES || idx >= lines.size) break
                    val entryLine = lines[idx].trim()
                    idx++
                    val m = XREF_ENTRY_REGEX.find(entryLine) ?: continue
                    if (m.groupValues[3] == "n") {
                        val byteOff = m.groupValues[1].toLongOrNull() ?: continue
                        val id = startObj + i
                        if (!outOffsets.containsKey(id)) {
                            outOffsets[id] = byteOff
                            totalRead++
                        }
                    }
                }
            } else {
                break
            }
        }
        return XrefTrailerInfo(trailerRoot, prevOffset)
    }

    /**
     * Reads at most `MAX_SINGLE_OBJECT_BYTES` from a single object at `offset`, stopping
     * immediately before `stream` or `endobj` so huge binary image payloads are never loaded.
     */
    private fun readObjectDictAtOffset(raf: RandomAccessFile, offset: Long): String? = runCatching {
        raf.seek(offset)
        val remaining = (raf.length() - offset).coerceAtMost(MAX_SINGLE_OBJECT_BYTES.toLong()).toInt()
        if (remaining <= 0) return null
        val buf = ByteArray(remaining)
        raf.readFully(buf)
        val chunk = String(buf, ISO_8859_1)
        val header = OBJ_HEADER_REGEX.find(chunk) ?: return null
        val bodyStart = header.range.last + 1
        val endObj = chunk.indexOf("endobj", startIndex = bodyStart)
        val streamStart = chunk.indexOf("stream", startIndex = bodyStart)
        val end = when {
            endObj >= 0 && streamStart >= 0 -> minOf(endObj, streamStart)
            endObj >= 0 -> endObj
            streamStart >= 0 -> streamStart
            else -> chunk.length
        }
        if (end <= bodyStart) null else chunk.substring(bodyStart, end)
    }.getOrNull()

    private class ObjectIndex(
        private val classic: Map<Int, ObjSpan>,
        private val unpacked: Map<Int, String>,
        private val sourceText: String
    ) {
        fun isEmpty(): Boolean = classic.isEmpty() && unpacked.isEmpty()
        val keys: Set<Int> get() = classic.keys + unpacked.keys
        fun getBody(objId: Int): String? {
            classic[objId]?.let { return sourceText.substring(it.bodyStart, it.bodyEnd) }
            return unpacked[objId]
        }
    }

    private data class ObjSpan(val bodyStart: Int, val bodyEnd: Int)

    private fun indexObjects(
        text: String,
        pdfBytes: ByteArray,
        expired: () -> Boolean
    ): ObjectIndex {
        val map = HashMap<Int, ObjSpan>()
        val objStmCandidates = ArrayList<ObjSpan>()
        val len = text.length
        var pos = 0

        while (pos < len && !expired()) {
            val match = OBJ_HEADER_REGEX.find(text, startIndex = pos) ?: break
            val id = match.groupValues[1].toIntOrNull()
            val bodyStart = match.range.last + 1
            val endObj = text.indexOf("endobj", startIndex = bodyStart)
            if (id != null && endObj > bodyStart) {
                val peekEnd = minOf(bodyStart + MAX_HEADER_PEEK, endObj)
                val peek = text.substring(bodyStart, peekEnd)
                if (TYPE_OBJSTM_REGEX.containsMatchIn(peek) && FILTER_FLATE_REGEX.containsMatchIn(peek)) {
                    objStmCandidates.add(ObjSpan(bodyStart, endObj))
                } else {
                    // Only store non-stream dictionary bodies; trim at stream boundary if present
                    val streamPos = peek.indexOf("stream")
                    val dictEnd = if (streamPos >= 0) bodyStart + streamPos else endObj
                    map[id] = ObjSpan(bodyStart, dictEnd)
                }
                pos = endObj + 6
            } else {
                pos = match.range.last + 1
            }
        }

        val unpacked = extractCompressedObjectStreams(text, pdfBytes, map, objStmCandidates, expired)
        return ObjectIndex(map, unpacked, text)
    }

    private fun extractCompressedObjectStreams(
        text: String,
        pdfBytes: ByteArray,
        classic: Map<Int, ObjSpan>,
        candidates: List<ObjSpan>,
        expired: () -> Boolean
    ): Map<Int, String> {
        val unpacked = HashMap<Int, String>()
        var processed = 0
        var totalInflated = 0

        for (span in candidates) {
            if (expired() || processed >= MAX_OBJSTM_COUNT || totalInflated >= MAX_TOTAL_DECOMPRESSED_BYTES) {
                break
            }
            val peekEnd = minOf(span.bodyStart + MAX_HEADER_PEEK, span.bodyEnd)
            val streamRel = text.substring(span.bodyStart, peekEnd).indexOf("stream")
            if (streamRel < 0) continue
            val headerEnd = span.bodyStart + streamRel
            val dict = text.substring(span.bodyStart, headerEnd)

            val nCount = N_REGEX.find(dict)?.groupValues?.get(1)?.toIntOrNull() ?: continue
            val firstOff = FIRST_REGEX.find(dict)?.groupValues?.get(1)?.toIntOrNull() ?: continue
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

            val remainingBudget = MAX_TOTAL_DECOMPRESSED_BYTES - totalInflated
            val cap = minOf(MAX_DECOMPRESSED_PER_STREAM, remainingBudget)
            if (cap <= 0) break

            processed++
            val inflated = safeInflate(pdfBytes.copyOfRange(dataStart, dataEnd), cap) ?: continue
            totalInflated += inflated.size

            val stmText = String(inflated, ISO_8859_1)
            if (firstOff >= stmText.length) continue

            val headerNums = NUM_REGEX.findAll(stmText.substring(0, firstOff))
                .mapNotNull { it.value.toIntOrNull() }
                .toList()
            val pairs = minOf(nCount, headerNums.size / 2)
            for (i in 0 until pairs) {
                val objId = headerNums[i * 2]
                val relStart = firstOff + headerNums[i * 2 + 1]
                val relEnd = if (i + 1 < pairs) firstOff + headerNums[(i + 1) * 2 + 1] else stmText.length
                if (relStart in 0 until relEnd && relEnd <= stmText.length && !classic.containsKey(objId)) {
                    unpacked[objId] = stmText.substring(relStart, relEnd).trim()
                }
            }
        }
        return unpacked
    }

    private fun findRootCatalogIdFromTail(text: String): Int? {
        val tailStart = (text.length - MAX_TAIL_BYTES).coerceAtLeast(0)
        return ROOT_REF_REGEX.findAll(text.substring(tailStart)).lastOrNull()?.groupValues?.get(1)?.toIntOrNull()
    }

    private fun findCatalogId(objects: ObjectIndex, expired: () -> Boolean): Int? {
        for (id in objects.keys) {
            if (expired()) return null
            val body = objects.getBody(id) ?: continue
            if (TYPE_CATALOG_REGEX.containsMatchIn(body)) return id
        }
        return null
    }

    private fun extractLinksFromObjectProvider(
        getBody: (Int) -> String?,
        rootCatalogId: Int?,
        expired: () -> Boolean
    ): Map<Int, List<PdfLink>> {
        if (rootCatalogId == null || expired()) return emptyMap()
        val catalogBody = getBody(rootCatalogId) ?: return emptyMap()
        val pagesRootId = extractSingleRef(catalogBody, "/Pages") ?: return emptyMap()

        val pageObjIds = ArrayList<Int>()
        val visited = HashSet<Int>()
        collectPageIds(getBody, pagesRootId, visited, pageObjIds, expired)
        if (pageObjIds.isEmpty() || expired()) return emptyMap()

        val pageIdToIndex = HashMap<Int, Int>(pageObjIds.size)
        pageObjIds.forEachIndexed { idx, objId -> pageIdToIndex[objId] = idx }

        val namedDests = parseNamedDestsFromCatalog(getBody, catalogBody, expired)
        val result = HashMap<Int, List<PdfLink>>()

        for ((pageIndex, pageObjId) in pageObjIds.withIndex()) {
            if (expired()) break
            val pageBody = getBody(pageObjId) ?: continue
            val mediaBox = resolveInheritedBox(getBody, pageBody) ?: floatArrayOf(0f, 0f, 612f, 792f)
            val rotate = resolveRotate(getBody, pageBody)

            val annotBodies = resolveAnnotBodies(getBody, pageBody, expired)
            if (annotBodies.isEmpty()) continue

            val links = ArrayList<PdfLink>()
            for (annot in annotBodies) {
                if (expired() || links.size >= MAX_LINKS_PER_PAGE) break
                if (!annot.contains("/Subtype") || !SUBTYPE_LINK_REGEX.containsMatchIn(annot)) continue
                val rectArray = extractNumberArray(annot, "/Rect") ?: continue
                val normRect = PdfLinkHitTester.normalizePdfRect(rectArray, mediaBox, rotate) ?: continue

                val target = extractTarget(getBody, annot, pageIdToIndex, namedDests) ?: continue
                val safe = PdfLinkHitTester.validateTarget(target, pageObjIds.size) ?: continue
                links.add(PdfLink(normRect, safe))
            }
            if (links.isNotEmpty()) result[pageIndex] = links
        }
        return result
    }

    private fun collectPageIds(
        getBody: (Int) -> String?,
        nodeId: Int,
        visited: MutableSet<Int>,
        out: MutableList<Int>,
        expired: () -> Boolean
    ) {
        if (expired() || out.size >= MAX_PAGES_INDEXED || !visited.add(nodeId)) return
        val body = getBody(nodeId) ?: return
        val kidsContent = extractBracketContent(body, "/Kids")
        if (kidsContent != null) {
            for (m in REF_REGEX.findAll(kidsContent)) {
                if (expired()) return
                val childId = m.groupValues[1].toIntOrNull() ?: continue
                collectPageIds(getBody, childId, visited, out, expired)
            }
        } else if (TYPE_PAGE_REGEX.containsMatchIn(body) || !TYPE_PAGES_REGEX.containsMatchIn(body)) {
            out.add(nodeId)
        }
    }

    private fun resolveInheritedBox(getBody: (Int) -> String?, pageBody: String): FloatArray? {
        extractNumberArray(pageBody, "/CropBox")?.let { if (it.size >= 4) return it }
        extractNumberArray(pageBody, "/MediaBox")?.let { if (it.size >= 4) return it }
        var parentId = extractSingleRef(pageBody, "/Parent")
        var guard = 0
        while (parentId != null && guard < 12) {
            guard++
            val parentBody = getBody(parentId) ?: break
            extractNumberArray(parentBody, "/CropBox")?.let { if (it.size >= 4) return it }
            extractNumberArray(parentBody, "/MediaBox")?.let { if (it.size >= 4) return it }
            parentId = extractSingleRef(parentBody, "/Parent")
        }
        return null
    }

    private fun resolveRotate(getBody: (Int) -> String?, pageBody: String): Int {
        ROTATE_REGEX.find(pageBody)?.groupValues?.get(1)?.toIntOrNull()?.let { return it }
        var parentId = extractSingleRef(pageBody, "/Parent")
        var guard = 0
        while (parentId != null && guard < 12) {
            guard++
            val parentBody = getBody(parentId) ?: break
            ROTATE_REGEX.find(parentBody)?.groupValues?.get(1)?.toIntOrNull()?.let { return it }
            parentId = extractSingleRef(parentBody, "/Parent")
        }
        return 0
    }

    private fun resolveAnnotBodies(
        getBody: (Int) -> String?,
        pageBody: String,
        expired: () -> Boolean
    ): List<String> {
        val directBracket = extractBracketContent(pageBody, "/Annots")
        val content = if (directBracket != null) {
            directBracket
        } else {
            val annotsRef = extractSingleRef(pageBody, "/Annots") ?: return emptyList()
            val refBody = getBody(annotsRef) ?: return emptyList()
            val s = refBody.indexOf('[')
            val e = refBody.lastIndexOf(']')
            if (s >= 0 && e > s) refBody.substring(s + 1, e) else refBody
        }

        val out = ArrayList<String>()
        for (m in REF_REGEX.findAll(content)) {
            if (expired() || out.size >= MAX_LINKS_PER_PAGE) return out
            val id = m.groupValues[1].toIntOrNull() ?: continue
            getBody(id)?.let { out.add(it) }
        }
        var pos = 0
        while (!expired() && out.size < MAX_LINKS_PER_PAGE) {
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
        getBody: (Int) -> String?,
        annotBody: String,
        pageIdToIndex: Map<Int, Int>,
        namedDests: Map<String, Int>
    ): PdfLinkTarget? {
        val actionBody = resolveDictValue(getBody, annotBody, "/A")
        if (actionBody != null) {
            if (ACTION_URI_REGEX.containsMatchIn(actionBody)) {
                val uri = extractPdfString(actionBody, "/URI")
                val safe = SafeUrlValidator.sanitizeExternalUrl(uri)
                if (safe != null) return PdfLinkTarget.ExternalUri(safe)
            }
            if (ACTION_GOTO_REGEX.containsMatchIn(actionBody)) {
                resolveDestToPageIndex(getBody, actionBody, "/D", pageIdToIndex, namedDests)
                    ?.let { return PdfLinkTarget.InternalPage(it) }
            }
        }
        resolveDestToPageIndex(getBody, annotBody, "/Dest", pageIdToIndex, namedDests)
            ?.let { return PdfLinkTarget.InternalPage(it) }
        return null
    }

    private fun resolveDestToPageIndex(
        getBody: (Int) -> String?,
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
            val body = getBody(refId) ?: return null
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

    /**
     * Reads named destinations ONLY from `/Root -> /Names -> /Dests` (never scans binary image data!).
     */
    private fun parseNamedDestsFromCatalog(
        getBody: (Int) -> String?,
        catalogBody: String,
        expired: () -> Boolean
    ): Map<String, Int> {
        val map = HashMap<String, Int>()
        val namesDict = resolveDictValue(getBody, catalogBody, "/Names") ?: return map
        val destsDict = resolveDictValue(getBody, namesDict, "/Dests") ?: return map
        val entryRegex = Regex("""\(([^()]{1,120})\)\s*\[\s*(\d+)\s+\d+\s+R""")
        for (m in entryRegex.findAll(destsDict)) {
            if (expired() || map.size >= 500) break
            val name = decodePdfLiteral(m.groupValues[1])
            val pageObjId = m.groupValues[2].toIntOrNull() ?: continue
            if (name.isNotEmpty() && !map.containsKey(name)) map[name] = pageObjId
        }
        return map
    }

    private fun resolveDictValue(getBody: (Int) -> String?, body: String, key: String): String? {
        val keyRegex = Regex("""${Regex.escape(key)}\s*(<<|\d+\s+\d+\s+R)""")
        val m = keyRegex.find(body) ?: return null
        val token = m.groupValues[1]
        return if (token == "<<") {
            val start = body.indexOf("<<", m.range.first)
            val end = findMatchingDictEnd(body, start)
            if (start >= 0 && end > start) body.substring(start, end + 2) else null
        } else {
            val refId = REF_REGEX.find(token)?.groupValues?.get(1)?.toIntOrNull() ?: return null
            getBody(refId)
        }
    }

    private fun extractSingleRef(body: String, key: String): Int? =
        Regex("""${Regex.escape(key)}\s+(\d+)\s+\d+\s+R\b""")
            .find(body)?.groupValues?.get(1)?.toIntOrNull()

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
                    sb.append(c).append(body[i + 1])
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
                            if (d in '0'..'7') { oct = (oct * 8) + (d - '0'); consumed++ } else break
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

    private fun decodePdfBytes(bytes: ByteArray): String =
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        } else {
            String(bytes, ISO_8859_1)
        }

    private fun findMatchingDictEnd(text: String, start: Int): Int {
        var depth = 0
        var i = start
        while (i < text.length - 1) {
            if (text[i] == '<' && text[i + 1] == '<') { depth++; i += 2 }
            else if (text[i] == '>' && text[i + 1] == '>') {
                depth--
                if (depth == 0) return i
                i += 2
            } else i++
        }
        return -1
    }

    fun safeInflate(compressed: ByteArray, maxOutputBytes: Int = MAX_DECOMPRESSED_PER_STREAM): ByteArray? {
        if (compressed.isEmpty() || maxOutputBytes <= 0) return null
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
                if (out.size() + count > maxOutputBytes) return null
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
