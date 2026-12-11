package com.example

import com.example.data.remote.ApiQuotaAndKeyManager
import com.example.video.CaptionAnimationStyle
import com.example.video.CaptionFontOption
import com.example.video.CaptionLayoutEngine
import com.example.video.CaptionLine
import com.example.video.CaptionStyleConfig
import com.example.video.CaptionTemplatePreset
import com.example.video.ColorAdjustmentParams
import com.example.video.GeminiFlashCaptionService
import com.example.video.VideoAspectRatio
import com.example.video.VideoColorMatrixBuilder
import com.example.video.VideoFilterPreset
import com.example.video.VideoTimelineState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoEditorEngineTest {

    @Test
    fun timelineSplitDeleteTrimAndUndoWorkAccurately() {
        val initial = VideoTimelineState.initial(10_000L)
        assertEquals(1, initial.segments.size)
        assertEquals(10_000L, initial.totalTimelineDurationMs)

        // Split at 4s
        val split = initial.splitAtTimelineMs(4_000L)
        assertEquals(2, split.segments.size)
        assertEquals(0L, split.segments[0].sourceStartMs)
        assertEquals(4_000L, split.segments[0].sourceEndMs)
        assertEquals(4_000L, split.segments[1].sourceStartMs)
        assertEquals(10_000L, split.segments[1].sourceEndMs)
        assertTrue(split.canUndo)

        // Delete second segment (4s..10s)
        val afterDelete = split.deleteSelectedSegment()
        assertEquals(1, afterDelete.segments.size)
        assertEquals(4_000L, afterDelete.totalTimelineDurationMs)

        // Undo restores both segments
        val undoneDelete = afterDelete.undo()
        assertEquals(2, undoneDelete.segments.size)
        assertEquals(10_000L, undoneDelete.totalTimelineDurationMs)

        // Trim head 500ms & tail 1000ms
        val trimmedHead = undoneDelete.trimHeadToTimelineDelta(500L)
        val trimmedBoth = trimmedHead.trimTailToSourceMs(9_000L)
        assertEquals(8_500L, trimmedBoth.totalKeptSourceMs)

        // Speed 2.0x halves timeline duration and maps playhead to source accurately
        val fast = trimmedBoth.withSpeed(2.0f)
        assertEquals(4_250L, fast.totalTimelineDurationMs)
        val srcAt2s = fast.timelineMsToSourceMs(2_000L)
        assertEquals(4_500L, srcAt2s)
    }

    @Test
    fun colorMatrixFiltersGenerateValid20ElementTransforms() {
        assertEquals(8, VideoFilterPreset.entries.size)
        VideoFilterPreset.entries.forEach { preset ->
            val m = VideoColorMatrixBuilder.buildColorMatrix20(ColorAdjustmentParams(preset = preset))
            assertEquals(20, m.size)
            val (glMat, glOff) = VideoColorMatrixBuilder.toGlMatrixAndOffset(m)
            assertEquals(16, glMat.size)
            assertEquals(4, glOff.size)
        }

        // B&W produces identical luminance weights across R, G, B rows
        val bw = VideoColorMatrixBuilder.buildColorMatrix20(ColorAdjustmentParams(preset = VideoFilterPreset.BLACK_AND_WHITE))
        assertEquals(bw[0], bw[5], 0.001f)
        assertEquals(bw[1], bw[6], 0.001f)

        // Warm tint boosts Red diagonal above Blue diagonal
        val warm = VideoColorMatrixBuilder.buildColorMatrix20(ColorAdjustmentParams(preset = VideoFilterPreset.WARM))
        assertTrue(warm[0] > warm[12])
    }

    @Test
    fun captionChunkingHandles3To5WordsAndWordRedistribution() {
        val hindiLine = CaptionLine(
            startMs = 0L,
            endMs = 4_000L,
            text = "आज हम एक कमाल का वीडियो बना रहे हैं",
            words = CaptionLayoutEngine.redistributeWordTimings(
                "आज हम एक कमाल का वीडियो बना रहे हैं",
                0L,
                4_000L,
            ),
        )
        assertEquals(9, hindiLine.words.size)

        val chunks = CaptionLayoutEngine.groupLineInto3To5WordChunks(hindiLine, maxWordsPerChunk = 4)
        assertTrue(chunks.size >= 2)
        chunks.forEach { chunk ->
            assertTrue("Expected 2..5 words per chunk, got ${chunk.words.size}", chunk.words.size in 2..5)
        }

        val frame = CaptionLayoutEngine.findActiveCaptionFrame(listOf(hindiLine), 2_200L)
        assertNotNull(frame)
        val nonNullFrame = requireNotNull(frame)
        assertTrue(nonNullFrame.activeWordIndex in nonNullFrame.chunk.words.indices)
    }

    @Test
    fun captionTemplatesAnimationsFontsAndAspectRatiosComplete() {
        assertEquals(6, CaptionTemplatePreset.entries.size)
        assertEquals(6, CaptionAnimationStyle.entries.size)
        assertEquals(10, CaptionFontOption.entries.size)
        assertEquals(3, VideoAspectRatio.entries.size)

        CaptionTemplatePreset.entries.forEach { preset ->
            val cfg = CaptionStyleConfig.fromTemplate(preset)
            assertEquals(preset.font, cfg.font)
            assertEquals(preset.animation, cfg.animation)
        }
    }

    @Test
    fun splitPlainTextToTimedLinesGeneratesCleanWordTimings() {
        val lines = CaptionLayoutEngine.splitPlainTextToTimedLines(
            text = "Hello doston! Aaj hum naya video edit karenge.",
            totalDurationMs = 5_000L,
        )
        assertEquals(2, lines.size)
        assertTrue(lines[0].words.isNotEmpty())
        assertTrue(lines[1].endMs <= 5_000L)
        assertTrue(lines[1].startMs >= lines[0].endMs)
    }
}
