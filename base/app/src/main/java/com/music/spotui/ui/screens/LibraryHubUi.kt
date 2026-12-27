package com.music.spotui.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyHorizontalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed as lazyRowItemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DensitySmall
import androidx.compose.material.icons.rounded.FormatListBulleted
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected as semanticsSelected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.engine.R
import app.myspoti.power.EnergySettings
import com.bumptech.glide.integration.compose.ExperimentalGlideComposeApi
import com.bumptech.glide.integration.compose.GlideImage
import com.bumptech.glide.integration.compose.placeholder
import com.music.spotui.data.entity.ArtistsModel
import com.music.spotui.data.entity.LibraryEntry
import com.music.spotui.data.preferences.AudioauraFilterPrefs.LibraryViewMode
import com.music.spotui.data.preferences.AudioauraThemePref
import com.music.spotui.radio.RadioFavoritesStore
import com.music.spotui.radio.RadioPlayer
import com.music.spotui.radio.RadioStation
import com.music.spotui.radio.ui.RadioStationCover
import com.music.spotui.radio.ui.stationSubtitle
import com.music.spotui.ui.components.PlayingBars
import com.music.spotui.ui.components.SourceBadgePill
import com.music.spotui.ui.components.SourceBadgeType
import com.music.spotui.ui.components.pressable
import com.music.spotui.ui.theme.AppAccent
import com.music.spotui.ui.theme.AppMuted
import com.music.spotui.ui.theme.AppText
import com.music.spotui.ui.theme.tone

internal object LibraryHubColors {
    val Spotify = Color(0xFF1DB954)
    val YouTube = Color(0xFFFF3333)
    val Radio = Color(0xFF00E5FF)
    val SiriusXm = Color(0xFF93C5FD)
    val Audiobooks = Color(0xFFFFC107)
}

/** Compact YouTube rounded-rectangle play mark matching the mockup source pills & banner. */
@Composable
internal fun YouTubeBadgeGlyph(
    modifier: Modifier = Modifier,
    width: Dp = 18.dp,
    height: Dp = 13.dp,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(width = width, height = height)
            .clip(RoundedCornerShape(4.dp))
            .background(LibraryHubColors.YouTube),
    ) {
        Icon(
            imageVector = Icons.Rounded.PlayArrow,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size((height.value * 0.85f).dp),
        )
    }
}

/** Frosted circular icon button used in the Library top bar. */
@Composable
internal fun GlassCircleIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    size: Dp = 38.dp,
    content: @Composable () -> Unit,
) {
    val energy by EnergySettings.state.collectAsState()
    val glass = AudioauraThemePref.isLiquidGlassActive && !energy.policy.lowPower
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(
                if (active) Color.White.copy(alpha = 0.24f)
                else if (glass) Color.White.copy(alpha = 0.10f)
                else tone(0xFF23262B),
            )
            .border(
                width = 1.dp,
                color = Color.White.copy(alpha = if (active) 0.55f else if (glass) 0.20f else 0.10f),
                shape = CircleShape,
            )
            .pressable(0.92f) { onClick() },
    ) {
        content()
    }
}

/**
 * Top horizontal scrollable source pill strip:
 * `All` | `Spotify` | `YouTube` | `Radio` (broadcast signal icon) | `Audiobooks`.
 */
