package com.example.video

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextPaint
import androidx.core.content.res.ResourcesCompat
import kotlin.math.max
import kotlin.math.sin

object CaptionCanvasRenderer {

    /**
     * Renders the active word-by-word animated caption frame onto an Android Canvas at output resolution.
     * Supports all 6 animations, highlight pill boxes, outline strokes, glow halos, and all 10 Devanagari+Latin .ttf fonts.
     */
    fun drawCaptionOnCanvas(
        context: Context,
        canvas: Canvas,
        canvasWidth: Int,
        canvasHeight: Int,
        timelineMs: Long,
        lines: List<CaptionLine>,
        style: CaptionStyleConfig,
        typefaceCache: MutableMap<Int, Typeface?>,
    ) {
        val frame = CaptionLayoutEngine.findActiveCaptionFrame(lines, timelineMs) ?: return
        val words = frame.chunk.words
        if (words.isEmpty()) return

        val typeface = typefaceCache.getOrPut(style.font.fontResId) {
            runCatching { ResourcesCompat.getFont(context, style.font.fontResId) }.getOrNull()
        } ?: Typeface.DEFAULT_BOLD

        // Scale font size relative to 1080p-width reference (~360dp logical mobile width -> 3x pixel scale)
        val scaleFactor = canvasWidth / 360f
        val textSizePx = style.fontSizeSp * scaleFactor
        val outlinePx = style.outlineWidthSp * scaleFactor * 0.85f
        val spacePx = textSizePx * 0.30f

        val basePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            this.typeface = typeface
            textSize = textSizePx
            isFakeBoldText = true
        }

        val wordWidths = FloatArray(words.size) { idx ->
            basePaint.measureText(words[idx].word)
        }

        // Wrap into max 2 balanced visual rows inside 88% canvas width
        val maxLineWidth = canvasWidth * 0.88f
        val rows = mutableListOf<MutableList<Int>>()
        var currentRow = mutableListOf<Int>()
        var currentWidth = 0f
        for (i in words.indices) {
            val w = wordWidths[i]
            val addW = if (currentRow.isEmpty()) w else spacePx + w
            if (currentRow.isNotEmpty() && currentWidth + addW > maxLineWidth && rows.isEmpty()) {
                rows += currentRow
                currentRow = mutableListOf(i)
                currentWidth = w
            } else {
                currentRow += i
                currentWidth += addW
            }
        }
        if (currentRow.isNotEmpty()) rows += currentRow

        val fm = basePaint.fontMetrics
        val lineHeight = (fm.descent - fm.ascent) * 1.18f
        val totalBlockHeight = lineHeight * rows.size
        val maxRowWidth = rows.maxOfOrNull { row ->
            row.sumOf { wordWidths[it].toDouble() }.toFloat() + max(0, row.size - 1) * spacePx
        } ?: 0f

        val slideOffsetY = if (style.animation == CaptionAnimationStyle.SLIDE_UP) {
            (1f - frame.chunkEnterProgress) * (22f * scaleFactor)
        } else {
            0f
        }
        val chunkAlpha = if (style.animation == CaptionAnimationStyle.SLIDE_UP) {
            (frame.chunkEnterProgress * 255).toInt().coerceIn(30, 255)
        } else {
            255
        }

        val centerY = canvasHeight * style.verticalPosition.fractionY + slideOffsetY
        val blockTop = centerY - totalBlockHeight / 2f

