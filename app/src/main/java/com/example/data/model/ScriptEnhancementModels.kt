package com.example.data.model

enum class EnhanceIntensity(val label: String, val promptGuidance: String) {
    LIGHT(
        label = "Light",
        promptGuidance = "LIGHT intensity: Add only 1-2 essential tags across the entire script. Keep nearly all lines completely untouched and natural.",
    ),
    BALANCED(
        label = "Balanced",
        promptGuidance = "BALANCED intensity: Add 2-4 well-placed tags at true emotional peaks, dramatic transitions, or clear punchlines. Leave routine narrative lines untagged.",
    ),
    DRAMATIC(
        label = "Dramatic",
        promptGuidance = "DRAMATIC intensity: Add expressive emotional shifts, strategic suspense pauses, and energetic pacing cues where appropriate while still keeping neutral transitions natural.",
    ),
}

enum class TagKind {
    EMOTION_ENERGY,
    EMOTION_TONE,
    PAUSE,
    SFX,
}

enum class SfxType(
    val key: String,
    val canonicalTag: String,
    val displayName: String,
    val isNaturalEngine: Boolean,
) {
    WHOOSH("whoosh", "[sfx: whoosh]", "Whoosh", false),
    POP("pop", "[sfx: pop]", "Pop", false),
    BASS_DROP("bass_drop", "[sfx: bass drop]", "Bass Drop", false),
    HEARTBEAT("heartbeat", "[sfx: heartbeat]", "Heartbeat", false),
    DRUMROLL("drumroll", "[sfx: drumroll]", "Drumroll", false),
    ALERT_BEEP("alert_beep", "[sfx: alert beep]", "Alert Beep", false),
    COUNTDOWN("countdown", "[sfx: countdown]", "Countdown", false),
    APPLAUSE("applause", "[sfx: applause]", "Applause", true),
    RAIN("rain", "[sfx: rain]", "Rain", true),
    CROWD("crowd", "[sfx: crowd]", "Crowd", true);

    companion object {
        fun fromTagName(raw: String): SfxType? {
            val norm = raw.trim().lowercase()
                .removePrefix("sfx:")
                .removePrefix("sfx")
                .trim()
                .replace("-", " ")
                .replace("_", " ")
            return when {
                norm == "whoosh" || norm == "swoosh" || norm == "swish" -> WHOOSH
                norm == "pop" || norm == "bubble" || norm == "click" -> POP
                norm == "bass drop" || norm == "bassdrop" || norm == "drop" || norm == "boom" -> BASS_DROP
                norm == "heartbeat" || norm == "heart beat" -> HEARTBEAT
                norm == "drumroll" || norm == "drum roll" -> DRUMROLL
                norm == "alert beep" || norm == "alert" || norm == "beep" || norm == "ping" -> ALERT_BEEP
                norm == "countdown" || norm == "count down" -> COUNTDOWN
                norm == "applause" || norm == "clap" || norm == "clapping" -> APPLAUSE
                norm == "rain" || norm == "rainfall" -> RAIN
                norm == "crowd" || norm == "cheering" || norm == "audience" -> CROWD
                else -> null
            }
        }
    }
}

data class TagCatalogItem(
    val canonicalTag: String,
    val label: String,
    val kind: TagKind,
    val directorStyle: String? = null,
    val pauseSeconds: Float? = null,
    val sfxType: SfxType? = null,
)

data class ParsedScriptTag(
    val occurrenceIndex: Int,
    val start: Int,
    val end: Int,
    val rawText: String,
    val item: TagCatalogItem,
)

data class SfxCueSpec(
    val sfxType: SfxType,
    val charOffsetNormalized: Float, // 0.0..1.0 across clean spoken chars
    val segmentBoundaryIndex: Int?,   // non-null when tied directly to segment boundary
)

data class PauseCueSpec(
    val durationSeconds: Float,
    val charOffsetNormalized: Float,
    val segmentBoundaryIndex: Int,
)

data class ParsedSpeechSegment(
    val cleanText: String,
    val emotionTag: String?,
    val directorStyle: String,
    val inlineCuePrefix: String?,
    val insertPauseBeforeSec: Float,
    val sfxBefore: List<SfxType>,
    val sfxAfter: List<SfxType>,
)

