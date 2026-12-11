package com.example.video

import androidx.annotation.FontRes
import com.example.R
import java.io.File
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToLong

enum class VideoAspectRatio(
    val label: String,
    val ratioLabel: String,
    val aspectFloat: Float,
    val exportWidth: Int,
    val exportHeight: Int,
) {
    REELS_9_16("Reels / Shorts", "9:16", 9f / 16f, 720, 1280),
    YOUTUBE_16_9("YouTube", "16:9", 16f / 9f, 1280, 720),
    SQUARE_1_1("Square", "1:1", 1f, 1080, 1080),
}

enum class VideoFilterPreset(
    val label: String,
    val contrastBias: Float,
    val saturationBias: Float,
    val brightnessBias: Float,
    val tintR: Float,
    val tintG: Float,
    val tintB: Float,
    val isMonochrome: Boolean = false,
    val isSepia: Boolean = false,
) {
    ORIGINAL("Original", 1.0f, 1.0f, 0.0f, 1.0f, 1.0f, 1.0f),
    CINEMATIC("Cinematic", 1.16f, 0.92f, -0.03f, 0.98f, 1.01f, 1.06f),
    VIVID("Vivid", 1.12f, 1.38f, 0.02f, 1.02f, 1.02f, 1.02f),
    WARM("Warm", 1.04f, 1.12f, 0.02f, 1.10f, 1.02f, 0.88f),
    COOL("Cool", 1.06f, 1.05f, 0.0f, 0.89f, 1.00f, 1.13f),
    MOODY_DARK("Moody Dark", 1.24f, 0.78f, -0.10f, 0.94f, 0.96f, 1.04f),
    BLACK_AND_WHITE("B&W", 1.18f, 0.0f, 0.0f, 1.0f, 1.0f, 1.0f, isMonochrome = true),
    VINTAGE("Vintage", 1.05f, 0.72f, 0.03f, 1.12f, 1.02f, 0.82f, isSepia = true),
}

data class ColorAdjustmentParams(
    val preset: VideoFilterPreset = VideoFilterPreset.ORIGINAL,
    val brightness: Float = 0f,    // -0.5f .. +0.5f
    val contrast: Float = 1f,      // 0.5f .. 1.8f
    val saturation: Float = 1f,    // 0.0f .. 2.0f
)

object VideoColorMatrixBuilder {

    /**
     * Builds a standard Android 4x5 ColorMatrix (20 floats, row-major, translation column 4 in 0..255 space).
     * Identical math drives both OpenGL preview/export shaders and Android ColorMatrix previews.
     */
    fun buildColorMatrix20(params: ColorAdjustmentParams): FloatArray {
        val p = params.preset
        val totalContrast = (params.contrast * p.contrastBias).coerceIn(0.3f, 2.5f)
        val totalSaturation = if (p.isMonochrome) 0f else (params.saturation * p.saturationBias).coerceIn(0f, 2.5f)
        val totalBrightness = (params.brightness + p.brightnessBias).coerceIn(-0.6f, 0.6f)

        // Start with identity 4x5
        var m = identityMatrix()

        // 1. Saturation (Rec.709 luminance weights)
        val invSat = 1f - totalSaturation
        val lr = 0.2126f * invSat
        val lg = 0.7152f * invSat
        val lb = 0.0722f * invSat
        val satMat = floatArrayOf(
            lr + totalSaturation, lg, lb, 0f, 0f,
            lr, lg + totalSaturation, lb, 0f, 0f,
            lr, lg, lb + totalSaturation, 0f, 0f,
            0f, 0f, 0f, 1f, 0f,
        )
        m = multiplyColorMatrices(satMat, m)

        // 2. Sepia / Vintage warmth blend if enabled
        if (p.isSepia) {
            val sepia = floatArrayOf(
                0.76f, 0.24f, 0.08f, 0f, 0f,
                0.15f, 0.74f, 0.09f, 0f, 0f,
                0.10f, 0.20f, 0.54f, 0f, 0f,
                0f, 0f, 0f, 1f, 0f,
            )
            m = multiplyColorMatrices(sepia, m)
        }

        // 3. Preset tint + contrast + brightness
        val translate255 = (totalBrightness * 255f) + 127.5f * (1f - totalContrast)
        val scaleTintAndContrast = floatArrayOf(
            totalContrast * p.tintR, 0f, 0f, 0f, translate255,
            0f, totalContrast * p.tintG, 0f, 0f, translate255,
            0f, 0f, totalContrast * p.tintB, 0f, translate255,
            0f, 0f, 0f, 1f, 0f,
        )
        m = multiplyColorMatrices(scaleTintAndContrast, m)
        return m
    }

