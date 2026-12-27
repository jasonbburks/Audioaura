/*
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.music.spotui.ui.screens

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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.ui.platform.testTag
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.engine.R
import app.myspoti.power.EnergySettings
import com.bumptech.glide.integration.compose.ExperimentalGlideComposeApi
import com.bumptech.glide.integration.compose.GlideImage
import com.bumptech.glide.integration.compose.placeholder
import com.music.spotui.data.preferences.AudioauraFilterPrefs
import com.music.spotui.data.preferences.AudioauraThemePref
import com.music.spotui.ui.components.SearchClearButton
import com.music.spotui.ui.components.SourceBadgePill
import com.music.spotui.ui.components.SourceBadgeType
import com.music.spotui.ui.components.launchVoiceSearch
import com.music.spotui.ui.components.pressable
import com.music.spotui.ui.theme.AppMuted
import com.music.spotui.ui.theme.AppText
import com.music.spotui.ui.theme.tone

/** Frosted smoked-glass search bar + rounded-square sliders button on the right. */
@Composable
internal fun GlassSearchHeaderBar(
    text: String,
    placeholderRes: Int,
    onFocusChange: (Boolean) -> Unit,
    focusRequester: FocusRequester,
    onOpenFilters: () -> Unit,
    onTextChange: (String) -> Unit,
) {
    val context = LocalContext.current
    val energy by EnergySettings.state.collectAsState()
    val glass = AudioauraThemePref.isLiquidGlassActive && !energy.policy.lowPower
    val activeFilterCount = AudioauraFilterPrefs.activeFilterCount
    val fieldShape = RoundedCornerShape(26.dp)
    val filterShape = RoundedCornerShape(14.dp)
    val surfaceBg = if (glass) Color(0xFF141820).copy(alpha = 0.72f) else tone(0xFF22252A)
    val borderColor = Color.White.copy(alpha = if (glass) 0.16f else 0.10f)

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .weight(1f)
                .height(48.dp)
                .clip(fieldShape)
                .background(surfaceBg)
                .border(1.dp, borderColor, fieldShape)
                .padding(start = 14.dp, end = 6.dp),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_search_big),
                contentDescription = null,
                tint = AppText.copy(alpha = 0.85f),
                modifier = Modifier.size(19.dp),
            )
            TextField(
                value = text,
                onValueChange = onTextChange,
                singleLine = true,
                textStyle = TextStyle(fontSize = 15.5.sp, color = AppText, fontWeight = FontWeight.Medium),
                colors = TextFieldDefaults.colors(
                    unfocusedContainerColor = Color.Transparent,
                    disabledContainerColor = Color.Transparent,
                    focusedContainerColor = Color.Transparent,
                    disabledIndicatorColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    focusedTextColor = AppText,
                    unfocusedTextColor = AppText,
                    cursorColor = Color.White,
                ),
                placeholder = {
                    Text(
                        text = stringResource(placeholderRes),
                        color = AppMuted,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(focusRequester)
                    .onFocusChanged { onFocusChange(it.isFocused) },
            )
            if (text.isNotEmpty()) {
                SearchClearButton(focusRequester, AppText.copy(alpha = 0.85f)) { onTextChange("") }
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .pressable(0.92f) { launchVoiceSearch(context) },
            ) {
                Icon(
                    imageVector = Icons.Outlined.Mic,
                    contentDescription = stringResource(R.string.voice_search),
                    tint = AppText.copy(alpha = 0.82f),
                    modifier = Modifier.size(19.dp),
                )
            }
        }

        // Right-side frosted sliders button (persisted global source filters).
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(48.dp)
                .clip(filterShape)
                .background(surfaceBg)
                .border(
                    width = 1.dp,
                    color = if (activeFilterCount > 0) Color(0xFF1DB954).copy(alpha = 0.72f) else borderColor,
                    shape = filterShape,
                )
                .pressable(0.93f) { onOpenFilters() },
        ) {
            Icon(
                imageVector = Icons.Rounded.Tune,
                contentDescription = stringResource(R.string.aa_filter_sources_title),
                tint = AppText,
                modifier = Modifier.size(20.dp),
            )
            if (activeFilterCount > 0) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(7.dp)
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF1DB954)),
                )
            }
        }
    }
}

/**
 * Sources-only top filter row directly below the search bar:
 * `All` | `Spotify` | `YouTube` | `Live Radio` | `On Phone`
 * (No `Songs` / `Artists` chips).
 */
