package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.audio.PlayerState
import com.example.data.model.VoiceCatalog
import com.example.data.model.VoiceCategory
import com.example.data.model.VoiceFilterChip
import com.example.data.model.VoiceGender
import com.example.data.model.VoiceProfile
import com.example.ui.strings.AppLanguage
import com.example.ui.strings.UiStrings
import com.example.ui.theme.SavedSampleContainerDark
import com.example.ui.theme.SavedSampleContainerLight
import com.example.ui.theme.SavedSampleGreenDark
import com.example.ui.theme.SavedSampleGreenLight

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VoiceLibrarySheet(
    strings: UiStrings,
    uiLanguage: AppLanguage,
    isDarkMode: Boolean,
    selectedVoiceId: String,
    searchQuery: String,
    selectedFilter: VoiceFilterChip,
    selectedGender: VoiceGender?,
    savedSampleIds: Set<String>,
    previewLoadingVoiceId: String?,
    playerState: PlayerState,
    designedVoices: List<VoiceProfile> = emptyList(),
    clonedVoices: List<VoiceProfile> = emptyList(),
    onSearchChange: (String) -> Unit,
    onFilterChange: (VoiceFilterChip) -> Unit,
    onGenderChange: (VoiceGender?) -> Unit,
    onPreviewVoice: (VoiceProfile) -> Unit,
    onSelectVoice: (VoiceProfile) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val filteredClonedVoices = remember(searchQuery, selectedFilter, clonedVoices) {
        if (selectedFilter != VoiceFilterChip.ALL) return@remember emptyList()
        val q = searchQuery.trim().lowercase()
        clonedVoices.filter { voice ->
            q.isEmpty() ||
                voice.nameEn.lowercase().contains(q) ||
                voice.languageTag.lowercase().contains(q) ||
                voice.styleTagEn.lowercase().contains(q) ||
                "cloned".contains(q)
        }
    }

    val allCombinedVoices = remember(designedVoices) {
        designedVoices + VoiceCatalog.voices
    }

    val filteredVoices = remember(searchQuery, selectedFilter, selectedGender, allCombinedVoices) {
        val q = searchQuery.trim().lowercase()
        allCombinedVoices.filter { voice ->
            val isCustomDesigned = voice.id.startsWith("dv_")
            val matchesFilter = when (selectedFilter) {
                VoiceFilterChip.ALL -> true
                VoiceFilterChip.DESIGNED -> isCustomDesigned
                VoiceFilterChip.HARYANVI -> voice.category == VoiceCategory.HARYANVI
                VoiceFilterChip.HINDI -> voice.category == VoiceCategory.HINDI
                VoiceFilterChip.PUNJABI -> voice.isPunjabiSubgroup
                VoiceFilterChip.HINGLISH -> voice.isHinglishSubgroup
                VoiceFilterChip.ENGLISH -> voice.category == VoiceCategory.ENGLISH
                VoiceFilterChip.REGIONAL_INDIAN -> voice.category == VoiceCategory.REGIONAL_INDIAN
                VoiceFilterChip.GLOBAL -> voice.category == VoiceCategory.GLOBAL
            }
            val matchesGender = selectedGender == null || voice.gender == selectedGender
            val matchesQuery = q.isEmpty() ||
                voice.nameEn.lowercase().contains(q) ||
                voice.nameHi.lowercase().contains(q) ||
                voice.languageTag.lowercase().contains(q) ||
                voice.styleTagEn.lowercase().contains(q) ||
                voice.styleTagHi.lowercase().contains(q)
            matchesFilter && matchesGender && matchesQuery
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.9f)
                .padding(horizontal = 16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = strings.voiceLibraryTitle,
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = strings.savedSamplesCounter(savedSampleIds.size, VoiceCatalog.voices.size),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isDarkMode) SavedSampleGreenDark else SavedSampleGreenLight,
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("close_voice_library_button"),
                ) {
                    Icon(Icons.Filled.Close, contentDescription = "Close")
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            OutlinedTextField(
                value = searchQuery,
                onValueChange = onSearchChange,
                placeholder = {
                    Text(
                        text = strings.searchVoicesHint,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                },
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { onSearchChange("") }) {
                            Icon(Icons.Filled.Close, contentDescription = "Clear search")
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("voice_library_search"),
            )

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val chips = listOf(
                    VoiceFilterChip.ALL to strings.filterAll,
                    VoiceFilterChip.DESIGNED to "Designed (${designedVoices.size})",
                    VoiceFilterChip.HARYANVI to strings.filterHaryanvi,
                    VoiceFilterChip.HINDI to strings.filterHindi,
                    VoiceFilterChip.PUNJABI to strings.filterPunjabi,
                    VoiceFilterChip.HINGLISH to strings.filterHinglish,
                    VoiceFilterChip.ENGLISH to strings.filterEnglish,
                    VoiceFilterChip.REGIONAL_INDIAN to strings.filterRegional,
                    VoiceFilterChip.GLOBAL to strings.filterGlobal,
                )
                chips.forEach { (chip, label) ->
                    FilterChip(
                        selected = selectedFilter == chip,
                        onClick = { onFilterChange(chip) },
                        label = { Text(label, style = MaterialTheme.typography.labelMedium) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primary,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                        modifier = Modifier.testTag("filter_chip_${chip.name.lowercase()}"),
                    )
                }
            }

            val categoryVoices = remember(searchQuery, selectedFilter, allCombinedVoices) {
                val q = searchQuery.trim().lowercase()
                allCombinedVoices.filter { voice ->
                    val isCustomDesigned = voice.id.startsWith("dv_")
                    val matchesFilter = when (selectedFilter) {
                        VoiceFilterChip.ALL -> true
                        VoiceFilterChip.DESIGNED -> isCustomDesigned
                        VoiceFilterChip.HARYANVI -> voice.category == VoiceCategory.HARYANVI
                        VoiceFilterChip.HINDI -> voice.category == VoiceCategory.HINDI
                        VoiceFilterChip.PUNJABI -> voice.isPunjabiSubgroup
                        VoiceFilterChip.HINGLISH -> voice.isHinglishSubgroup
                        VoiceFilterChip.ENGLISH -> voice.category == VoiceCategory.ENGLISH
                        VoiceFilterChip.REGIONAL_INDIAN -> voice.category == VoiceCategory.REGIONAL_INDIAN
                        VoiceFilterChip.GLOBAL -> voice.category == VoiceCategory.GLOBAL
                    }
                    val matchesQuery = q.isEmpty() ||
                        voice.nameEn.lowercase().contains(q) ||
                        voice.nameHi.lowercase().contains(q) ||
                        voice.languageTag.lowercase().contains(q) ||
                        voice.styleTagEn.lowercase().contains(q) ||
                        voice.styleTagHi.lowercase().contains(q)
                    matchesFilter && matchesQuery
                }
            }
            val maleCount = remember(categoryVoices) { categoryVoices.count { it.gender == VoiceGender.MALE } }
            val femaleCount = remember(categoryVoices) { categoryVoices.count { it.gender == VoiceGender.FEMALE } }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (selectedFilter == VoiceFilterChip.HARYANVI) {
                    Text(
                        text = "Haryanvi:",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                FilterChip(
                    selected = selectedGender == null,
                    onClick = { onGenderChange(null) },
                    label = {
                        Text(
                            text = "${strings.genderAll} (${categoryVoices.size})",
                            style = MaterialTheme.typography.labelSmall,
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primary,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                    modifier = Modifier.testTag("gender_filter_all"),
                )
                FilterChip(
                    selected = selectedGender == VoiceGender.MALE,
                    onClick = { onGenderChange(VoiceGender.MALE) },
                    label = {
                        Text(
                            text = "${strings.genderMale} ($maleCount)",
                            style = MaterialTheme.typography.labelSmall,
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primary,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                    modifier = Modifier.testTag("gender_filter_male"),
                )
                FilterChip(
                    selected = selectedGender == VoiceGender.FEMALE,
                    onClick = { onGenderChange(VoiceGender.FEMALE) },
                    label = {
                        Text(
                            text = "${strings.genderFemale} ($femaleCount)",
                            style = MaterialTheme.typography.labelSmall,
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primary,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                    modifier = Modifier.testTag("gender_filter_female"),
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            if (filteredVoices.isEmpty() && filteredClonedVoices.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 40.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = strings.noVoicesMatch,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(bottom = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (filteredClonedVoices.isNotEmpty()) {
                        item(key = "header_my_cloned_voices") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 2.dp, bottom = 2.dp)
                                    .testTag("voice_library_cloned_section_header"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Mic,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = "My Cloned Voices (${filteredClonedVoices.size})",
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onBackground,
                                )
                            }
                        }
                        items(filteredClonedVoices, key = { "cloned_${it.id}" }) { voice ->
                            val isSelected = voice.id == selectedVoiceId
                            val isLoadingPreview = previewLoadingVoiceId == voice.id
                            val isPlayingThis = playerState.activeTrackId == "sample_${voice.id}" && playerState.isPlaying

                            VoiceLibraryCard(
                                voice = voice,
                                strings = strings,
                                uiLanguage = uiLanguage,
                                isDarkMode = isDarkMode,
                                isSelected = isSelected,
                                isSavedSample = true,
                                isLoadingPreview = isLoadingPreview,
                                isPlayingThis = isPlayingThis,
                                onPreview = { onPreviewVoice(voice) },
                                onSelect = { onSelectVoice(voice) },
                            )
                        }
                        if (filteredVoices.isNotEmpty()) {
                            item(key = "header_builtin_voices_divider") {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 6.dp, bottom = 2.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                                    Text(
                                        text = "Studio Voice Library (${filteredVoices.size})",
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }

                    items(filteredVoices, key = { it.id }) { voice ->
                        val isSelected = voice.id == selectedVoiceId
                        val isSaved = voice.id in savedSampleIds
                        val isLoadingPreview = previewLoadingVoiceId == voice.id
                        val isPlayingThis = playerState.activeTrackId == "sample_${voice.id}" && playerState.isPlaying

                        VoiceLibraryCard(
                            voice = voice,
                            strings = strings,
                            uiLanguage = uiLanguage,
                            isDarkMode = isDarkMode,
                            isSelected = isSelected,
                            isSavedSample = isSaved,
                            isLoadingPreview = isLoadingPreview,
                            isPlayingThis = isPlayingThis,
                            onPreview = { onPreviewVoice(voice) },
                            onSelect = { onSelectVoice(voice) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun VoiceLibraryCard(
    voice: VoiceProfile,
    strings: UiStrings,
    uiLanguage: AppLanguage,
    isDarkMode: Boolean,
    isSelected: Boolean,
    isSavedSample: Boolean,
    isLoadingPreview: Boolean,
    isPlayingThis: Boolean,
    onPreview: () -> Unit,
    onSelect: () -> Unit,
) {
    val displayName = if (uiLanguage == AppLanguage.ENGLISH) voice.nameEn else voice.nameHi
    val displayStyle = if (uiLanguage == AppLanguage.ENGLISH) voice.styleTagEn else voice.styleTagHi
    val genderLabel = if (uiLanguage == AppLanguage.ENGLISH) voice.gender.labelEn else voice.gender.labelHi

    val borderStroke = if (isSelected) {
        BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
    } else {
        BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    }

    Surface(
        onClick = onSelect,
        shape = RoundedCornerShape(12.dp),
        color = if (isSelected) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surface,
        border = borderStroke,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("voice_card_${voice.id}"),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = displayName,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (voice.id.startsWith("cv_")) {
                            TagPill(text = "My Cloned Voice")
                        } else if (voice.id.startsWith("dv_")) {
                            TagPill(text = "Designed")
                        }
                        TagPill(text = voice.languageTag)
                        TagPill(text = displayStyle)
                        if (!voice.id.startsWith("cv_")) {
                            TagPill(text = genderLabel)
                        }
                    }
                }

                if (isSelected) {
                    Icon(
                        imageVector = Icons.Filled.Check,
                        contentDescription = strings.selected,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = voice.sampleText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (isSavedSample) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = if (isDarkMode) SavedSampleContainerDark else SavedSampleContainerLight,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Lock,
                                contentDescription = null,
                                tint = if (isDarkMode) SavedSampleGreenDark else SavedSampleGreenLight,
                                modifier = Modifier.size(12.dp),
                            )
                            Text(
                                text = if (voice.id.startsWith("cv_")) "Saved Cloned Sample • 0 API" else strings.savedSampleBadge,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isDarkMode) SavedSampleGreenDark else SavedSampleGreenLight,
                            )
                        }
                    }
                } else {
                    Text(
                        text = "Engine: ${voice.prebuiltVoiceName}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = onPreview,
                        enabled = !isLoadingPreview,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.testTag("preview_voice_${voice.id}"),
                    ) {
                        if (isLoadingPreview) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(strings.generatingPreview, style = MaterialTheme.typography.labelMedium)
                        } else {
                            Icon(
                                imageVector = if (isPlayingThis) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = when {
                                    isPlayingThis -> strings.playing
                                    isSavedSample -> strings.playSaved
                                    else -> strings.preview
                                },
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }

                    Button(
                        onClick = onSelect,
                        shape = RoundedCornerShape(8.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        modifier = Modifier.testTag("select_voice_${voice.id}"),
                    ) {
                        Text(
                            text = if (isSelected) strings.selected else strings.select,
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun TagPill(text: String) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