@Composable
internal fun LibrarySourcePillStrip(
    activeSource: LibrarySourceTab,
    showSpotify: Boolean,
    showYouTube: Boolean,
    showRadio: Boolean,
    onSelect: (LibrarySourceTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val energy by EnergySettings.state.collectAsState()
    val lowPower = energy.policy.lowPower
    val glass = AudioauraThemePref.isLiquidGlassActive

    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 6.dp),
    ) {
        SourceTabPill(
            label = stringResource(R.string.aa_lib_all),
            active = activeSource == LibrarySourceTab.ALL,
            accent = Color.White,
            glass = glass && !lowPower,
            onClick = { onSelect(LibrarySourceTab.ALL) },
        ) { fg ->
            Icon(Icons.Rounded.GridView, contentDescription = null, tint = fg, modifier = Modifier.size(15.dp))
        }

        if (showSpotify) {
            SourceTabPill(
                label = stringResource(R.string.aa_filter_spotify),
                active = activeSource == LibrarySourceTab.SPOTIFY,
                accent = LibraryHubColors.Spotify,
                glass = glass && !lowPower,
                onClick = { onSelect(LibrarySourceTab.SPOTIFY) },
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_spotify_logo),
                    contentDescription = null,
                    tint = LibraryHubColors.Spotify,
                    modifier = Modifier.size(16.dp),
                )
            }
        }

        if (showYouTube) {
            SourceTabPill(
                label = stringResource(R.string.aa_filter_youtube),
                active = activeSource == LibrarySourceTab.YOUTUBE,
                accent = LibraryHubColors.YouTube,
                glass = glass && !lowPower,
                onClick = { onSelect(LibrarySourceTab.YOUTUBE) },
            ) {
                YouTubeBadgeGlyph(width = 16.dp, height = 12.dp)
            }
        }

        if (showRadio) {
            SourceTabPill(
                label = stringResource(R.string.aa_filter_radio),
                active = activeSource == LibrarySourceTab.RADIO,
                accent = LibraryHubColors.Radio,
                glass = glass && !lowPower,
                onClick = { onSelect(LibrarySourceTab.RADIO) },
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_radio_filled),
                    contentDescription = null,
                    tint = LibraryHubColors.Radio,
                    modifier = Modifier.size(16.dp),
                )
            }
        }

        if (com.music.spotui.radio.SiriusXmProxyClient.enabled || com.music.spotui.radio.SiriusXmProxyClient.savedChannelIds.isNotEmpty()) {
            SourceTabPill(
                label = stringResource(R.string.aa_filter_siriusxm),
                active = activeSource == LibrarySourceTab.SIRIUSXM,
                accent = LibraryHubColors.SiriusXm,
                glass = glass && !lowPower,
                onClick = { onSelect(LibrarySourceTab.SIRIUSXM) },
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_radio_filled),
                    contentDescription = null,
                    tint = LibraryHubColors.SiriusXm,
                    modifier = Modifier.size(15.dp),
                )
            }
        }

        SourceTabPill(
            label = stringResource(R.string.library_chip_audiobooks),
            active = activeSource == LibrarySourceTab.AUDIOBOOKS,
            accent = LibraryHubColors.Audiobooks,
            glass = glass && !lowPower,
            onClick = { onSelect(LibrarySourceTab.AUDIOBOOKS) },
        ) {
            Icon(
                imageVector = Icons.Rounded.MenuBook,
                contentDescription = null,
                tint = LibraryHubColors.Audiobooks,
                modifier = Modifier.size(15.dp),
            )
        }
    }
}

