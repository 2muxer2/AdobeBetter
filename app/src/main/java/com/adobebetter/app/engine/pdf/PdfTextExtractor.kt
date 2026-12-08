package com.adobebetter.app.engine.pdf

import android.content.Context
import android.net.Uri
import com.adobebetter.app.data.model.DocumentFileItem
import com.adobebetter.app.data.model.ExtractedTextBlock
import com.adobebetter.app.data.model.NormalizedRect
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class PdfSearchMatch(
    val pageIndex: Int,
    val snippet: String,
    val matchCountOnPage: Int
)

class PdfTextExtractor(private val context: Context) {

    suspend fun extractTextBlocksForPage(
        item: DocumentFileItem,
        pageIndex: Int,
        password: String = ""
    ): List<ExtractedTextBlock> = withContext(Dispatchers.IO) {
        runCatching {
            openDocument(item, password)?.use { doc ->
                if (pageIndex !in 0 until doc.numberOfPages) return@withContext emptyList()
                val page = doc.getPage(pageIndex)
                val cropBox = page.cropBox ?: page.mediaBox
                val pdfCropBox = PdfCropBox(
                    lowerLeftX = cropBox.lowerLeftX,
                    lowerLeftY = cropBox.lowerLeftY,
                    width = cropBox.width,
                    height = cropBox.height
                )
                val (dispW, dispH) = PdfCoordinateMapper.displayedPageSize(pdfCropBox, page.rotation)

                val positions = mutableListOf<TextPosition>()
                val collector = object : PDFTextStripper() {
                    init {
                        startPage = pageIndex + 1
                        endPage = pageIndex + 1
                        sortByPosition = true
                    }

                    override fun processTextPosition(text: TextPosition) {
                        if (text.unicode.isNotBlank()) {
                            positions.add(text)
                        }
                        super.processTextPosition(text)
                    }
                }
                collector.getText(doc)
                groupPositionsIntoBlocks(positions, pageIndex, dispW, dispH)
            } ?: emptyList()
        }.getOrDefault(emptyList())
    }

    suspend fun extractAllText(
        item: DocumentFileItem,
        password: String = ""
    ): String = withContext(Dispatchers.IO) {
        openDocument(item, password)?.use { doc ->
            val stripper = PDFTextStripper().apply { sortByPosition = true }
            stripper.getText(doc)
        }.orEmpty()
    }

    suspend fun searchInDocument(
        item: DocumentFileItem,
        query: String,
        password: String = ""
    ): List<PdfSearchMatch> = withContext(Dispatchers.IO) {
        val needle = query.trim()
        if (needle.isEmpty()) return@withContext emptyList()
        runCatching {
            openDocument(item, password)?.use { doc ->
                val matches = mutableListOf<PdfSearchMatch>()
                val stripper = PDFTextStripper().apply { sortByPosition = true }
                for (i in 0 until doc.numberOfPages) {
                    stripper.startPage = i + 1
                    stripper.endPage = i + 1
                    val pageText = stripper.getText(doc)
                    val lower = pageText.lowercase()
                    val needleLower = needle.lowercase()
                    var idx = lower.indexOf(needleLower)
                    if (idx >= 0) {
                        var count = 0
                        val firstIdx = idx
                        while (idx >= 0) {
                            count++
                            idx = lower.indexOf(needleLower, idx + needleLower.length)
                        }
                        val start = (firstIdx - 28).coerceAtLeast(0)
                        val end = (firstIdx + needle.length + 40).coerceAtMost(pageText.length)
                        val snippet = pageText.substring(start, end).replace('\n', ' ').trim()
                        matches.add(PdfSearchMatch(i, snippet, count))
                    }
                }
                matches
            } ?: emptyList()
        }.getOrDefault(emptyList())
    }