    /**
     * Converts the 4x5 Android ColorMatrix into:
     * - 16 floats (4x4 column-major matrix for GLSL `mat4 uColorMatrix`)
     * - 4 floats (normalized 0..1 offset for GLSL `vec4 uColorOffset`)
     */
    fun toGlMatrixAndOffset(matrix20: FloatArray): Pair<FloatArray, FloatArray> {
        // GLSL column-major 4x4: col c, row r -> index c*4 + r
        val glMat = FloatArray(16)
        for (row in 0 until 4) {
            for (col in 0 until 4) {
                glMat[col * 4 + row] = matrix20[row * 5 + col]
            }
        }
        val glOffset = floatArrayOf(
            matrix20[4] / 255f,
            matrix20[9] / 255f,
            matrix20[14] / 255f,
            matrix20[19] / 255f,
        )
        return glMat to glOffset
    }

    private fun identityMatrix(): FloatArray = floatArrayOf(
        1f, 0f, 0f, 0f, 0f,
        0f, 1f, 0f, 0f, 0f,
        0f, 0f, 1f, 0f, 0f,
        0f, 0f, 0f, 1f, 0f,
    )

    private fun multiplyColorMatrices(a: FloatArray, b: FloatArray): FloatArray {
        val out = FloatArray(20)
        for (row in 0 until 4) {
            val rowOff = row * 5
            for (col in 0 until 4) {
                var sum = 0f
                for (k in 0 until 4) {
                    sum += a[rowOff + k] * b[k * 5 + col]
                }
                out[rowOff + col] = sum
            }
            var trans = a[rowOff + 4]
            for (k in 0 until 4) {
                trans += a[rowOff + k] * b[k * 5 + 4]
            }
            out[rowOff + 4] = trans
        }
        return out
    }
}

data class VideoClipSegment(
    val id: String = UUID.randomUUID().toString().take(8),
    val sourceStartMs: Long,
    val sourceEndMs: Long,
) {
    val sourceDurationMs: Long
        get() = (sourceEndMs - sourceStartMs).coerceAtLeast(0L)
}