data class ParsedSynthesisPlan(
    val segments: List<ParsedSpeechSegment>,
    val pauseCues: List<PauseCueSpec>,
    val sfxCues: List<SfxCueSpec>,
    val fullCleanText: String,
    val hasInlineTags: Boolean,
)

object ScriptTagCatalog {
    val emotions: List<TagCatalogItem> = listOf(
        TagCatalogItem(
            canonicalTag = "[excited]",
            label = "Excited",
            kind = TagKind.EMOTION_ENERGY,
            directorStyle = "high-pitched, fast-paced, bursting with authentic joyful energy, dynamic celebratory inflection",
        ),
        TagCatalogItem(
            canonicalTag = "[laugh]",
            label = "Laugh",
            kind = TagKind.EMOTION_ENERGY,
            directorStyle = "warm genuine chuckle and amused smiling delivery, light upbeat cadence, naturally laughing",
        ),
        TagCatalogItem(
            canonicalTag = "[angry]",
            label = "Angry",
            kind = TagKind.EMOTION_ENERGY,
            directorStyle = "intense, sharp, forceful elevated vocal projection, tight urgent pace, raw gritty frustration",
        ),
        TagCatalogItem(
            canonicalTag = "[slow]",
            label = "Slow",
            kind = TagKind.EMOTION_TONE,
            directorStyle = "slow, deliberate, calm unhurried pacing, lowered relaxed pitch, gentle reflective spacing",
        ),
        TagCatalogItem(
            canonicalTag = "[serious]",
            label = "Serious",
            kind = TagKind.EMOTION_TONE,
            directorStyle = "deep, grounded, grave and authoritative tone, steady serious pitch, earnest gravity without humor",
        ),
        TagCatalogItem(
            canonicalTag = "[whisper]",
            label = "Whisper",
            kind = TagKind.EMOTION_TONE,
            directorStyle = "soft, breathy, close-mic hushed whisper, quiet secretive intensity",
        ),
    )

    val pauses: List<TagCatalogItem> = listOf(
        TagCatalogItem(
            canonicalTag = "[pause 0.7s]",
            label = "Pause 0.7s",
            kind = TagKind.PAUSE,
            pauseSeconds = 0.7f,
        ),
        TagCatalogItem(
            canonicalTag = "[pause 1.5s]",
            label = "Pause 1.5s",
            kind = TagKind.PAUSE,
            pauseSeconds = 1.5f,
        ),
        TagCatalogItem(
            canonicalTag = "[pause 2.5s]",
            label = "Pause 2.5s",
            kind = TagKind.PAUSE,
            pauseSeconds = 2.5f,
        ),
    )

    val soundEffects: List<TagCatalogItem> = SfxType.entries.map { sfx ->
        TagCatalogItem(
            canonicalTag = sfx.canonicalTag,
            label = "SFX: ${sfx.displayName}",
            kind = TagKind.SFX,
            sfxType = sfx,
        )
    }

    val allCatalogItems: List<TagCatalogItem> = emotions + pauses + soundEffects