        // Optional outer pill backdrop
        if (style.usePillBackground) {
            val padH = 14f * scaleFactor
            val padV = 8f * scaleFactor
            val rect = RectF(
                (canvasWidth - maxRowWidth) / 2f - padH,
                blockTop - padV,
                (canvasWidth + maxRowWidth) / 2f + padH,
                blockTop + totalBlockHeight + padV,
            )
            val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = style.pillBackgroundArgb.toInt()
                alpha = ((Color.alpha(color) * chunkAlpha) / 255).coerceIn(0, 255)
            }
            canvas.drawRoundRect(rect, 12f * scaleFactor, 12f * scaleFactor, pillPaint)
        }

        val strokePaint = TextPaint(basePaint).apply {
            this.style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
            strokeWidth = outlinePx
            color = style.outlineColorArgb.toInt()
            alpha = chunkAlpha
        }

        val fillPaint = TextPaint(basePaint).apply {
            this.style = Paint.Style.FILL
        }

        val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = style.activeHighlightBoxArgb.toInt()
            alpha = chunkAlpha
        }

        rows.forEachIndexed { rowIdx, wordIndices ->
            val rowWidth = wordIndices.sumOf { wordWidths[it].toDouble() }.toFloat() +
                max(0, wordIndices.size - 1) * spacePx
            var cursorX = (canvasWidth - rowWidth) / 2f
            val baselineY = blockTop + rowIdx * lineHeight - fm.ascent

            wordIndices.forEach { wordIdx ->
                val wordText = words[wordIdx].word
                val wWidth = wordWidths[wordIdx]

                val isVisible = if (style.animation == CaptionAnimationStyle.TYPEWRITER) {
                    wordIdx <= frame.activeWordIndex
                } else {
                    true
                }

                if (isVisible) {
                    val isActive = wordIdx == frame.activeWordIndex
                    val wordScale = when {
                        !isActive -> 1.0f
                        style.animation == CaptionAnimationStyle.POP_UP -> {
                            1.0f + 0.18f * sin(frame.activeWordProgress * Math.PI).toFloat().coerceAtLeast(0.55f)
                        }
                        style.animation == CaptionAnimationStyle.BOUNCE -> {
                            1.0f + 0.22f * sin(frame.activeWordProgress * Math.PI).toFloat().coerceAtLeast(0.45f)
                        }
                        else -> 1.0f
                    }
                    val bounceLiftY = if (isActive && style.animation == CaptionAnimationStyle.BOUNCE) {
                        -7f * scaleFactor * sin(frame.activeWordProgress * Math.PI).toFloat()
                    } else {
                        0f
                    }

                    canvas.save()
                    val wordCenterX = cursorX + wWidth / 2f
                    val wordCenterY = baselineY + (fm.ascent + fm.descent) / 2f + bounceLiftY
                    canvas.translate(wordCenterX, wordCenterY)
                    canvas.scale(wordScale, wordScale)
                    canvas.translate(-wordCenterX, -(baselineY + (fm.ascent + fm.descent) / 2f))

                    if (isActive && style.useActiveHighlightBox && Color.alpha(style.activeHighlightBoxArgb.toInt()) > 0) {
                        val hPad = 5f * scaleFactor
                        val vPad = 3f * scaleFactor
                        val highlightRect = RectF(
                            cursorX - hPad,
                            baselineY + fm.ascent - vPad,
                            cursorX + wWidth + hPad,
                            baselineY + fm.descent + vPad,
                        )
                        canvas.drawRoundRect(highlightRect, 6f * scaleFactor, 6f * scaleFactor, boxPaint)
                    }

                    fillPaint.color = if (isActive) {
                        style.activeWordColorArgb.toInt()
                    } else {
                        style.textColorArgb.toInt()
                    }
                    fillPaint.alpha = chunkAlpha

                    if (isActive && style.animation == CaptionAnimationStyle.GLOW) {
                        fillPaint.setShadowLayer(
                            14f * scaleFactor,
                            0f,
                            0f,
                            style.activeWordColorArgb.toInt(),
                        )
                    } else {
                        fillPaint.clearShadowLayer()
                    }

                    if (outlinePx > 0.4f) {
                        canvas.drawText(wordText, cursorX, baselineY, strokePaint)
                    }
                    canvas.drawText(wordText, cursorX, baselineY, fillPaint)
                    canvas.restore()
                }
                cursorX += wWidth + spacePx
            }
        }
    }
}
