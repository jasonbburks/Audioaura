package com.music.spotui.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import com.music.spotui.ui.theme.tone
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.engine.R
import com.music.spotui.data.preferences.AndroidAutoPrefs
import com.music.spotui.di.AutoSortOrder
import com.music.spotui.di.AutoSortSection
import com.music.spotui.ui.theme.AppAccent
import com.music.spotui.ui.theme.AppMuted
import com.music.spotui.ui.theme.AppText

/**
 * Settings > Android Auto:
 * Configures the 4th root tab override (defaulting to `Offline`), Quick Picks composition,
 * and collapsible global / per-section sorting (including custom order).
 */
@Composable
internal fun SettingsAndroidAutoPage() {
    val ctx = LocalContext.current
    val carConnected by AndroidAutoPrefs.carConnected.collectAsState()
    val currentTab = AndroidAutoPrefs.fourthTab
    var sortingExpanded by remember { mutableStateOf(false) }
    var activeReorderSection by remember { mutableStateOf<AutoSortSection?>(null) }

    Text(
        text = stringResource(
            if (carConnected) R.string.aa_settings_connected else R.string.aa_settings_disconnected,
        ),
        color = if (carConnected) AppAccent else AppMuted,
        fontSize = 13.sp,
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
    )

    @Suppress("OPT_IN_USAGE")
    val options = listOf(
        AndroidAutoPrefs.FourthTab.OFFLINE to R.string.aa_tab_offline,
        AndroidAutoPrefs.FourthTab.RADIO to R.string.aa_tab_radio,
        AndroidAutoPrefs.FourthTab.AUDIOBOOKS to R.string.aa_tab_audiobooks,
        AndroidAutoPrefs.FourthTab.PODCASTS to R.string.aa_tab_podcasts,
    )
    var showFourthTabSheet by remember { mutableStateOf(false) }
    val activeTabLabel = stringResource(
        options.firstOrNull { it.first == currentTab }?.second ?: R.string.aa_tab_offline,
    )

    Section(R.string.aa_settings_fourth_tab)
    SettingsCard {
        SettingsNavRow(
            title = stringResource(R.string.aa_settings_fourth_tab),
            detail = stringResource(R.string.aa_settings_fourth_tab_detail),
            value = activeTabLabel,
            onClick = { showFourthTabSheet = true },
        )
    }

    if (showFourthTabSheet) {
        @OptIn(ExperimentalMaterial3Api::class)
        ModalBottomSheet(
            onDismissRequest = { showFourthTabSheet = false },
            containerColor = tone(0xFF1F2229),
        ) {
            Column(Modifier.fillMaxWidth().padding(bottom = 20.dp)) {
                Text(
                    text = stringResource(R.string.aa_settings_fourth_tab),
                    color = AppText,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                )
                options.forEach { (tab, titleRes) ->
                    val selected = currentTab == tab
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                AndroidAutoPrefs.setFourthTab(ctx, tab)
                                showFourthTabSheet = false
                            }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                    ) {
                        RadioButton(
                            selected = selected,
                            onClick = null,
                            colors = RadioButtonDefaults.colors(
                                selectedColor = AppAccent,
                                unselectedColor = AppMuted,
                            ),
                        )
                        Text(
                            text = stringResource(titleRes),
                            color = if (selected) AppText else AppText.copy(alpha = 0.85f),
                            fontSize = 15.5.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            modifier = Modifier.padding(start = 12.dp),
                        )
                    }
                }
            }
        }
    }

    Section(R.string.aa_tab_quick_picks)
    SettingsCard {
        OptionRow(
            label = stringResource(R.string.aa_qp_radio_title),
            detail = stringResource(R.string.aa_qp_radio_detail),
            checked = AndroidAutoPrefs.includeRadioInQuickPicks,
            onChecked = { AndroidAutoPrefs.setIncludeRadioInQuickPicks(ctx, it) },
        )
        SettingsCardDivider()
        OptionRow(
            label = stringResource(R.string.aa_qp_books_title),
            detail = stringResource(R.string.aa_qp_books_detail),
            checked = AndroidAutoPrefs.includeAudiobooksInQuickPicks,
            onChecked = { AndroidAutoPrefs.setIncludeAudiobooksInQuickPicks(ctx, it) },
        )
    }

    SettingsCard {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clickable { sortingExpanded = !sortingExpanded }
                .padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Android Auto Sorting",
                    color = AppText,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "Default: ${AndroidAutoPrefs.defaultSortOrder.label}",
                    color = AppMuted,
                    fontSize = 12.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                imageVector = if (sortingExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                contentDescription = if (sortingExpanded) "Collapse" else "Expand",
                tint = AppMuted,
            )
        }

        AnimatedVisibility(visible = sortingExpanded) {
            Column {
                SettingsCardDivider()
                val currentSort = AndroidAutoPrefs.defaultSortOrder
                AutoSortOrder.entries.forEachIndexed { idx, option ->
                    OptionRow(
                        label = option.label,
                        detail = if (option == AutoSortOrder.ALPHA_AZ) {
                            "Bucket 0: Symbols on top (!, #), Bucket 1: Letters (A–Z), Bucket 2: Numbers (0–9)"
                        } else "",
                        checked = currentSort == option,
                        onChecked = { AndroidAutoPrefs.setDefaultSortOrder(ctx, option) },
                    )
                    if (idx < AutoSortOrder.entries.lastIndex) SettingsCardDivider()
                }

                SettingsCardDivider()
                Text(
                    text = "Per-section overrides",
                    color = AppMuted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                )

                AutoSortSection.entries.forEachIndexed { sIdx, section ->
                    var menuOpen by remember(section) { mutableStateOf(false) }
                    val override = AndroidAutoPrefs.sectionSortOverride(section)
                    val effective = AndroidAutoPrefs.effectiveSortOrder(section)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { menuOpen = true }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(text = section.label, color = AppText, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Text(
                                text = override?.label ?: "Default (${effective.label})",
                                color = if (override != null) AppAccent else AppMuted,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (effective == AutoSortOrder.CUSTOM) {
                            Text(
                                text = if (activeReorderSection == section) "Done" else "Reorder",
                                color = AppAccent,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .clickable {
                                        activeReorderSection = if (activeReorderSection == section) null else section
                                    }
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        }
                        Box {
                            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                DropdownMenuItem(
                                    text = { Text("Use Default (${AndroidAutoPrefs.defaultSortOrder.label})") },
                                    onClick = {
                                        menuOpen = false
                                        AndroidAutoPrefs.setSectionSortOrder(ctx, section, null)
                                    },
                                )
                                AutoSortOrder.entries.forEach { order ->
                                    DropdownMenuItem(
                                        text = { Text(order.label) },
                                        onClick = {
                                            menuOpen = false
                                            AndroidAutoPrefs.setSectionSortOrder(ctx, section, order)
                                            if (order == AutoSortOrder.CUSTOM) activeReorderSection = section
                                        },
                                    )
                                }
                            }
                        }
                    }

                    if (activeReorderSection == section && effective == AutoSortOrder.CUSTOM) {
                        val seen = AndroidAutoPrefs.seenItems(section)
                        val customIds = AndroidAutoPrefs.customOrder(section)
                        val ordered = remember(seen, customIds) {
                            val titleById = seen.associate { it.first to it.second }
                            val inOrder = customIds.filter { it in titleById }.map { it to titleById[it].orEmpty() }
                            val remaining = seen.filter { it.first !in customIds }
                            (inOrder + remaining).ifEmpty {
                                customIds.map { it to it }
                            }
                        }
                        if (ordered.isEmpty()) {
                            Text(
                                text = "Open ${section.label} on Android Auto once to populate items for reordering.",
                                color = AppMuted,
                                fontSize = 12.sp,
                                modifier = Modifier.padding(start = 24.dp, end = 16.dp, bottom = 10.dp),
                            )
                        } else {
                            ordered.forEachIndexed { rIdx, (id, title) ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 24.dp, end = 8.dp, top = 2.dp, bottom = 2.dp),
                                ) {
                                    Text(
                                        text = title.ifBlank { id },
                                        color = AppText,
                                        fontSize = 13.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    IconButton(
                                        enabled = rIdx > 0,
                                        onClick = {
                                            val next = ordered.map { it.first }.toMutableList()
                                            val tmp = next[rIdx - 1]
                                            next[rIdx - 1] = next[rIdx]
                                            next[rIdx] = tmp
                                            AndroidAutoPrefs.setCustomOrder(ctx, section, next)
                                        },
                                        modifier = Modifier.size(32.dp),
                                    ) {
                                        Icon(Icons.Rounded.ArrowUpward, contentDescription = "Move up", tint = if (rIdx > 0) AppText else AppMuted.copy(alpha = 0.3f), modifier = Modifier.size(16.dp))
                                    }
                                    IconButton(
                                        enabled = rIdx < ordered.lastIndex,
                                        onClick = {
                                            val next = ordered.map { it.first }.toMutableList()
                                            val tmp = next[rIdx + 1]
                                            next[rIdx + 1] = next[rIdx]
                                            next[rIdx] = tmp
                                            AndroidAutoPrefs.setCustomOrder(ctx, section, next)
                                        },
                                        modifier = Modifier.size(32.dp),
                                    ) {
                                        Icon(Icons.Rounded.ArrowDownward, contentDescription = "Move down", tint = if (rIdx < ordered.lastIndex) AppText else AppMuted.copy(alpha = 0.3f), modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                        }
                    }

                    if (sIdx < AutoSortSection.entries.lastIndex) SettingsCardDivider()
                }
            }
        }
    }
}