    fun resolveTag(rawToken: String): TagCatalogItem? {
        val inner = rawToken.trim()
            .removePrefix("[")
            .removeSuffix("]")
            .removePrefix("<")
            .removeSuffix(">")
            .trim()
            .lowercase()

        // Emotion aliases
        when (inner) {
            "excited", "hype", "happy", "energetic", "joyful" -> return emotions[0]
            "laugh", "laughs", "laughing", "chuckle" -> return emotions[1]
            "angry", "furious", "mad" -> return emotions[2]
            "slow", "calm", "softly" -> return emotions[3]
            "serious", "grave", "intense" -> return emotions[4]
            "whisper", "whispers", "whispering" -> return emotions[5]
            "sigh", "sighs" -> return emotions[3]
        }

        // Pause aliases
        if (inner == "short pause" || inner == "pause") {
            return pauses[0]
        }
        val pauseMatch = Regex("^pause\\s*([0-9]+(?:\\.[0-9]+)?)\\s*s?$").find(inner)
        if (pauseMatch != null) {
            val secs = pauseMatch.groupValues[1].toFloatOrNull()?.coerceIn(0.3f, 4.0f) ?: 1.0f
            val best = pauses.minByOrNull { kotlin.math.abs((it.pauseSeconds ?: 1.0f) - secs) }
            return TagCatalogItem(
                canonicalTag = "[pause ${"%.1f".format(secs).removeSuffix(".0")}s]",
                label = "Pause ${"%.1f".format(secs).removeSuffix(".0")}s",
                kind = TagKind.PAUSE,
                pauseSeconds = secs,
            ).let { if (kotlin.math.abs((best?.pauseSeconds ?: 0f) - secs) < 0.15f) best!! else it }
        }

        // SFX aliases
        val sfx = SfxType.fromTagName(inner)
        if (sfx != null) {
            return soundEffects.firstOrNull { it.sfxType == sfx }
        }

        return null
    }
}

object ScriptTagParser {
    private val TAG_REGEX = Regex("\\[[^\\]\\r\\n]{1,40}]|<[^>\\r\\n]{1,30}>")
    private val ANY_BRACKET_SCRUB_REGEX = Regex("\\[[^\\]]*]|<[^>]*>")
    private val FUNNY_WORDS_REGEX = Regex(
        "haha|hehe|lol|joke|funny|comedy|roast|meme|मज़ाक|हँस|हंस|चुटकुला|कॉमेडी|ब्याह|नागिन|ताऊ|हास्य",
        RegexOption.IGNORE_CASE,
    )

    fun extractTags(script: String): List<ParsedScriptTag> {
        val result = mutableListOf<ParsedScriptTag>()
        var idx = 0
        TAG_REGEX.findAll(script).forEach { match ->
            val resolved = ScriptTagCatalog.resolveTag(match.value)
            if (resolved != null) {
                result += ParsedScriptTag(
                    occurrenceIndex = idx++,
                    start = match.range.first,
                    end = match.range.last + 1,
                    rawText = match.value,
                    item = resolved,
                )
            }
        }
        return result
    }

    fun removeTagAt(script: String, occurrenceIndex: Int): String {
        val tags = extractTags(script)
        val target = tags.firstOrNull { it.occurrenceIndex == occurrenceIndex } ?: return script
        val before = script.substring(0, target.start).trimEnd(' ')
        val after = script.substring(target.end).trimStart(' ')
        val joined = when {
            before.isEmpty() -> after
            after.isEmpty() -> before
            before.endsWith("\n") || after.startsWith("\n") -> "$before$after"
            else -> "$before $after"
        }
        return joined.replace(Regex(" {2,}"), " ").trim()
    }

    fun replaceTagAt(script: String, occurrenceIndex: Int, newCanonicalTag: String): String {
        val tags = extractTags(script)
        val target = tags.firstOrNull { it.occurrenceIndex == occurrenceIndex } ?: return script
        return buildString {
            append(script.substring(0, target.start))
            append(newCanonicalTag)
            append(script.substring(target.end))
        }
    }

    fun scrubAllTagsForPlainSpeech(text: String): String {
        return ANY_BRACKET_SCRUB_REGEX.replace(text, " ")
            .replace(Regex("[ \t]{2,}"), " ")
            .replace(Regex(" *\n *"), "\n")
            .trim()
    }