data class VideoTimelineState(
    val sourceDurationMs: Long = 0L,
    val segments: List<VideoClipSegment> = emptyList(),
    val selectedSegmentId: String? = null,
    val speed: Float = 1.0f, // 0.5x .. 2.0x
    val undoStack: List<List<VideoClipSegment>> = emptyList(),
) {
    val totalKeptSourceMs: Long
        get() = segments.sumOf { it.sourceDurationMs }

    val totalTimelineDurationMs: Long
        get() = if (speed <= 0f) totalKeptSourceMs else (totalKeptSourceMs / speed).roundToLong()

    val canUndo: Boolean
        get() = undoStack.isNotEmpty()

    companion object {
        private const val MIN_SEGMENT_SOURCE_MS = 250L

        fun initial(durationMs: Long): VideoTimelineState {
            val safeDuration = durationMs.coerceAtLeast(500L)
            val seg = VideoClipSegment(id = "seg_1", sourceStartMs = 0L, sourceEndMs = safeDuration)
            return VideoTimelineState(
                sourceDurationMs = safeDuration,
                segments = listOf(seg),
                selectedSegmentId = seg.id,
                speed = 1.0f,
                undoStack = emptyList(),
            )
        }
    }

    fun selectSegment(segmentId: String?): VideoTimelineState =
        copy(selectedSegmentId = segmentId)

    fun withSpeed(newSpeed: Float): VideoTimelineState =
        copy(speed = newSpeed.coerceIn(0.5f, 2.0f))

    fun timelineMsToSourceMs(timelineMs: Long): Long {
        if (segments.isEmpty()) return 0L
        var remainingSourceMs = (timelineMs.coerceAtLeast(0L) * speed).roundToLong()
        for (seg in segments) {
            val dur = seg.sourceDurationMs
            if (remainingSourceMs <= dur) {
                return (seg.sourceStartMs + remainingSourceMs).coerceIn(seg.sourceStartMs, seg.sourceEndMs)
            }
            remainingSourceMs -= dur
        }
        return segments.last().sourceEndMs
    }

    fun sourceMsToTimelineMs(sourceMs: Long): Long {
        if (segments.isEmpty()) return 0L
        var accSource = 0L
        for (seg in segments) {
            if (sourceMs in seg.sourceStartMs..seg.sourceEndMs) {
                accSource += (sourceMs - seg.sourceStartMs)
                return (accSource / speed).roundToLong()
            }
            accSource += seg.sourceDurationMs
        }
        return totalTimelineDurationMs
    }

    fun findSegmentIndexAtTimelineMs(timelineMs: Long): Int {
        if (segments.isEmpty()) return -1
        var accTimeline = 0L
        segments.forEachIndexed { idx, seg ->
            val segTimelineDur = (seg.sourceDurationMs / speed).roundToLong()
            if (timelineMs <= accTimeline + segTimelineDur || idx == segments.lastIndex) {
                return idx
            }
            accTimeline += segTimelineDur
        }
        return segments.lastIndex
    }

    fun trimHeadToTimelineDelta(newStartSourceMs: Long): VideoTimelineState {
        val first = segments.firstOrNull() ?: return this
        val clampedStart = newStartSourceMs.coerceIn(0L, (first.sourceEndMs - MIN_SEGMENT_SOURCE_MS).coerceAtLeast(0L))
        if (clampedStart == first.sourceStartMs) return this
        val updated = segments.toMutableList()
        updated[0] = first.copy(sourceStartMs = clampedStart)
        return copy(
            segments = updated,
            undoStack = (undoStack + listOf(segments)).takeLast(20),
        )
    }

    fun trimTailToSourceMs(newEndSourceMs: Long): VideoTimelineState {
        val last = segments.lastOrNull() ?: return this
        val clampedEnd = newEndSourceMs.coerceIn(
            (last.sourceStartMs + MIN_SEGMENT_SOURCE_MS).coerceAtMost(sourceDurationMs),
            sourceDurationMs,
        )
        if (clampedEnd == last.sourceEndMs) return this
        val updated = segments.toMutableList()
        updated[updated.lastIndex] = last.copy(sourceEndMs = clampedEnd)
        return copy(
            segments = updated,
            undoStack = (undoStack + listOf(segments)).takeLast(20),
        )
    }

    fun splitAtTimelineMs(timelineMs: Long): VideoTimelineState {
        if (segments.isEmpty()) return this
        var accTimeline = 0L
        for (i in segments.indices) {
            val seg = segments[i]
            val segTimelineDur = (seg.sourceDurationMs / speed).roundToLong()
            val segEndTimeline = accTimeline + segTimelineDur
            if (timelineMs in accTimeline..segEndTimeline) {
                val localSourceOffset = ((timelineMs - accTimeline) * speed).roundToLong()
                val splitSourceMs = seg.sourceStartMs + localSourceOffset
                if (splitSourceMs - seg.sourceStartMs < MIN_SEGMENT_SOURCE_MS ||
                    seg.sourceEndMs - splitSourceMs < MIN_SEGMENT_SOURCE_MS
                ) {
                    return this
                }
                val left = seg.copy(id = "${seg.id}_L_${UUID.randomUUID().toString().take(3)}", sourceEndMs = splitSourceMs)
                val right = seg.copy(id = "${seg.id}_R_${UUID.randomUUID().toString().take(3)}", sourceStartMs = splitSourceMs)
                val nextSegments = segments.toMutableList().apply {
                    removeAt(i)
                    add(i, left)
                    add(i + 1, right)
                }
                return copy(
                    segments = nextSegments,
                    selectedSegmentId = right.id,
                    undoStack = (undoStack + listOf(segments)).takeLast(20),
                )
            }
            accTimeline = segEndTimeline
        }
        return this
    }

    fun deleteSelectedSegment(): VideoTimelineState {
        if (segments.size <= 1) return this
        val targetId = selectedSegmentId ?: return this
        val next = segments.filterNot { it.id == targetId }
        if (next.size == segments.size || next.isEmpty()) return this
        return copy(
            segments = next,
            selectedSegmentId = next.firstOrNull()?.id,
            undoStack = (undoStack + listOf(segments)).takeLast(20),
        )
    }

    fun undo(): VideoTimelineState {
        val prev = undoStack.lastOrNull() ?: return this
        return copy(
            segments = prev,
            selectedSegmentId = prev.firstOrNull()?.id,
            undoStack = undoStack.dropLast(1),
        )
    }
}

