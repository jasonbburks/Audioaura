/*
 * SPDX-License-Identifier: GPL-3.0-only
 * Minimal Android-only shim for Audioaura's integration of SimpMusic's kotlinYtmusicScraper.
 */
package com.maxrave.domain.data.model.radiobuilder

enum class RadioSeedKind {
    ARTIST,
    SONG,
    GENRE,
}

enum class RadioChipIcon {
    FAMILIAR,
    BLEND,
    DISCOVER,
}

enum class RadioTuningStyle {
    SEGMENTED,
    CIRCLES,
    CHIPS,
}

data class RadioSeed(
    val title: String,
    val thumbnail: String?,
    val token: String,
    val kind: RadioSeedKind,
)

data class RadioChip(
    val label: String,
    val id: String,
    val icon: RadioChipIcon? = null,
)

data class RadioChipGroup(
    val required: Boolean,
    val chips: List<RadioChip>,
    val initialChipId: String? = null,
)

data class RadioTuningSection(
    val title: String,
    val style: RadioTuningStyle,
    val groups: List<RadioChipGroup>,
)

data class RadioBuilder(
    val title: String,
    val tuneLabel: String?,
    val tuningTitle: String?,
    val doneLabel: String?,
    val seeds: List<RadioSeed>,
    val sections: List<RadioTuningSection>,
    val related: Map<String, List<RadioSeed>> = emptyMap(),
)