    /**
     * Enforces strict Smart Enhance rules after Gemini Flash-Lite returns JSON:
     * 1. Normalizes any tag spelling to canonical bracket tags
     * 2. Strips any SFX if addSoundEffects is disabled, or caps SFX at 3 on short scripts
     * 3. Blocks out-of-place [laugh] on serious / informative scripts
     * 4. Collapses duplicate stacked tags
     */
    fun sanitizeAiEnhancedScript(
        aiScript: String,
        detectedMood: String,
        allowSoundEffects: Boolean,
        intensity: EnhanceIntensity,
    ): String {
        val moodLower = detectedMood.trim().lowercase()
        val isSeriousOrInformative = moodLower in listOf("serious", "informative", "news", "documentary", "sad")

        var sfxCount = 0
        val maxSfx = when {
            !allowSoundEffects -> 0
            intensity == EnhanceIntensity.LIGHT -> 1
            intensity == EnhanceIntensity.BALANCED -> 2
            else -> 3
        }

        val sb = StringBuilder()
        var lastIndex = 0
        var lastInsertedKind: TagKind? = null

        TAG_REGEX.findAll(aiScript).forEach { match ->
            val chunkBefore = aiScript.substring(lastIndex, match.range.first)
            if (chunkBefore.isNotBlank()) {
                lastInsertedKind = null
            }
            sb.append(chunkBefore)

            val resolved = ScriptTagCatalog.resolveTag(match.value)
            if (resolved != null) {
                var keep = true
                if (resolved.kind == TagKind.SFX) {
                    if (!allowSoundEffects || sfxCount >= maxSfx) {
                        keep = false
                    } else {
                        sfxCount++
                    }
                } else if (resolved.canonicalTag == "[laugh]" && isSeriousOrInformative) {
                    val contextWindow = aiScript.substring(
                        (match.range.first - 60).coerceAtLeast(0),
                        (match.range.last + 60).coerceAtMost(aiScript.length),
                    )
                    if (!FUNNY_WORDS_REGEX.containsMatchIn(contextWindow)) {
                        keep = false
                    }
                }

                // Prevent two pauses in a row or identical stacked emotion tags
                if (keep && lastInsertedKind == TagKind.PAUSE && resolved.kind == TagKind.PAUSE) {
                    keep = false
                }

                if (keep) {
                    sb.append(resolved.canonicalTag)
                    lastInsertedKind = resolved.kind
                }
            }
            lastIndex = match.range.last + 1
        }
        sb.append(aiScript.substring(lastIndex))

        return sb.toString()
            .replace(Regex(" {2,}"), " ")
            .replace(Regex(" +([,.!?।])"), "$1")
            .trim()
    }