@Composable
internal fun SearchSourcesOnlyRow(
    selected: SearchSource,
    sources: List<SearchSource>,
    onSelect: (SearchSource) -> Unit,
) {
    val energy by EnergySettings.state.collectAsState()
    val glass = AudioauraThemePref.isLiquidGlassActive && !energy.policy.lowPower
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 6.dp),
    ) {
        sources.forEach { src ->
            val on = src == selected
            val labelRes = when (src) {
                SearchSource.Both -> R.string.search_source_both
                SearchSource.Spotify -> R.string.search_source_spotify
                SearchSource.YouTube -> R.string.search_source_youtube
                SearchSource.Radio -> R.string.search_source_live_radio
                SearchSource.SiriusXm -> R.string.search_source_siriusxm
                SearchSource.Audiobooks -> R.string.search_source_on_phone
            }
            val activeBg = when (src) {
                SearchSource.YouTube -> Color(0xFFFF2438)
                SearchSource.Spotify -> Color(0xFF1DB954)
                SearchSource.Radio -> Color(0xFF00B8D4)
                SearchSource.SiriusXm -> Color(0xFF1E2B5C)
                SearchSource.Audiobooks -> Color(0xFFF59E0B)
                SearchSource.Both -> Color.White.copy(alpha = 0.24f)
            }
            val activeBorder = when (src) {
                SearchSource.YouTube -> Color(0xFFFF6B7A)
                SearchSource.Spotify -> Color(0xFF5CF28D)
                SearchSource.Radio -> Color(0xFF67E8F9)
                SearchSource.SiriusXm -> Color(0xFF93C5FD)
                SearchSource.Audiobooks -> Color(0xFFFCD34D)
                SearchSource.Both -> Color.White.copy(alpha = 0.55f)
            }
            val activeText = when (src) {
                SearchSource.Spotify, SearchSource.Radio, SearchSource.Audiobooks -> Color(0xFF06080B)
                SearchSource.SiriusXm -> Color(0xFFEFF6FF)
                else -> Color.White
            }
            val shape = RoundedCornerShape(50)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                modifier = Modifier
                    .testTag("src-chip-${src.name}")
                    .height(34.dp)
                    .clip(shape)
                    .background(
                        if (on) activeBg
                        else if (glass) Color(0xFF141820).copy(alpha = 0.62f)
                        else tone(0xFF202328),
                    )
                    .border(
                        width = 1.dp,
                        color = if (on) activeBorder else Color.White.copy(alpha = if (glass) 0.16f else 0.10f),
                        shape = shape,
                    )
                    .pressable(0.95f) { onSelect(src) }
                    .padding(horizontal = 13.dp),
            ) {
                if (on && src == SearchSource.YouTube) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.92f)),
                    )
                }
                Text(
                    text = stringResource(labelRes),
                    color = if (on) activeText else AppText.copy(alpha = 0.88f),
                    fontSize = 13.sp,
                    fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
internal fun SearchFilteredCaption(source: SearchSource) {
    if (source == SearchSource.Both) return
    val name = when (source) {
        SearchSource.Spotify -> "SPOTIFY"
        SearchSource.YouTube -> "YOUTUBE"
        SearchSource.Radio -> "LIVE RADIO"
        SearchSource.SiriusXm -> "SIRIUSXM"
        SearchSource.Audiobooks -> "ON PHONE"
        SearchSource.Both -> ""
    }
    Text(
        text = stringResource(R.string.search_filtered_caption, name),
        color = AppText.copy(alpha = 0.56f),
        fontSize = 10.5.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.8.sp,
        maxLines = 1,
        modifier = Modifier.padding(start = 18.dp, end = 18.dp, top = 6.dp, bottom = 2.dp),
    )
}

@Composable
internal fun SearchGlassSectionHeader(
    title: String,
    totalCount: Int = 0,
    expanded: Boolean = false,
    showSeeAll: Boolean = false,
    onToggleSeeAll: (() -> Unit)? = null,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 6.dp),
    ) {
        Text(
            text = title,
            color = AppText,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.2).sp,
        )
        if (showSeeAll && onToggleSeeAll != null) {
            Text(
                text = when {
                    expanded -> stringResource(R.string.search_show_less)
                    totalCount > 2 -> stringResource(R.string.search_see_all_count, totalCount)
                    else -> stringResource(R.string.search_see_all)
                },
                color = AppText.copy(alpha = 0.65f),
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onToggleSeeAll)
                    .padding(horizontal = 4.dp, vertical = 2.dp),
            )
        }
    }
}

@Composable
private fun InLibraryCheckRow(modifier: Modifier = Modifier) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        modifier = modifier,
    ) {
        Icon(
            imageVector = Icons.Rounded.CheckCircle,
            contentDescription = null,
            tint = Color(0xFFB8C4CE),
            modifier = Modifier.size(12.dp),
        )
        Text(
            text = stringResource(R.string.search_in_library),
            color = Color(0xFFB8C4CE),
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
    }
}

