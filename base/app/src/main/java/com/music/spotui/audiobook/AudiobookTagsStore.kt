/*
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.music.spotui.audiobook

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.music.spotui.data.local.ListenLedgerDb
import com.music.spotui.ui.theme.AppMuted
import com.music.spotui.ui.theme.AppText

/**
 * Reactive store for Libby-style Audiobook Tags backed by [ListenLedgerDb].
 * System tags: **Want to Read**, **Currently Reading**, and **Read** (non-deletable), plus unlimited custom tags.
 */
object AudiobookTagsStore {
    @Volatile private var syncedOnceThisSession = false
    var version by mutableIntStateOf(0)
        private set

    fun normalizeBookId(raw: String): String =
        raw.trim().removePrefix("local-audiobook:").removePrefix("spotify:audiobook:")

    fun tags(): List<ListenLedgerDb.AudiobookTag> {
        @Suppress("UNUSED_VARIABLE") val v = version
        ListenLedgerDb.ensureSystemAudiobookTags()
        return ListenLedgerDb.listAudiobookTags()
    }

    fun links(): Map<String, Set<String>> {
        @Suppress("UNUSED_VARIABLE") val v = version
        return ListenLedgerDb.allAudiobookTagLinks()
    }

    fun tagIdsFor(bookId: String): Set<String> {
        @Suppress("UNUSED_VARIABLE") val v = version
        return ListenLedgerDb.tagIdsForBook(normalizeBookId(bookId))
    }

    fun bookMatchesTag(bookId: String, selectedTagId: String?): Boolean {
        if (selectedTagId.isNullOrBlank()) return true
        return selectedTagId in tagIdsFor(bookId)
    }

    fun createTag(name: String): ListenLedgerDb.AudiobookTag? {
        val created = ListenLedgerDb.createAudiobookTag(name) ?: return null
        version++
        return created
    }

    fun renameTag(tagId: String, newName: String): Boolean {
        val ok = ListenLedgerDb.renameAudiobookTag(tagId, newName)
        if (ok) version++
        return ok
    }

    fun deleteTag(tagId: String): Boolean {
        val ok = ListenLedgerDb.deleteAudiobookTag(tagId)
        if (ok) version++
        return ok
    }

    fun toggleTag(bookId: String, tagId: String, assigned: Boolean) {
        val norm = normalizeBookId(bookId)
        if (norm.isBlank()) return
        if (assigned) ListenLedgerDb.assignAudiobookTag(norm, tagId)
        else ListenLedgerDb.removeAudiobookTag(norm, tagId)
        version++
    }

    /** Automatically assigns **Currently Reading** and removes **Want to Read** / **Read** when started. */
    fun markCurrentlyReading(bookId: String) {
        val norm = normalizeBookId(bookId)
        if (norm.isBlank()) return
        if (ListenLedgerDb.markAudiobookCurrentlyReading(norm)) {
            version++
        }
    }

    /** Automatically assigns **Read** and removes **Want to Read** / **Currently Reading** when finished. */
    fun markRead(bookId: String) {
        val norm = normalizeBookId(bookId)
        if (norm.isBlank()) return
        if (ListenLedgerDb.markAudiobookRead(norm)) {
            version++
        }
    }

    /** Clears **Read** and **Currently Reading** when a book is reset/unmarked as finished at 0:00. */
    fun markUnfinished(bookId: String) {
        val norm = normalizeBookId(bookId)
        if (norm.isBlank()) return
        if (ListenLedgerDb.clearAudiobookReadingStatus(norm)) {
            version++
        }
    }

    /**
     * Backfills started-but-unfinished audiobooks into **Currently Reading** (and completed ones
     * into **Read**) from [progressEntries]. Safe to call on a background thread.
     *
     * Runs automatically once per session unless [force] is true, so manual tag removals aren't
     * overwritten while the user is browsing the same session.
     */
    fun syncFromProgress(
        progressEntries: Collection<com.music.spotui.data.local.LocalBookProgress>,
        force: Boolean = false,
    ): Boolean {
        if (syncedOnceThisSession && !force) return false
        syncedOnceThisSession = true
        if (progressEntries.isEmpty()) return false
        ListenLedgerDb.ensureSystemAudiobookTags()
        var changed = false
        for (entry in progressEntries) {
            val norm = normalizeBookId(entry.bookId)
            if (norm.isBlank()) continue
            val current = ListenLedgerDb.tagIdsForBook(norm)
            if (entry.finished) {
                if (ListenLedgerDb.TAG_READ_ID !in current) {
                    if (ListenLedgerDb.markAudiobookRead(norm)) changed = true
                }
            } else if (entry.positionMs > 0L) {
                if (ListenLedgerDb.TAG_READ_ID !in current && ListenLedgerDb.TAG_CURRENTLY_READING_ID !in current) {
                    if (ListenLedgerDb.markAudiobookCurrentlyReading(norm)) changed = true
                }
            }
        }
        return changed
    }

    fun notifyChanged() {
        version++
    }

    fun resetSyncFlagForTest() {
        syncedOnceThisSession = false
    }
}