enum class CaptionLanguageMode(
    val label: String,
    val whisperLanguageCode: String?,
    val whisperPromptHint: String,
    val geminiInstruction: String,
) {
    HINDI_DEVANAGARI(
        label = "Hindi (Devanagari)",
        whisperLanguageCode = "hi",
        whisperPromptHint = "नमस्ते दोस्तों, आज की वीडियो में आपका स्वागत है।",
        geminiInstruction = "Transcribe accurately in clean Hindi Devanagari script.",
    ),
    HINGLISH(
        label = "Hinglish",
        whisperLanguageCode = "hi",
        whisperPromptHint = "Namaste doston, aaj ki video mein aapka swagat hai. Full Hinglish casual tone.",
        geminiInstruction = "Transcribe spoken Hindi/Haryanvi/English audio in clean Romanized Hinglish (Latin alphabet, e.g., 'Aaj hum baat karenge').",
    ),
    ENGLISH(
        label = "English",
        whisperLanguageCode = "en",
        whisperPromptHint = "Clean natural English captions with accurate punctuation.",
        geminiInstruction = "Transcribe accurately in clean English.",
    ),
}

enum class CaptionAnimationStyle(val label: String) {
    WORD_HIGHLIGHT("Word Highlight"),
    POP_UP("Pop-Up"),
    BOUNCE("Bounce"),
    TYPEWRITER("Typewriter"),
    SLIDE_UP("Slide-Up"),
    GLOW("Glow"),
}

enum class CaptionFontOption(
    val displayName: String,
    @FontRes val fontResId: Int,
) {
    POPPINS("Poppins", R.font.poppins),
    HIND("Hind", R.font.hind),
    NOTO_DEVANAGARI("Noto Devanagari", R.font.noto_sans_devanagari),
    TEKO("Teko", R.font.teko),
    MUKTA("Mukta", R.font.mukta),
    KHAND("Khand", R.font.khand),
    BALOO_2("Baloo 2", R.font.baloo_2),
    RAJDHANI("Rajdhani", R.font.rajdhani),
    MARTEL_SANS("Martel Sans", R.font.martel_sans),
    ROZHA_ONE("Rozha One", R.font.rozha_one),
}

enum class CaptionVerticalPosition(val label: String, val fractionY: Float) {
    TOP("Top", 0.16f),
    CENTER("Center", 0.50f),
    BOTTOM("Bottom", 0.80f),
}

