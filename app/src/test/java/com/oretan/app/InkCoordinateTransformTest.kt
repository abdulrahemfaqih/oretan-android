package com.oretan.app

import androidx.compose.ui.geometry.Offset
import com.oretan.app.ink.CanvasViewport
import com.oretan.app.ink.PageMetrics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InkCoordinateTransformTest {

    @Test
    fun pointerEventToWorldMatrixMatchesScalarConversion() {
        val viewport = CanvasViewport(
            viewportWidthPx = 1080f,
            viewportHeightPx = 2400f,
            zoom = 2.25f,
            panXPx = -140f,
            scrollYPx = 680f,
        )

        val matrix = viewport.buildPointerEventToWorldMatrix()
        val testPoints = listOf(
            Offset(0f, 0f),
            Offset(540f, 1200f),
            Offset(920f, 350f),
            Offset(120f, 2100f),
        )

        for (pt in testPoints) {
            val mapped = matrix.map(pt)
            assertEquals(viewport.screenToWorldX(pt.x), mapped.x, 0.05f)
            assertEquals(viewport.screenToWorldY(pt.y), mapped.y, 0.05f)

            // Round-trip back to screen space
            assertEquals(pt.x, viewport.worldToScreenX(mapped.x), 0.05f)
            assertEquals(pt.y, viewport.worldToScreenY(mapped.y), 0.05f)
        }
    }

    @Test
    fun pageIndexLookupMapsVerticalPagesCorrectly() {
        assertEquals(0, PageMetrics.pageIndexForWorldY(0f, pageCount = 3))
        assertEquals(0, PageMetrics.pageIndexForWorldY(700f, pageCount = 3))
        assertEquals(1, PageMetrics.pageIndexForWorldY(PageMetrics.pageTopWorld(1) + 200f, pageCount = 3))
        assertEquals(2, PageMetrics.pageIndexForWorldY(PageMetrics.pageTopWorld(2) + 1200f, pageCount = 3))
        // Clamped beyond last page
        assertEquals(2, PageMetrics.pageIndexForWorldY(99999f, pageCount = 3))
        assertEquals(0, PageMetrics.pageIndexForWorldY(-500f, pageCount = 3))
    }

    @Test
    fun viewportClampingBoundsZoomPanAndScroll() {
        val vp = CanvasViewport(
            viewportWidthPx = 1080f,
            viewportHeightPx = 1920f,
            zoom = 99f,
            panXPx = 99999f,
            scrollYPx = -500f,
        ).clamped(pageCount = 2)

        assertEquals(PageMetrics.MAX_ZOOM, vp.zoom, 0.001f)
        assertEquals(0f, vp.scrollYPx, 0.001f)
        assertTrue(vp.panXPx <= vp.maxPanXPx() + 0.01f)
    }

    @Test
    fun screenToPageLocalAndBackMatchesExactlyAcrossZoomAndPages() {
        val vp = CanvasViewport(
            viewportWidthPx = 1080f,
            viewportHeightPx = 2340f,
            zoom = 2.6f,
            panXPx = 180f,
            scrollYPx = 2400f,
        )

        val pointerToWorld = vp.buildPointerEventToWorldMatrix()
        val touchPoint = Offset(612f, 940f)
        val worldPt = pointerToWorld.map(touchPoint)
        val pageIndex = PageMetrics.pageIndexForWorldY(worldPt.y, pageCount = 3)
        val pageLocalX = worldPt.x
        val pageLocalY = worldPt.y - PageMetrics.pageTopWorld(pageIndex)

        // Apply the exact same transform sequence as buildPageToScreenMatrix
        val renderedScreenX = pageLocalX * vp.effectiveScale + vp.offsetXPx
        val renderedScreenY = (pageLocalY + PageMetrics.pageTopWorld(pageIndex)) * vp.effectiveScale + vp.offsetYPx

        assertEquals(touchPoint.x, renderedScreenX, 0.05f)
        assertEquals(touchPoint.y, renderedScreenY, 0.05f)
    }

    @Test
    fun pdfPageSerializationRoundTripPreservesPdfMetadata() {
        val originalPages = listOf(
            com.oretan.app.data.NotePage(
                id = "pdf-p1",
                paperStyle = com.oretan.app.data.PaperStyle.BLANK,
                pdfFilePath = "/data/user/0/com.oretan.app/files/pdfs/soal_cpns.pdf",
                pdfPageIndex = 0,
            ),
            com.oretan.app.data.NotePage(
                id = "scratch-p2",
                paperStyle = com.oretan.app.data.PaperStyle.GRID,
                pdfFilePath = null,
                pdfPageIndex = null,
            ),
        )

        val encoded = com.oretan.app.data.StrokeSerializer.serializePages(originalPages)
        val decoded = com.oretan.app.data.StrokeSerializer.deserializePages(encoded)

        assertEquals(2, decoded.size)
        assertTrue(decoded[0].isPdfPage)
        assertEquals("/data/user/0/com.oretan.app/files/pdfs/soal_cpns.pdf", decoded[0].pdfFilePath)
        assertEquals(0, decoded[0].pdfPageIndex)
        assertTrue(!decoded[1].isPdfPage)
        assertEquals(com.oretan.app.data.PaperStyle.GRID, decoded[1].paperStyle)
    }

    @Test
    fun textItemSerializationRoundTripPreservesFormatting() {
        val textItem = com.oretan.app.data.NoteTextItem(
            id = "t-1",
            text = "Soal No. 1: 2x - 3 = 7",
            x = 120f,
            y = 240f,
            fontSize = 34f,
            colorArgb = 0xFFF25252.toInt(),
            isBold = true,
        )
        val pages = listOf(
            com.oretan.app.data.NotePage(
                id = "p-1",
                texts = listOf(textItem),
            ),
        )

        val raw = com.oretan.app.data.StrokeSerializer.serializePages(pages)
        val decoded = com.oretan.app.data.StrokeSerializer.deserializePages(raw)

        assertEquals(1, decoded.size)
        assertEquals(1, decoded[0].texts.size)
        assertEquals(textItem, decoded[0].texts[0])
    }

    @Test
    fun imageItemSerializationRoundTripPreservesBounds() {
        val imgItem = com.oretan.app.data.NoteImageItem(
            id = "img-1",
            filePath = "/data/user/0/com.oretan.app/files/images/img_soal_1.webp",
            x = 36f,
            y = 140f,
            width = 460f,
            height = 310f,
            cropLeft = 0.08f,
            cropTop = 0.15f,
            cropRight = 0.92f,
            cropBottom = 0.78f,
        )
        val pages = listOf(
            com.oretan.app.data.NotePage(
                id = "p-img",
                images = listOf(imgItem),
            ),
        )

        val raw = com.oretan.app.data.StrokeSerializer.serializePages(pages)
        val decoded = com.oretan.app.data.StrokeSerializer.deserializePages(raw)

        assertEquals(1, decoded.size)
        assertEquals(1, decoded[0].images.size)
        assertEquals(imgItem, decoded[0].images[0])
    }
}