    /**
     * Converts a tagged script into clean spoken segments, exact pause buffers, and SFX cues.
     * Guarantees NO bracket tag name or director note ever enters any spoken text segment.
     */
    fun parseForSynthesis(
        script: String,
        baseVoiceStyle: String,
        customStyle: String,
        speed: Float,
    ): ParsedSynthesisPlan {
        val paceHint = when {
            speed < 0.85f -> "speaking slowly and deliberately"
            speed > 1.18f -> "speaking briskly and energetically"
            else -> null
        }

        val tokens = TAG_REGEX.findAll(script).toList()
        var activeEmotion: TagCatalogItem? = null
        var pendingPauseSec = 0f
        val pendingSfxBefore = mutableListOf<SfxType>()
        var trailingSfx = mutableListOf<SfxType>()

        val rawSegments = mutableListOf<ParsedSpeechSegment>()
        var cursor = 0

        fun buildStyleForEmotion(emotion: TagCatalogItem?): String {
            return listOfNotNull(
                baseVoiceStyle.takeIf { it.isNotBlank() },
                emotion?.directorStyle,
                customStyle.trim().takeIf { it.isNotBlank() },
                paceHint,
            ).joinToString(", ")
        }

        fun inlineCueForEmotion(emotion: TagCatalogItem?): String? {
            return when (emotion?.canonicalTag) {
                "[laugh]" -> "<laugh>"
                "[whisper]" -> "<whispers>"
                else -> null
            }
        }

        for (match in tokens) {
            val textSlice = scrubAllTagsForPlainSpeech(script.substring(cursor, match.range.first))
            if (textSlice.isNotEmpty()) {
                rawSegments += ParsedSpeechSegment(
                    cleanText = textSlice,
                    emotionTag = activeEmotion?.canonicalTag,
                    directorStyle = buildStyleForEmotion(activeEmotion),
                    inlineCuePrefix = inlineCueForEmotion(activeEmotion),
                    insertPauseBeforeSec = pendingPauseSec,
                    sfxBefore = pendingSfxBefore.toList(),
                    sfxAfter = emptyList(),
                )
                pendingPauseSec = 0f
                pendingSfxBefore.clear()
                trailingSfx.clear()
            }

            val resolved = ScriptTagCatalog.resolveTag(match.value)
            if (resolved != null) {
                when (resolved.kind) {
                    TagKind.EMOTION_ENERGY, TagKind.EMOTION_TONE -> {
                        activeEmotion = resolved
                    }
                    TagKind.PAUSE -> {
                        pendingPauseSec = (pendingPauseSec + (resolved.pauseSeconds ?: 0.7f)).coerceAtMost(4.0f)
                    }
                    TagKind.SFX -> {
                        resolved.sfxType?.let {
                            pendingSfxBefore.add(it)
                            trailingSfx.add(it)
                        }
                    }
                }
            }
            cursor = match.range.last + 1
        }

        val tailSlice = scrubAllTagsForPlainSpeech(script.substring(cursor))
        if (tailSlice.isNotEmpty()) {
            rawSegments += ParsedSpeechSegment(
                cleanText = tailSlice,
                emotionTag = activeEmotion?.canonicalTag,
                directorStyle = buildStyleForEmotion(activeEmotion),
                inlineCuePrefix = inlineCueForEmotion(activeEmotion),
                insertPauseBeforeSec = pendingPauseSec,
                sfxBefore = pendingSfxBefore.toList(),
                sfxAfter = emptyList(),
            )
        } else if (rawSegments.isNotEmpty() && (trailingSfx.isNotEmpty() || pendingSfxBefore.isNotEmpty())) {
            val lastIdx = rawSegments.lastIndex
            val mergedAfter = (rawSegments[lastIdx].sfxAfter + pendingSfxBefore).distinct()
            rawSegments[lastIdx] = rawSegments[lastIdx].copy(sfxAfter = mergedAfter)
        }

        // Fallback if script had ONLY tags or pure plain text
        if (rawSegments.isEmpty()) {
            val clean = scrubAllTagsForPlainSpeech(script)
            if (clean.isNotEmpty()) {
                rawSegments += ParsedSpeechSegment(
                    cleanText = clean,
                    emotionTag = activeEmotion?.canonicalTag,
                    directorStyle = buildStyleForEmotion(activeEmotion),
                    inlineCuePrefix = null,
                    insertPauseBeforeSec = 0f,
                    sfxBefore = emptyList(),
                    sfxAfter = emptyList(),
                )
            }
        }

        val totalChars = rawSegments.sumOf { it.cleanText.length }.coerceAtLeast(1)
        val pauseCues = mutableListOf<PauseCueSpec>()
        val sfxCues = mutableListOf<SfxCueSpec>()
        var cumulativeChars = 0

        rawSegments.forEachIndexed { index, seg ->
            val normStart = (cumulativeChars.toFloat() / totalChars.toFloat()).coerceIn(0f, 1f)
            if (seg.insertPauseBeforeSec > 0.05f && index > 0) {
                pauseCues += PauseCueSpec(
                    durationSeconds = seg.insertPauseBeforeSec,
                    charOffsetNormalized = normStart,
                    segmentBoundaryIndex = index,
                )
            }
            seg.sfxBefore.forEach { sfx ->
                sfxCues += SfxCueSpec(
                    sfxType = sfx,
                    charOffsetNormalized = normStart,
                    segmentBoundaryIndex = index,
                )
            }
            cumulativeChars += seg.cleanText.length
            val normEnd = (cumulativeChars.toFloat() / totalChars.toFloat()).coerceIn(0f, 1f)
            seg.sfxAfter.forEach { sfx ->
                sfxCues += SfxCueSpec(
                    sfxType = sfx,
                    charOffsetNormalized = normEnd,
                    segmentBoundaryIndex = index + 1,
                )
            }
        }

        val fullClean = rawSegments.joinToString(" ") { it.cleanText }.trim()
        return ParsedSynthesisPlan(
            segments = rawSegments,
            pauseCues = pauseCues,
            sfxCues = sfxCues,
            fullCleanText = fullClean,
            hasInlineTags = tokens.isNotEmpty(),
        )
    }
}