enum class CaptionTemplatePreset(
    val label: String,
    val font: CaptionFontOption,
    val animation: CaptionAnimationStyle,
    val textColorArgb: Long,
    val activeWordColorArgb: Long,
    val activeHighlightBoxArgb: Long,
    val useActiveHighlightBox: Boolean,
    val outlineColorArgb: Long,
    val outlineWidthSp: Float,
    val usePillBackground: Boolean,
    val pillBackgroundArgb: Long,
    val fontSizeSp: Float,
) {
    YELLOW_POP(
        label = "Yellow Pop",
        font = CaptionFontOption.TEKO,
        animation = CaptionAnimationStyle.POP_UP,
        textColorArgb = 0xFFFFFFFFL,
        activeWordColorArgb = 0xFFFFE600L,
        activeHighlightBoxArgb = 0x00000000L,
        useActiveHighlightBox = false,
        outlineColorArgb = 0xFF000000L,
        outlineWidthSp = 6f,
        usePillBackground = false,
        pillBackgroundArgb = 0xAA000000L,
        fontSizeSp = 30f,
    ),
    NEON_GREEN_BOX(
        label = "Neon Green Box",
        font = CaptionFontOption.POPPINS,
        animation = CaptionAnimationStyle.BOUNCE,
        textColorArgb = 0xFFFFFFFFL,
        activeWordColorArgb = 0xFF091205L,
        activeHighlightBoxArgb = 0xFF39FF14L,
        useActiveHighlightBox = true,
        outlineColorArgb = 0xFF000000L,
        outlineWidthSp = 4f,
        usePillBackground = true,
        pillBackgroundArgb = 0xB3000000L,
        fontSizeSp = 26f,
    ),
    CLASSIC_OUTLINE(
        label = "Classic White-Black",
        font = CaptionFontOption.HIND,
        animation = CaptionAnimationStyle.WORD_HIGHLIGHT,
        textColorArgb = 0xFFFFFFFFL,
        activeWordColorArgb = 0xFF4CC9F0L,
        activeHighlightBoxArgb = 0x00000000L,
        useActiveHighlightBox = false,
        outlineColorArgb = 0xFF000000L,
        outlineWidthSp = 7f,
        usePillBackground = false,
        pillBackgroundArgb = 0x99000000L,
        fontSizeSp = 27f,
    ),
    COLORFUL_BOLD(
        label = "Colorful Bold",
        font = CaptionFontOption.BALOO_2,
        animation = CaptionAnimationStyle.BOUNCE,
        textColorArgb = 0xFFFFF8E7L,
        activeWordColorArgb = 0xFFFF4D6DL,
        activeHighlightBoxArgb = 0xFFFFE066L,
        useActiveHighlightBox = true,
        outlineColorArgb = 0xFF1A1A2EL,
        outlineWidthSp = 5f,
        usePillBackground = false,
        pillBackgroundArgb = 0xAA101018L,
        fontSizeSp = 28f,
    ),
    MINIMAL_CINEMA(
        label = "Minimal Cinema",
        font = CaptionFontOption.MUKTA,
        animation = CaptionAnimationStyle.SLIDE_UP,
        textColorArgb = 0xFFF5F5F5L,
        activeWordColorArgb = 0xFFFFD166L,
        activeHighlightBoxArgb = 0x00000000L,
        useActiveHighlightBox = false,
        outlineColorArgb = 0xFF000000L,
        outlineWidthSp = 3f,
        usePillBackground = true,
        pillBackgroundArgb = 0xBF121212L,
        fontSizeSp = 23f,
    ),
    FIRE_GRADIENT(
        label = "Fire Gradient",
        font = CaptionFontOption.KHAND,
        animation = CaptionAnimationStyle.GLOW,
        textColorArgb = 0xFFFFE5B4L,
        activeWordColorArgb = 0xFFFF5400L,
        activeHighlightBoxArgb = 0xFFFF9E00L,
        useActiveHighlightBox = false,
        outlineColorArgb = 0xFF240000L,
        outlineWidthSp = 6f,
        usePillBackground = false,
        pillBackgroundArgb = 0xA6000000L,
        fontSizeSp = 29f,
    ),
}

data class CaptionWordTiming(
    val word: String,
    val startMs: Long,
    val endMs: Long,
)

data class CaptionLine(
    val id: String = UUID.randomUUID().toString().take(8),
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val words: List<CaptionWordTiming> = emptyList(),
)

data class CaptionChunk(
    val startMs: Long,
    val endMs: Long,
    val words: List<CaptionWordTiming>,
)

data class ActiveCaptionFrame(
    val chunk: CaptionChunk,
    val activeWordIndex: Int,
    val chunkEnterProgress: Float, // 0..1 within first 180ms of chunk
    val activeWordProgress: Float, // 0..1 inside active word
)