@Composable
fun AudiobookTagFilterRow(
    selectedTagId: String?,
    onSelectTag: (String?) -> Unit,
    onNewTagClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tags = AudiobookTagsStore.tags()
    val accent = Color(0xFFFFC107)
    val chipColors = FilterChipDefaults.filterChipColors(
        containerColor = Color.White.copy(alpha = 0.06f),
        labelColor = AppText.copy(alpha = 0.85f),
        selectedContainerColor = accent.copy(alpha = 0.22f),
        selectedLabelColor = accent,
        selectedLeadingIconColor = accent,
    )
    val chipBorder = FilterChipDefaults.filterChipBorder(
        enabled = true,
        selected = false,
        borderColor = Color.White.copy(alpha = 0.16f),
        selectedBorderColor = accent.copy(alpha = 0.72f),
    )
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 6.dp),
    ) {
        FilterChip(
            selected = selectedTagId == null,
            onClick = { onSelectTag(null) },
            label = { Text("All", fontSize = 12.5.sp, fontWeight = if (selectedTagId == null) FontWeight.SemiBold else FontWeight.Normal) },
            shape = RoundedCornerShape(50),
            colors = chipColors,
            border = FilterChipDefaults.filterChipBorder(
                enabled = true,
                selected = selectedTagId == null,
                borderColor = Color.White.copy(alpha = 0.16f),
                selectedBorderColor = accent.copy(alpha = 0.72f),
            ),
        )
        tags.forEach { tag ->
            val isSelected = selectedTagId == tag.id
            FilterChip(
                selected = isSelected,
                onClick = { onSelectTag(if (isSelected) null else tag.id) },
                label = { Text(tag.name, fontSize = 12.5.sp, fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal) },
                shape = RoundedCornerShape(50),
                colors = chipColors,
                border = FilterChipDefaults.filterChipBorder(
                    enabled = true,
                    selected = isSelected,
                    borderColor = Color.White.copy(alpha = 0.16f),
                    selectedBorderColor = accent.copy(alpha = 0.72f),
                ),
            )
        }
        FilterChip(
            selected = false,
            onClick = onNewTagClick,
            leadingIcon = { Icon(Icons.Rounded.Add, contentDescription = null, tint = accent, modifier = Modifier.size(16.dp)) },
            label = { Text("New Tag", fontSize = 12.5.sp) },
            shape = RoundedCornerShape(50),
            colors = chipColors,
            border = chipBorder,
        )
    }
}

@Composable
fun ManageAudiobookTagsDialog(
    bookId: String?,
    bookTitle: String = "",
    onDismiss: () -> Unit,
) {
    val tags = AudiobookTagsStore.tags()
    val assigned = remember(bookId, AudiobookTagsStore.version) {
        if (bookId != null) AudiobookTagsStore.tagIdsFor(bookId) else emptySet()
    }
    var newTagName by remember { mutableStateOf("") }
    var renameTarget by remember { mutableStateOf<ListenLedgerDb.AudiobookTag?>(null) }
    var renameText by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text(if (bookId != null) "Manage Tags" else "Audiobook Tags", fontWeight = FontWeight.Bold)
                if (bookTitle.isNotBlank()) {
                    Text(bookTitle, color = AppMuted, fontSize = 12.5.sp, maxLines = 1)
                }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                tags.forEach { tag ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = bookId != null) {
                                if (bookId != null) {
                                    AudiobookTagsStore.toggleTag(bookId, tag.id, tag.id !in assigned)
                                }
                            }
                            .padding(vertical = 2.dp),
                    ) {
                        if (bookId != null) {
                            Checkbox(
                                checked = tag.id in assigned,
                                onCheckedChange = { on -> AudiobookTagsStore.toggleTag(bookId, tag.id, on) },
                            )
                            Spacer(Modifier.width(4.dp))
                        }
                        Text(tag.name, color = AppText, fontSize = 14.sp, modifier = Modifier.weight(1f))
                        if (!tag.isSystem) {
                            IconButton(
                                onClick = {
                                    renameTarget = tag
                                    renameText = tag.name
                                },
                                modifier = Modifier.size(32.dp),
                            ) {
                                Icon(Icons.Rounded.Edit, contentDescription = "Rename tag", modifier = Modifier.size(16.dp))
                            }
                            IconButton(
                                onClick = { AudiobookTagsStore.deleteTag(tag.id) },
                                modifier = Modifier.size(32.dp),
                            ) {
                                Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete tag", modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        value = newTagName,
                        onValueChange = { newTagName = it },
                        singleLine = true,
                        label = { Text("New custom tag") },
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        enabled = newTagName.isNotBlank(),
                        onClick = {
                            val created = AudiobookTagsStore.createTag(newTagName)
                            if (created != null && bookId != null) {
                                AudiobookTagsStore.toggleTag(bookId, created.id, true)
                            }
                            newTagName = ""
                        },
                    ) {
                        Text("Add")
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Done") }
        },
    )

    renameTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Rename Tag") },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    singleLine = true,
                    label = { Text("Tag name") },
                )
            },
            confirmButton = {
                TextButton(
                    enabled = renameText.isNotBlank(),
                    onClick = {
                        AudiobookTagsStore.renameTag(target.id, renameText)
                        renameTarget = null
                    },
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text("Cancel") }
            },
        )
    }
}
