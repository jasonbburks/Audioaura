/*
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.music.spotui.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.music.spotui.service.JamSessionManager
import com.music.spotui.ui.theme.AppAccent
import com.music.spotui.ui.theme.AppMuted
import com.music.spotui.ui.theme.AppText

/**
 * Modal bottom sheet for **AudioAura Jam** collaborative queue sessions.
 * Isolated from core playback so closing/ending never interrupts audio.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun JamSheet(
    hostName: String = "Host",
    onDismiss: () -> Unit,
) {
    val room by JamSessionManager.room.collectAsState()

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp),
        ) {
            Text("AudioAura Jam", color = AppText, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            val active = room
            if (active == null) {
                Text(
                    "Start a collaborative queue room on your local Wi-Fi. Guests can view Now Playing and add Spotify or YouTube tracks.",
                    color = AppMuted,
                    fontSize = 13.5.sp,
                )
                Button(
                    onClick = { JamSessionManager.createRoom(hostName, startLanServer = true) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Start Jam")
                }
            } else {
                Text("Room Code: ${active.code}", color = AppAccent, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                if (active.lanUrl.isNotBlank()) {
                    Text("Share Link: ${active.lanUrl}", color = AppMuted, fontSize = 12.5.sp)
                }
                if (active.isHost) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = { JamSessionManager.setLocked(!active.locked) },
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                imageVector = if (active.locked) Icons.Rounded.Lock else Icons.Rounded.LockOpen,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(if (active.locked) " Unlock Queue" else " Lock Queue")
                        }
                        OutlinedButton(
                            onClick = { JamSessionManager.leaveRoom() },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("End Jam")
                        }
                    }
                } else {
                    OutlinedButton(onClick = { JamSessionManager.leaveRoom() }, modifier = Modifier.fillMaxWidth()) {
                        Text("Leave Jam")
                    }
                }

                Text("Members (${active.members.size})", color = AppText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                active.members.forEach { member ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = if (member.host) "${member.name} (Host)" else member.name,
                            color = AppText,
                            fontSize = 13.5.sp,
                            modifier = Modifier.weight(1f),
                        )
                        if (active.isHost && !member.host) {
                            IconButton(onClick = { JamSessionManager.kickGuest(member.userUri) }, modifier = Modifier.size(30.dp)) {
                                Icon(Icons.Rounded.Close, contentDescription = "Kick guest", modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }

                Text("Collaborative Queue (${active.queue.size})", color = AppText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                active.queue.forEachIndexed { idx, entry ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(entry.title, color = AppText, fontSize = 13.5.sp, maxLines = 1)
                            Text("${entry.source.name} · added by ${entry.addedByName}", color = AppMuted, fontSize = 11.5.sp, maxLines = 1)
                        }
                        if (active.isHost) {
                            IconButton(
                                enabled = idx > 0,
                                onClick = { JamSessionManager.moveTrack(entry.id, moveUp = true) },
                                modifier = Modifier.size(28.dp),
                            ) { Icon(Icons.Rounded.ArrowUpward, contentDescription = "Move up", modifier = Modifier.size(16.dp)) }
                            IconButton(
                                enabled = idx < active.queue.lastIndex,
                                onClick = { JamSessionManager.moveTrack(entry.id, moveUp = false) },
                                modifier = Modifier.size(28.dp),
                            ) { Icon(Icons.Rounded.ArrowDownward, contentDescription = "Move down", modifier = Modifier.size(16.dp)) }
                            IconButton(
                                onClick = { JamSessionManager.removeTrack(entry.id) },
                                modifier = Modifier.size(28.dp),
                            ) { Icon(Icons.Rounded.DeleteOutline, contentDescription = "Remove track", modifier = Modifier.size(16.dp)) }
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}