@Composable
private fun SourceTabPill(
    label: String,
    active: Boolean,
    accent: Color,
    glass: Boolean,
    onClick: () -> Unit,
    leading: @Composable (Color) -> Unit,
) {
    val isAll = accent == Color.White
    val shape = RoundedCornerShape(50)
    val bgBrush = when {
        active && isAll -> Brush.linearGradient(
            listOf(Color.White.copy(alpha = 0.34f), Color.White.copy(alpha = 0.16f)),
        )
        active -> Brush.linearGradient(
            listOf(accent.copy(alpha = 0.32f), accent.copy(alpha = 0.14f)),
        )
        isAll -> Brush.linearGradient(
            listOf(Color.White.copy(alpha = 0.12f), Color.White.copy(alpha = 0.06f)),
        )
        else -> Brush.linearGradient(
            listOf(accent.copy(alpha = if (glass) 0.18f else 0.11f), accent.copy(alpha = if (glass) 0.08f else 0.06f)),
        )
    }
    val borderColor = when {
        active && isAll -> Color.White.copy(alpha = 0.90f)
        active -> accent.copy(alpha = 0.95f)
        isAll -> Color.White.copy(alpha = 0.24f)
        else -> accent.copy(alpha = if (glass) 0.56f else 0.38f)
    }
    val textColor = when {
        isAll -> Color.White
        active -> Color.White
        else -> accent.copy(alpha = 0.95f)
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .clip(shape)
            .background(bgBrush, shape)
            .border(if (active) 1.4.dp else 1.dp, borderColor, shape)
            .semantics { semanticsSelected = active }
            .pressable(0.95f) { onClick() }
            .padding(horizontal = 13.dp, vertical = 7.dp),
    ) {
        leading(textColor)
        Text(
            text = label,
            color = textColor,
            fontSize = 13.sp,
            fontWeight = if (active) FontWeight.Bold else FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

/**
 * Controls row: frosted-glass `Sort` pill (`⇅ <Label>`) on the left, global icon-only 3-state
 * segmented view toggle (`Grid` | `List` | `Compact List`) with long-press tooltips on the right.
 */
@Composable
internal fun LibraryControlsBar(
    sortLabelText: String,
    viewMode: LibraryViewMode,
    onOpenSort: () -> Unit,
    onSelectViewMode: (LibraryViewMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val energy by EnergySettings.state.collectAsState()
    val glass = AudioauraThemePref.isLiquidGlassActive && !energy.policy.lowPower
    val pillBg = if (glass) Color.White.copy(alpha = 0.09f) else tone(0xFF1E2126)
    val pillBorder = Color.White.copy(alpha = if (glass) 0.20f else 0.12f)
    val dividerColor = Color.White.copy(alpha = if (glass) 0.14f else 0.10f)
    val gridLabel = stringResource(R.string.aa_view_grid)
    val listLabel = stringResource(R.string.aa_view_list)
    val compactLabel = stringResource(R.string.aa_view_compact)

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
    ) {
        Box(
            contentAlignment = Alignment.CenterStart,
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(pillBg)
                    .border(1.dp, pillBorder, RoundedCornerShape(50))
                    .pressable(0.95f) { onOpenSort() }
                    .padding(horizontal = 12.dp, vertical = 7.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.SwapVert,
                    contentDescription = stringResource(R.string.filter_and_sort_sort_section_title),
                    tint = AppText,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = sortLabelText,
                    color = AppText,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(pillBg)
                .border(1.dp, pillBorder, RoundedCornerShape(10.dp))
                .padding(2.dp),
        ) {
            ViewModeSegment(
                selected = viewMode == LibraryViewMode.GRID,
                label = gridLabel,
                onClick = { onSelectViewMode(LibraryViewMode.GRID) },
            ) { tint ->
                Icon(
                    imageVector = Icons.Rounded.GridView,
                    contentDescription = gridLabel,
                    tint = tint,
                    modifier = Modifier.size(16.dp),
                )
            }
            Box(
                modifier = Modifier
                    .width(1.dp)
                    .height(14.dp)
                    .background(
                        if (viewMode == LibraryViewMode.COMPACT) dividerColor else Color.Transparent,
                    ),
            )
            ViewModeSegment(
                selected = viewMode == LibraryViewMode.LIST,
                label = listLabel,
                onClick = { onSelectViewMode(LibraryViewMode.LIST) },
            ) { tint ->
                Icon(
                    imageVector = Icons.Rounded.FormatListBulleted,
                    contentDescription = listLabel,
                    tint = tint,
                    modifier = Modifier.size(16.dp),
                )
            }
            Box(
                modifier = Modifier
                    .width(1.dp)
                    .height(14.dp)
                    .background(
                        if (viewMode == LibraryViewMode.GRID) dividerColor else Color.Transparent,
                    ),
            )
            ViewModeSegment(
                selected = viewMode == LibraryViewMode.COMPACT,
                label = compactLabel,
                onClick = { onSelectViewMode(LibraryViewMode.COMPACT) },
            ) { tint ->
                Icon(
                    imageVector = Icons.Rounded.DensitySmall,
                    contentDescription = compactLabel,
                    tint = tint,
                    modifier = Modifier.size(15.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ViewModeSegment(
    selected: Boolean,
    label: String,
    onClick: () -> Unit,
    icon: @Composable (Color) -> Unit,
) {
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(
            positioning = TooltipAnchorPosition.Above,
        ),
        tooltip = {
            PlainTooltip {
                Text(label)
            }
        },
        state = rememberTooltipState(),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(width = 34.dp, height = 28.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(if (selected) Color.White.copy(alpha = 0.24f) else Color.Transparent)
                .border(
                    width = if (selected) 0.8.dp else 0.dp,
                    color = if (selected) Color.White.copy(alpha = 0.45f) else Color.Transparent,
                    shape = RoundedCornerShape(8.dp),
                )
                .semantics { semanticsSelected = selected }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onClick,
                ),
        ) {
            icon(if (selected) Color.White else AppMuted)
        }
    }
}

/**
 * Tinted frosted-glass source banner matching the reference mockups (`Spotify`, `YouTube`,
 * `Live Radio`, `Audiobooks & Local`), respecting thermal cool-down policy automatically.
 */
@Composable
internal fun SourceGlassBanner(
    title: String,
    accent: Color,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    showBack: Boolean = false,
    onBack: (() -> Unit)? = null,
    onShowAll: (() -> Unit)? = null,
    icon: @Composable () -> Unit,
) {
    val energy by EnergySettings.state.collectAsState()
    val lowPower = energy.policy.lowPower
    val glass = AudioauraThemePref.isLiquidGlassActive && !lowPower
    val shape = RoundedCornerShape(14.dp)

    val bgBrush = if (glass) {
        Brush.horizontalGradient(
            listOf(
                accent.copy(alpha = 0.24f),
                accent.copy(alpha = 0.11f),
                accent.copy(alpha = 0.18f),
            ),
        )
    } else {
        Brush.horizontalGradient(
            listOf(
                accent.copy(alpha = 0.14f),
                accent.copy(alpha = 0.08f),
            ),
        )
    }
    val borderBrush = if (glass) {
        Brush.linearGradient(
            listOf(
                accent.copy(alpha = 0.90f),
                accent.copy(alpha = 0.55f),
                accent.copy(alpha = 0.88f),
            ),
        )
    } else {
        Brush.linearGradient(
            listOf(accent.copy(alpha = 0.52f), accent.copy(alpha = 0.36f)),
        )
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(shape)
            .background(Color(0xFF0B0E12).copy(alpha = if (glass) 0.52f else 0.72f), shape)
            .background(bgBrush, shape)
            .border(width = if (glass) 1.3.dp else 1.dp, brush = borderBrush, shape = shape)
            .then(if (onShowAll != null) Modifier.pressable(0.985f) { onShowAll() } else Modifier)
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (showBack && onBack != null) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .padding(end = 8.dp)
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.12f))
                        .pressable(0.9f) { onBack() },
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.accessibility_navigate_back),
                        tint = Color.White,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
            icon()
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        color = Color.White.copy(alpha = 0.72f),
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (onShowAll != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        text = stringResource(R.string.aa_lib_show_all),
                        color = accent,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(15.dp),
                    )
                }
            }
        }
    }
}

/** Sub-tab pill row nested directly beneath each source banner. */
@Composable
internal fun <T> SubTabPillRow(
    items: List<Pair<T, String>>,
    selected: T?,
    accent: Color,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        items.forEach { (value, label) ->
            val on = value == selected
            val shape = RoundedCornerShape(50)
            Box(
                modifier = Modifier
                    .clip(shape)
                    .background(
                        if (on) accent.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.08f),
                    )
                    .border(
                        width = 1.dp,
                        color = if (on) accent.copy(alpha = 0.85f) else Color.White.copy(alpha = 0.20f),
                        shape = shape,
                    )
                    .semantics { semanticsSelected = on }
                    .pressable(0.94f) { onSelect(value) }
                    .padding(horizontal = 12.dp, vertical = 5.dp),
            ) {
                Text(
                    text = label,
                    color = if (on) Color.White else AppText.copy(alpha = 0.82f),
                    fontSize = 12.sp,
                    fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }
    }
}

/** Expandable 4-column selectable tag grid used for Live Radio Genre, Country, and Language filters. */
@Composable
internal fun RadioTagGrid(
    visible: Boolean,
    title: String,
    tags: List<String>,
    selectedTag: String,
    onSelectTag: (String) -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = visible && tags.isNotEmpty(),
        enter = expandVertically(),
        exit = shrinkVertically(),
    ) {
        val shape = RoundedCornerShape(12.dp)
        Column(
            modifier = modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp)
                .clip(shape)
                .background(LibraryHubColors.Radio.copy(alpha = 0.08f))
                .border(1.dp, LibraryHubColors.Radio.copy(alpha = 0.34f), shape)
                .padding(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            ) {
                Text(
                    text = title,
                    color = LibraryHubColors.Radio,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                if (selectedTag.isNotBlank()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color.White.copy(alpha = 0.12f))
                            .pressable(0.92f) { onClear() }
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    ) {
                        Icon(Icons.Rounded.Close, contentDescription = null, tint = Color.White, modifier = Modifier.size(12.dp))
                        Spacer(Modifier.width(3.dp))
                        Text(stringResource(R.string.aa_lib_clear_tag), color = Color.White, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            val rows = tags.chunked(4)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                rows.forEach { rowTags ->
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        rowTags.forEach { tag ->
                            val isSelected = selectedTag.equals(tag, ignoreCase = true)
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(
                                        if (isSelected) LibraryHubColors.Radio.copy(alpha = 0.28f)
                                        else Color.White.copy(alpha = 0.07f),
                                    )
                                    .border(
                                        width = 1.dp,
                                        color = if (isSelected) LibraryHubColors.Radio else Color.White.copy(alpha = 0.14f),
                                        shape = RoundedCornerShape(8.dp),
                                    )
                                    .semantics { semanticsSelected = isSelected }
                                    .pressable(0.94f) { onSelectTag(tag) }
                                    .padding(horizontal = 4.dp, vertical = 7.dp),
                            ) {
                                Text(
                                    text = tag,
                                    color = if (isSelected) Color.White else AppText.copy(alpha = 0.88f),
                                    fontSize = 11.sp,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                        repeat(4 - rowTags.size) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

/** Resolves the neon [SourceBadgeType] for a [LibraryEntry]. */
internal fun resolveLibraryEntryBadge(entry: LibraryEntry): SourceBadgeType {
    val uri = entry.uri
    val id = entry.spotifyId
    return when {
        id.startsWith(com.music.spotui.radio.YouTubeLiveStations.ID_PREFIX) ||
            uri.startsWith("ytlive://", ignoreCase = true) -> SourceBadgeType.YT_LIVE
        id.startsWith("radio:") || id == com.music.spotui.radio.RadioFeaturePref.LIBRARY_ENTRY_ID ||
            uri.startsWith("audioaura:radio:", ignoreCase = true) -> SourceBadgeType.LIVE_RADIO
        uri.startsWith("ytmusic:", ignoreCase = true) ||
            uri.startsWith("ytstream:", ignoreCase = true) ||
            uri.startsWith("audioaura:yt:", ignoreCase = true) ||
            uri.startsWith("youtube:", ignoreCase = true) -> SourceBadgeType.YTM_STATION
        id == com.music.spotui.data.api.Api.HomeCache.LOCAL_FILES_ID ||
            id.startsWith(LOCAL_PLAYLIST_PREFIX) ||
            id.startsWith(com.music.spotui.data.local.LibraryChips.LOCAL_AUDIOBOOK_PREFIX) ||
            uri.startsWith("local-audiobook:", ignoreCase = true) ||
            uri.startsWith("local:", ignoreCase = true) ||
            uri.startsWith("file:", ignoreCase = true) -> SourceBadgeType.LOCAL_FILE
        else -> SourceBadgeType.SPOTIFY
    }
}

/** Unified display item for the global 3-mode Library section renderer. */
internal sealed class HubDisplayItem(val key: String) {
    data class Entry(
        val entry: LibraryEntry,
        val badge: SourceBadgeType = resolveLibraryEntryBadge(entry),
        val progress: AudiobookProgressInfo? = null,
    ) : HubDisplayItem("e:${entry.folderUri.ifBlank { entry.spotifyId }}")

    data class Artist(
        val artist: ArtistsModel,
        val badge: SourceBadgeType = SourceBadgeType.SPOTIFY,
    ) : HubDisplayItem("a:${artist.id.ifBlank { artist.name }}")

    data class Station(
        val station: RadioStation,
        val badge: SourceBadgeType = when {
        station.isSiriusXm -> SourceBadgeType.SIRIUSXM
        station.isYouTubeLive -> SourceBadgeType.YT_LIVE
        else -> SourceBadgeType.LIVE_RADIO
    },
    ) : HubDisplayItem("s:${station.stationUuid}")
}

/**
 * Renders any list of [HubDisplayItem]s in the single global [LibraryViewMode].
 *
 * When [horizontal] is `true` (used across all stacked hubs on `All`), every layout mode
 * scrolls continuously horizontally with lookahead pagination (`derivedStateOf` within 3 columns
 * of the end) and a subtle trailing spinner while fetching the next batch:
 * - **GRID:** 1-row continuous `LazyRow` of square rounded cards.
 * - **LIST:** Swipeable column pages of 3 stacked comfortable rows inside a `LazyRow`.
 * - **COMPACT:** Dense swipeable column pages of 4 stacked compact rows inside a `LazyRow`.
 */
@Composable
internal fun HubItemsSection(
    items: List<HubDisplayItem>,
    viewMode: LibraryViewMode,
    onOpenEntry: (LibraryEntry) -> Unit,
    onEntryMenu: (LibraryEntry) -> Unit,
    onOpenArtist: (ArtistsModel) -> Unit,
    onPlayStation: (RadioStation) -> Unit,
    onStationMenu: (RadioStation) -> Unit,
    modifier: Modifier = Modifier,
    horizontal: Boolean = false,
    hasMore: Boolean = false,
    isLoadingMore: Boolean = false,
    onLoadMore: (() -> Unit)? = null,
    carouselKey: String = "hub",
) {
    if (horizontal) {
        when (viewMode) {
            LibraryViewMode.GRID -> {
                val listState = rememberLazyListState()
                val shouldLoad by remember(listState, items.size, hasMore, isLoadingMore) {
                    derivedStateOf {
                        val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
                        CarouselPaging.shouldLoadMoreColumns(
                            lastVisibleColumnIndex = last,
                            totalColumns = items.size,
                            lookaheadColumns = CarouselPaging.DEFAULT_LOOKAHEAD,
                            hasMore = hasMore,
                            isLoadingMore = isLoadingMore,
                        )
                    }
                }
                LaunchedEffect(shouldLoad, items.size) {
                    if (shouldLoad) onLoadMore?.invoke()
                }
                LazyRow(
                    state = listState,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.Top,
                    modifier = modifier.fillMaxWidth(),
                ) {
                    lazyRowItemsIndexed(items, key = { _, it -> "$carouselKey:g:${it.key}" }) { _, item ->
                        HubBlockyTile(
                            item = item,
                            modifier = Modifier.width(108.dp),
                            onOpenEntry = onOpenEntry,
                            onEntryMenu = onEntryMenu,
                            onOpenArtist = onOpenArtist,
                            onPlayStation = onPlayStation,
                            onStationMenu = onStationMenu,
                        )
                    }
                    if (isLoadingMore) {
                        item(key = "$carouselKey:g:loading") {
                            CarouselTrailingSpinner(Modifier.width(44.dp).height(124.dp))
                        }
                    }
                }
            }

            LibraryViewMode.LIST -> {
                val columns = remember(items) {
                    CarouselPaging.chunkIntoColumns(items, CarouselPaging.LIST_ROWS_PER_COLUMN)
                }
                val listState = rememberLazyListState()
                val shouldLoad by remember(listState, columns.size, hasMore, isLoadingMore) {
                    derivedStateOf {
                        val lastCol = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
                        CarouselPaging.shouldLoadMoreColumns(
                            lastVisibleColumnIndex = lastCol,
                            totalColumns = columns.size,
                            lookaheadColumns = CarouselPaging.DEFAULT_LOOKAHEAD,
                            hasMore = hasMore,
                            isLoadingMore = isLoadingMore,
                        )
                    }
                }
                LaunchedEffect(shouldLoad, items.size) {
                    if (shouldLoad) onLoadMore?.invoke()
                }
                LazyRow(
                    state = listState,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.Top,
                    modifier = modifier.fillMaxWidth(),
                ) {
                    lazyRowItemsIndexed(columns, key = { idx, col -> "$carouselKey:l:$idx:${col.firstOrNull()?.key.orEmpty()}" }) { _, colItems ->
                        Column(modifier = Modifier.width(304.dp)) {
                            colItems.forEach { item ->
                                HubListRow(
                                    item = item,
                                    compact = false,
                                    onOpenEntry = onOpenEntry,
                                    onEntryMenu = onEntryMenu,
                                    onOpenArtist = onOpenArtist,
                                    onPlayStation = onPlayStation,
                                    onStationMenu = onStationMenu,
                                )
                            }
                        }
                    }
                    if (isLoadingMore) {
                        item(key = "$carouselKey:l:loading") {
                            val spinnerH = (items.size.coerceIn(1, CarouselPaging.LIST_ROWS_PER_COLUMN) * 70).dp
                            CarouselTrailingSpinner(Modifier.width(44.dp).height(spinnerH))
                        }
                    }
                }
            }

            LibraryViewMode.COMPACT -> {
                val columns = remember(items) {
                    CarouselPaging.chunkIntoColumns(items, CarouselPaging.COMPACT_ROWS_PER_COLUMN)
                }
                val listState = rememberLazyListState()
                val shouldLoad by remember(listState, columns.size, hasMore, isLoadingMore) {
                    derivedStateOf {
                        val lastCol = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
                        CarouselPaging.shouldLoadMoreColumns(
                            lastVisibleColumnIndex = lastCol,
                            totalColumns = columns.size,
                            lookaheadColumns = CarouselPaging.DEFAULT_LOOKAHEAD,
                            hasMore = hasMore,
                            isLoadingMore = isLoadingMore,
                        )
                    }
                }
                LaunchedEffect(shouldLoad, items.size) {
                    if (shouldLoad) onLoadMore?.invoke()
                }
                LazyRow(
                    state = listState,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.Top,
                    modifier = modifier.fillMaxWidth(),
                ) {
                    lazyRowItemsIndexed(columns, key = { idx, col -> "$carouselKey:c:$idx:${col.firstOrNull()?.key.orEmpty()}" }) { _, colItems ->
                        Column(modifier = Modifier.width(288.dp)) {
                            colItems.forEach { item ->
                                HubListRow(
                                    item = item,
                                    compact = true,
                                    onOpenEntry = onOpenEntry,
                                    onEntryMenu = onEntryMenu,
                                    onOpenArtist = onOpenArtist,
                                    onPlayStation = onPlayStation,
                                    onStationMenu = onStationMenu,
                                )
                            }
                        }
                    }
                    if (isLoadingMore) {
                        item(key = "$carouselKey:c:loading") {
                            val spinnerH = (items.size.coerceIn(1, CarouselPaging.COMPACT_ROWS_PER_COLUMN) * 46).dp
                            CarouselTrailingSpinner(Modifier.width(44.dp).height(spinnerH))
                        }
                    }
                }
            }
        }
        return
    }

    when (viewMode) {
        LibraryViewMode.GRID -> {
            val rows = items.chunked(4)
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            ) {
                rows.forEach { rowItems ->
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        rowItems.forEach { item ->
                            HubBlockyTile(
                                item = item,
                                modifier = Modifier.weight(1f),
                                onOpenEntry = onOpenEntry,
                                onEntryMenu = onEntryMenu,
                                onOpenArtist = onOpenArtist,
                                onPlayStation = onPlayStation,
                                onStationMenu = onStationMenu,
                            )
                        }
                        repeat(4 - rowItems.size) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
                if (isLoadingMore) {
                    CarouselTrailingSpinner(Modifier.fillMaxWidth().padding(vertical = 12.dp))
                }
            }
        }
        LibraryViewMode.LIST -> {
            Column(
                modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
            ) {
                items.forEach { item ->
                    HubListRow(
                        item = item,
                        compact = false,
                        onOpenEntry = onOpenEntry,
                        onEntryMenu = onEntryMenu,
                        onOpenArtist = onOpenArtist,
                        onPlayStation = onPlayStation,
                        onStationMenu = onStationMenu,
                    )
                }
                if (isLoadingMore) {
                    CarouselTrailingSpinner(Modifier.fillMaxWidth().padding(vertical = 12.dp))
                }
            }
        }
        LibraryViewMode.COMPACT -> {
            Column(
                modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
            ) {
                items.forEach { item ->
                    HubListRow(
                        item = item,
                        compact = true,
                        onOpenEntry = onOpenEntry,
                        onEntryMenu = onEntryMenu,
                        onOpenArtist = onOpenArtist,
                        onPlayStation = onPlayStation,
                        onStationMenu = onStationMenu,
                    )
                }
                if (isLoadingMore) {
                    CarouselTrailingSpinner(Modifier.fillMaxWidth().padding(vertical = 12.dp))
                }
            }
        }
    }
}

@Composable
private fun CarouselTrailingSpinner(modifier: Modifier = Modifier) {
    Box(contentAlignment = Alignment.Center, modifier = modifier) {
        CircularProgressIndicator(
            color = AppAccent,
            strokeWidth = 2.dp,
            modifier = Modifier.size(20.dp),
        )
    }
}

@OptIn(ExperimentalGlideComposeApi::class, ExperimentalFoundationApi::class)
@Composable
private fun HubBlockyTile(
    item: HubDisplayItem,
    modifier: Modifier,
    onOpenEntry: (LibraryEntry) -> Unit,
    onEntryMenu: (LibraryEntry) -> Unit,
    onOpenArtist: (ArtistsModel) -> Unit,
    onPlayStation: (RadioStation) -> Unit,
    onStationMenu: (RadioStation) -> Unit,
) {
    val energy by EnergySettings.state.collectAsState()
    val glass = AudioauraThemePref.isLiquidGlassActive && !energy.policy.lowPower
    val cardShape = RoundedCornerShape(10.dp)
    val artShape = RoundedCornerShape(7.dp)

    val title: String
    val badge: SourceBadgeType
    val progress: AudiobookProgressInfo?
    val onClick: () -> Unit
    val onLongClick: (() -> Unit)?
    when (item) {
        is HubDisplayItem.Entry -> {
            title = item.entry.name
            badge = item.badge
            progress = item.progress
            onClick = { onOpenEntry(item.entry) }
            onLongClick = if (libraryEntryHasMenu(item.entry)) ({ onEntryMenu(item.entry) }) else null
        }
        is HubDisplayItem.Artist -> {
            title = item.artist.name
            badge = item.badge
            progress = null
            onClick = { onOpenArtist(item.artist) }
            onLongClick = null
        }
        is HubDisplayItem.Station -> {
            title = item.station.name
            badge = item.badge
            progress = null
            onClick = { onPlayStation(item.station) }
            onLongClick = { onStationMenu(item.station) }
        }
    }

    Column(
        modifier = modifier
            .clip(cardShape)
            .background(if (glass) Color.White.copy(alpha = 0.06f) else tone(0xFF15181C))
            .border(1.dp, Color.White.copy(alpha = if (glass) 0.14f else 0.08f), cardShape)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .padding(5.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(if (item is HubDisplayItem.Artist) CircleShape else artShape),
        ) {
            when (item) {
                is HubDisplayItem.Entry -> LibraryEntryCover(item.entry, Modifier.fillMaxSize())
                is HubDisplayItem.Artist -> GlideImage(
                    model = item.artist.coverUri,
                    contentDescription = item.artist.name,
                    contentScale = ContentScale.Crop,
                    loading = placeholder(R.drawable.placeholder),
                    failure = placeholder(R.drawable.placeholder),
                    modifier = Modifier.fillMaxSize(),
                )
                is HubDisplayItem.Station -> RadioStationCover(
                    station = item.station,
                    compact = true,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            SourceBadgePill(
                source = badge,
                fontSize = 6.5.sp,
                paddingHorizontal = 4.dp,
                paddingVertical = 1.dp,
                overlayOnArt = true,
                compact = true,
                modifier = Modifier.align(Alignment.TopEnd).padding(3.dp),
            )
        }
        if (progress != null && progress.started) {
            Spacer(Modifier.height(4.dp))
            AudiobookProgressBar(fraction = if (progress.finished) 1f else progress.fraction, finished = progress.finished)
        }
        Spacer(Modifier.height(5.dp))
        Text(
            text = title,
            color = AppText,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@OptIn(ExperimentalGlideComposeApi::class)
@Composable
private fun HubListRow(
    item: HubDisplayItem,
    compact: Boolean,
    onOpenEntry: (LibraryEntry) -> Unit,
    onEntryMenu: (LibraryEntry) -> Unit,
    onOpenArtist: (ArtistsModel) -> Unit,
    onPlayStation: (RadioStation) -> Unit,
    onStationMenu: (RadioStation) -> Unit,
) {
    val thumbSize = if (compact) 38.dp else 56.dp
    val vertPad = if (compact) 4.dp else 7.dp
    val badge: SourceBadgeType
    val title: String
    val subtitle: String
    val pinned: Boolean
    val progress: AudiobookProgressInfo?
    val isActiveStation: Boolean
    val onClick: () -> Unit
    val onMore: (() -> Unit)?
    val isArtist = item is HubDisplayItem.Artist

    when (item) {
        is HubDisplayItem.Entry -> {
            title = item.entry.name
            subtitle = item.entry.subtitle
            badge = item.badge
            pinned = item.entry.pinned
            progress = item.progress
            isActiveStation = false
            onClick = { onOpenEntry(item.entry) }
            onMore = if (libraryEntryHasMenu(item.entry)) ({ onEntryMenu(item.entry) }) else null
        }
        is HubDisplayItem.Artist -> {
            title = item.artist.name
            subtitle = stringResource(R.string.artist_subtitle)
            badge = item.badge
            pinned = false
            progress = null
            isActiveStation = false
            onClick = { onOpenArtist(item.artist) }
            onMore = null
        }
        is HubDisplayItem.Station -> {
            val currentId by com.music.spotui.di.Graph.currentSongState.songId
            val playing = currentId == RadioPlayer.songIdFor(item.station) &&
                com.music.spotui.di.Graph.currentSongState.playingState.value
            title = item.station.name
            subtitle = stationSubtitle(item.station)
            badge = item.badge
            pinned = RadioFavoritesStore.isFavorite(item.station.stationUuid)
            progress = null
            isActiveStation = playing
            onClick = { onPlayStation(item.station) }
            onMore = { onStationMenu(item.station) }
        }
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .pressable(0.97f) { onClick() }
            .padding(vertical = vertPad),
    ) {
        Box(
            modifier = Modifier
                .size(thumbSize)
                .clip(if (isArtist) CircleShape else RoundedCornerShape(if (compact) 6.dp else 8.dp)),
        ) {
            when (item) {
                is HubDisplayItem.Entry -> LibraryEntryCover(item.entry, Modifier.fillMaxSize())
                is HubDisplayItem.Artist -> GlideImage(
                    model = item.artist.coverUri,
                    contentDescription = item.artist.name,
                    contentScale = ContentScale.Crop,
                    loading = placeholder(R.drawable.placeholder),
                    failure = placeholder(R.drawable.placeholder),
                    modifier = Modifier.fillMaxSize(),
                )
                is HubDisplayItem.Station -> RadioStationCover(
                    station = item.station,
                    compact = true,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            if (isActiveStation) {
                PlayingBars(Modifier.align(Alignment.Center))
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = if (compact) 10.dp else 12.dp),
        ) {
            if (compact) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (pinned) {
                        Icon(
                            Icons.Default.PushPin,
                            contentDescription = null,
                            tint = AppAccent,
                            modifier = Modifier.size(11.dp),
                        )
                    }
                    Text(
                        text = title,
                        color = if (isActiveStation) AppAccent else AppText,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    SourceBadgePill(
                        source = badge,
                        fontSize = 7.5.sp,
                        paddingHorizontal = 5.dp,
                        paddingVertical = 1.dp,
                    )
                }
            } else {
                Text(
                    text = title,
                    color = if (isActiveStation) AppAccent else AppText,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle.isNotBlank() || pinned) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (pinned) {
                            Icon(
                                Icons.Default.PushPin,
                                contentDescription = null,
                                tint = AppAccent,
                                modifier = Modifier.padding(end = 4.dp).size(12.dp),
                            )
                        }
                        if (subtitle.isNotBlank()) {
                            Text(
                                text = subtitle,
                                color = AppMuted,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (progress != null && progress.started) {
                    Spacer(Modifier.height(4.dp))
                    AudiobookProgressBar(
                        fraction = if (progress.finished) 1f else progress.fraction,
                        finished = progress.finished,
                    )
                }
            }
        }

        if (!compact) {
            SourceBadgePill(
                source = badge,
                fontSize = 9.sp,
                paddingHorizontal = 8.dp,
                paddingVertical = 3.dp,
            )
        }
        if (onMore != null) {
            Icon(
                imageVector = Icons.Default.MoreVert,
                contentDescription = stringResource(R.string.content_description_context_menu),
                tint = AppMuted,
                modifier = Modifier
                    .size(if (compact) 28.dp else 32.dp)
                    .clip(CircleShape)
                    .clickable { onMore() }
                    .wrapContentSize()
                    .size(if (compact) 17.dp else 20.dp),
            )
        }
    }
}

@Composable
private fun AudiobookProgressBar(fraction: Float, finished: Boolean) {
    val pct = fraction.coerceIn(0f, 1f)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(3.dp)
            .clip(RoundedCornerShape(50))
            .background(Color.White.copy(alpha = 0.14f)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(pct)
                .height(3.dp)
                .clip(RoundedCornerShape(50))
                .background(if (finished) LibraryHubColors.Spotify else LibraryHubColors.Audiobooks),
        )
    }
}