    private fun groupPositionsIntoBlocks(
        positions: List<TextPosition>,
        pageIndex: Int,
        dispW: Float,
        dispH: Float
    ): List<ExtractedTextBlock> {
        if (positions.isEmpty()) return emptyList()

        data class RawLine(
            var text: StringBuilder,
            var left: Float,
            var top: Float,
            var right: Float,
            var bottom: Float,
            var fontSizeSum: Float,
            var count: Int,
            var boldVotes: Int,
            var italicVotes: Int
        )

        val lines = mutableListOf<RawLine>()
        var currentLine: RawLine? = null

        for (pos in positions) {
            val px = pos.xDirAdj
            val pyTop = pos.yDirAdj - pos.heightDir
            val pyBottom = pos.yDirAdj + (pos.heightDir * 0.25f)
            val pRight = pos.xDirAdj + pos.widthDirAdj
            val fontSize = pos.fontSizeInPt.takeIf { it > 1f } ?: pos.heightDir.coerceAtLeast(8f)
            val fontName = pos.font?.name?.lowercase().orEmpty()
            val isBold = fontName.contains("bold") || fontName.contains("black") || fontName.contains("heavy")
            val isItalic = fontName.contains("italic") || fontName.contains("oblique")

            val line = currentLine
            if (line == null || abs(pos.yDirAdj - (line.bottom - line.fontSizeSum / line.count * 0.25f)) > fontSize * 0.65f) {
                val created = RawLine(
                    text = StringBuilder(pos.unicode),
                    left = px,
                    top = pyTop,
                    right = pRight,
                    bottom = pyBottom,
                    fontSizeSum = fontSize,
                    count = 1,
                    boldVotes = if (isBold) 1 else 0,
                    italicVotes = if (isItalic) 1 else 0
                )
                lines.add(created)
                currentLine = created
            } else {
                val gap = px - line.right
                if (gap > fontSize * 0.2f) {
                    line.text.append(' ')
                }
                line.text.append(pos.unicode)
                line.left = min(line.left, px)
                line.top = min(line.top, pyTop)
                line.right = max(line.right, pRight)
                line.bottom = max(line.bottom, pyBottom)
                line.fontSizeSum += fontSize
                line.count += 1
                if (isBold) line.boldVotes += 1
                if (isItalic) line.italicVotes += 1
            }
        }

        // Merge consecutive lines into clean editable paragraph/line blocks when close vertically
        val blocks = mutableListOf<ExtractedTextBlock>()
        var idx = 0
        while (idx < lines.size) {
            val first = lines[idx]
            val avgFont = first.fontSizeSum / first.count
            val sb = StringBuilder(first.text.toString().trim())
            var left = first.left
            var top = first.top
            var right = first.right
            var bottom = first.bottom
            var totalCount = first.count
            var boldVotes = first.boldVotes
            var italicVotes = first.italicVotes
            var fontSum = first.fontSizeSum

            var nextIdx = idx + 1
            while (nextIdx < lines.size) {
                val next = lines[nextIdx]
                val nextAvgFont = next.fontSizeSum / next.count
                val verticalGap = next.top - bottom
                val sameColumn = abs(next.left - left) < avgFont * 4f
                val similarFont = abs(nextAvgFont - avgFont) <= 2.5f
                if (verticalGap in -avgFont * 0.4f..avgFont * 0.9f && sameColumn && similarFont) {
                    sb.append('\n').append(next.text.toString().trim())
                    left = min(left, next.left)
                    top = min(top, next.top)
                    right = max(right, next.right)
                    bottom = max(bottom, next.bottom)
                    fontSum += next.fontSizeSum
                    totalCount += next.count
                    boldVotes += next.boldVotes
                    italicVotes += next.italicVotes
                    nextIdx++
                } else {
                    break
                }
            }

            val rect: NormalizedRect = PdfCoordinateMapper.displayRectToNormalized(
                leftPt = left,
                topPt = top,
                rightPt = right,
                bottomPt = bottom,
                displayedWidthPt = dispW,
                displayedHeightPt = dispH
            )

            blocks.add(
                ExtractedTextBlock(
                    id = "blk_${pageIndex}_${blocks.size}",
                    pageIndex = pageIndex,
                    text = sb.toString(),
                    rect = rect,
                    estimatedFontSizePt = (fontSum / totalCount).coerceIn(7f, 48f),
                    isBold = boldVotes * 2 >= totalCount,
                    isItalic = italicVotes * 2 >= totalCount
                )
            )
            idx = nextIdx
        }

        return blocks
    }

    private fun openDocument(item: DocumentFileItem, password: String): PDDocument? {
        return if (!item.isSafUri && item.canonicalPath.startsWith("/")) {
            val file = File(item.canonicalPath)
            if (!file.exists()) null
            else PDDocument.load(file, password, MemoryUsageSetting.setupTempFileOnly())
        } else {
            context.contentResolver.openInputStream(Uri.parse(item.uriString))?.use { input ->
                PDDocument.load(input, password, MemoryUsageSetting.setupTempFileOnly())
            }
        }
    }
}