data class CaptionStyleConfig(
    val template: CaptionTemplatePreset = CaptionTemplatePreset.YELLOW_POP,
    val font: CaptionFontOption = CaptionTemplatePreset.YELLOW_POP.font,
    val animation: CaptionAnimationStyle = CaptionTemplatePreset.YELLOW_POP.animation,
    val fontSizeSp: Float = CaptionTemplatePreset.YELLOW_POP.fontSizeSp,
    val textColorArgb: Long = CaptionTemplatePreset.YELLOW_POP.textColorArgb,
    val activeWordColorArgb: Long = CaptionTemplatePreset.YELLOW_POP.activeWordColorArgb,
    val activeHighlightBoxArgb: Long = CaptionTemplatePreset.YELLOW_POP.activeHighlightBoxArgb,
    val useActiveHighlightBox: Boolean = CaptionTemplatePreset.YELLOW_POP.useActiveHighlightBox,
    val outlineColorArgb: Long = CaptionTemplatePreset.YELLOW_POP.outlineColorArgb,
    val outlineWidthSp: Float = CaptionTemplatePreset.YELLOW_POP.outlineWidthSp,
    val usePillBackground: Boolean = CaptionTemplatePreset.YELLOW_POP.usePillBackground,
    val pillBackgroundArgb: Long = CaptionTemplatePreset.YELLOW_POP.pillBackgroundArgb,
    val verticalPosition: CaptionVerticalPosition = CaptionVerticalPosition.BOTTOM,
) {
    companion object {
        fun fromTemplate(preset: CaptionTemplatePreset, keepPosition: CaptionVerticalPosition = CaptionVerticalPosition.BOTTOM): CaptionStyleConfig =
            CaptionStyleConfig(
                template = preset,
                font = preset.font,
                animation = preset.animation,
                fontSizeSp = preset.fontSizeSp,
                textColorArgb = preset.textColorArgb,
                activeWordColorArgb = preset.activeWordColorArgb,
                activeHighlightBoxArgb = preset.activeHighlightBoxArgb,
                useActiveHighlightBox = preset.useActiveHighlightBox,
                outlineColorArgb = preset.outlineColorArgb,
                outlineWidthSp = preset.outlineWidthSp,
                usePillBackground = preset.usePillBackground,
                pillBackgroundArgb = preset.pillBackgroundArgb,
                verticalPosition = keepPosition,
            )
    }
}

object CaptionLayoutEngine {

    /**
     * Ensures every CaptionLine has accurate per-word timings matching its text.
     * When a user edits a line's text (e.g. fixing Hindi/Haryanvi spellings) or start/end time,
     * this distributes word boundaries proportionally by character weight across [startMs..endMs].
     */
    fun redistributeWordTimings(
        text: String,
        startMs: Long,
        endMs: Long,
    ): List<CaptionWordTiming> {
        val safeStart = startMs.coerceAtLeast(0L)
        val safeEnd = endMs.coerceAtLeast(safeStart + 120L)
        val tokens = text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return emptyList()
        val totalDur = (safeEnd - safeStart).coerceAtLeast(tokens.size * 40L)
        val weights = tokens.map { token -> token.length.coerceAtLeast(2).toDouble() }
        val sumWeights = weights.sum().coerceAtLeast(1.0)

        var cursor = safeStart
        return tokens.mapIndexed { idx, word ->
            val wordDur = if (idx == tokens.lastIndex) {
                (safeEnd - cursor).coerceAtLeast(40L)
            } else {
                ((weights[idx] / sumWeights) * totalDur).roundToLong().coerceAtLeast(40L)
            }
            val wEnd = (cursor + wordDur).coerceAtMost(safeEnd).coerceAtLeast(cursor + 20L)
            CaptionWordTiming(word = word, startMs = cursor, endMs = wEnd).also {
                cursor = wEnd
            }
        }
    }

    /**
     * Breaks each CaptionLine into crisp 3–5 word pages (default max 4 words per visual chunk)
     * so mobile Reels/Shorts captions stay punchy and readable.
     */
    fun groupLineInto3To5WordChunks(line: CaptionLine, maxWordsPerChunk: Int = 4): List<CaptionChunk> {
        val safeMax = maxWordsPerChunk.coerceIn(3, 5)
        val words = if (line.words.isNotEmpty()) {
            line.words
        } else {
            redistributeWordTimings(line.text, line.startMs, line.endMs)
        }
        if (words.isEmpty()) return emptyList()
        if (words.size <= safeMax) {
            return listOf(CaptionChunk(startMs = line.startMs, endMs = line.endMs, words = words))
        }

        val chunks = mutableListOf<CaptionChunk>()
        var idx = 0
        while (idx < words.size) {
            val remaining = words.size - idx
            val takeCount = when {
                remaining <= safeMax -> remaining
                remaining == safeMax + 1 -> 3 // avoid lonely 1-word trailing chunk
                else -> safeMax
            }
            val slice = words.subList(idx, idx + takeCount)
            chunks += CaptionChunk(
                startMs = slice.first().startMs,
                endMs = slice.last().endMs,
                words = slice,
            )
            idx += takeCount
        }
        return chunks
    }