@OptIn(ExperimentalGlideComposeApi::class)
@Composable
internal fun SearchTopResultGlassCard(
    title: String,
    subtitle: String,
    imageUrl: String,
    badge: SourceBadgeType,
    isRound: Boolean,
    inLibrary: Boolean,
    onClick: () -> Unit,
) {
    val energy by EnergySettings.state.collectAsState()
    val glass = AudioauraThemePref.isLiquidGlassActive && !energy.policy.lowPower
    val shape = RoundedCornerShape(18.dp)
    val bgBrush = if (glass) {
        Brush.horizontalGradient(
            listOf(
                Color(0xFF1E2930).copy(alpha = 0.72f),
                Color(0xFF161D26).copy(alpha = 0.68f),
                Color(0xFF202A33).copy(alpha = 0.62f),
            ),
        )
    } else {
        Brush.horizontalGradient(listOf(tone(0xFF1E2228), tone(0xFF1A1D22)))
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(shape)
            .background(bgBrush)
            .border(1.dp, Color.White.copy(alpha = if (glass) 0.16f else 0.10f), shape)
            .pressable(0.97f, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 14.dp),
    ) {
        GlideImage(
            model = imageUrl,
            contentDescription = title,
            contentScale = ContentScale.Crop,
            failure = placeholder(if (badge == SourceBadgeType.LIVE_RADIO) R.drawable.live_radio_cover else R.drawable.placeholder),
            loading = placeholder(if (badge == SourceBadgeType.LIVE_RADIO) R.drawable.live_radio_cover else R.drawable.placeholder),
            modifier = Modifier
                .size(64.dp)
                .clip(if (isRound) CircleShape else RoundedCornerShape(10.dp)),
        )
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = AppText,
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                color = AppText.copy(alpha = 0.72f),
                fontSize = 12.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            SourceBadgePill(
                source = badge,
                fontSize = 9.5.sp,
                paddingHorizontal = 9.dp,
                paddingVertical = 4.dp,
            )
            if (inLibrary) {
                InLibraryCheckRow()
            }
        }
    }
}

@OptIn(ExperimentalGlideComposeApi::class, ExperimentalFoundationApi::class)
@Composable
internal fun SearchGlassResultCard(
    title: String,
    subtitle: String,
    imageUrl: String,
    badge: SourceBadgeType,
    isActive: Boolean = false,
    inLibrary: Boolean = false,
    isRadioFallback: Boolean = false,
    onClick: () -> Unit,
    onMoreClick: (() -> Unit)? = null,
    onSaveClick: (() -> Unit)? = null,
    isSaved: Boolean = inLibrary,
) {
    val energy by EnergySettings.state.collectAsState()
    val glass = AudioauraThemePref.isLiquidGlassActive && !energy.policy.lowPower
    val shape = RoundedCornerShape(14.dp)
    val bgBrush = if (glass) {
        Brush.horizontalGradient(
            listOf(
                Color(0xFF171D26).copy(alpha = 0.68f),
                Color(0xFF12171F).copy(alpha = 0.72f),
            ),
        )
    } else {
        Brush.horizontalGradient(listOf(tone(0xFF1C1F24), tone(0xFF191B20)))
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(shape)
            .background(bgBrush)
            .border(1.dp, Color.White.copy(alpha = if (glass) 0.13f else 0.08f), shape)
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onLongClick = onMoreClick,
                onClick = onClick,
            )
            .padding(start = 10.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
    ) {
        GlideImage(
            model = imageUrl,
            contentDescription = title,
            contentScale = ContentScale.Crop,
            failure = placeholder(if (isRadioFallback) R.drawable.live_radio_cover else R.drawable.placeholder),
            loading = placeholder(if (isRadioFallback) R.drawable.live_radio_cover else R.drawable.placeholder),
            modifier = Modifier
                .size(46.dp)
                .clip(RoundedCornerShape(8.dp)),
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = if (isActive) Color(0xFF1DB954) else AppText,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(1.dp))
            Text(
                text = subtitle,
                color = AppText.copy(alpha = 0.68f),
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        Column(
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            SourceBadgePill(
                source = badge,
                fontSize = 9.sp,
                paddingHorizontal = 8.dp,
                paddingVertical = 3.dp,
            )
            if (inLibrary) {
                InLibraryCheckRow()
            }
        }
        if (onMoreClick != null) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onMoreClick),
            ) {
                Icon(
                    imageVector = Icons.Default.MoreVert,
                    contentDescription = stringResource(R.string.content_description_context_menu),
                    tint = AppText.copy(alpha = 0.70f),
                    modifier = Modifier.size(18.dp),
                )
            }
        } else if (onSaveClick != null) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onSaveClick),
            ) {
                Icon(
                    imageVector = if (isSaved) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    contentDescription = stringResource(if (isSaved) R.string.live_radio_unfavorite else R.string.live_radio_favorite),
                    tint = if (isSaved) Color(0xFF1DB954) else AppText.copy(alpha = 0.72f),
                    modifier = Modifier.size(19.dp),
                )
            }
        } else {
            Spacer(Modifier.width(6.dp))
        }
    }
}