    fun buildAllChunks(lines: List<CaptionLine>, maxWordsPerChunk: Int = 4): List<CaptionChunk> =
        lines.sortedBy { it.startMs }
            .flatMap { groupLineInto3To5WordChunks(it, maxWordsPerChunk) }

    fun findActiveCaptionFrame(lines: List<CaptionLine>, timeMs: Long): ActiveCaptionFrame? {
        if (lines.isEmpty()) return null
        val chunks = buildAllChunks(lines)
        val chunk = chunks.firstOrNull { timeMs in it.startMs..it.endMs } ?: return null
        if (chunk.words.isEmpty()) return null

        var activeIdx = 0
        var minDist = Long.MAX_VALUE
        chunk.words.forEachIndexed { idx, w ->
            if (timeMs in w.startMs..w.endMs) {
                activeIdx = idx
                minDist = 0L
            } else {
                val dist = minOf(abs(timeMs - w.startMs), abs(timeMs - w.endMs))
                if (dist < minDist) {
                    minDist = dist
                    activeIdx = idx
                }
            }
        }
        val activeWord = chunk.words[activeIdx]
        val wordDur = (activeWord.endMs - activeWord.startMs).coerceAtLeast(80L).toFloat()
        val wordProgress = ((timeMs - activeWord.startMs).toFloat() / wordDur).coerceIn(0f, 1f)
        val chunkEnterProgress = ((timeMs - chunk.startMs).toFloat() / 180f).coerceIn(0f, 1f)
        return ActiveCaptionFrame(
            chunk = chunk,
            activeWordIndex = activeIdx,
            chunkEnterProgress = chunkEnterProgress,
            activeWordProgress = wordProgress,
        )
    }

    /**
     * Converts raw speech/transcript text into evenly timed lines when no timestamps exist.
     */
    fun splitPlainTextToTimedLines(text: String, totalDurationMs: Long): List<CaptionLine> {
        val clean = text.trim()
        if (clean.isEmpty()) return emptyList()
        val sentences = clean
            .split(Regex("(?<=[.!?।\\n])\\s+"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .ifEmpty { listOf(clean) }

        val safeDur = totalDurationMs.coerceAtLeast(1500L)
        val totalChars = sentences.sumOf { it.length.coerceAtLeast(1) }.toDouble()
        var cursor = 0L
        return sentences.mapIndexed { idx, sentence ->
            val segDur = if (idx == sentences.lastIndex) {
                (safeDur - cursor).coerceAtLeast(400L)
            } else {
                ((sentence.length.toDouble() / totalChars) * safeDur).roundToLong().coerceAtLeast(450L)
            }
            val start = cursor
            val end = (cursor + segDur).coerceAtMost(safeDur)
            cursor = end
            CaptionLine(
                startMs = start,
                endMs = end,
                text = sentence,
                words = redistributeWordTimings(sentence, start, end),
            )
        }
    }
}

data class AttachedVoiceSource(
    val id: String,
    val label: String,
    val sourceType: String, // "AI Voiceover" | "Cloned Voice" | "Imported Audio"
    val file: File,
    val durationMs: Long,
)

data class AudioMixConfig(
    val originalVolume: Float = 1.0f, // 0f..1.5f
    val originalMuted: Boolean = false,
    val voiceVolume: Float = 1.0f,    // 0f..1.5f
    val voiceMuted: Boolean = false,
)

sealed interface VideoExportStatus {
    data object Idle : VideoExportStatus
    data class Exporting(val progress: Float, val stageLabel: String) : VideoExportStatus
    data class Success(val savedDisplayName: String, val outputFile: File) : VideoExportStatus
    data class Error(val message: String) : VideoExportStatus
}
