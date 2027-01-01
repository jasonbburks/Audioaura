/*
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.music.spotui.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bumptech.glide.integration.compose.ExperimentalGlideComposeApi
import com.bumptech.glide.integration.compose.GlideImage
import com.music.spotui.data.api.ProfileCache
import com.music.spotui.di.SongPlayer
import com.music.spotui.pass.PassQr
import com.music.spotui.service.JamRelayClient
import com.music.spotui.service.JamRelayStatus
import com.music.spotui.service.JamSessionManager
import com.music.spotui.service.JamTrackSource
import com.music.spotui.ui.theme.AppAccent
import com.music.spotui.ui.theme.AppMuted
import com.music.spotui.ui.theme.AppText

/**
 * Modal bottom sheet for **AudioAura Jam** hybrid collaborative queue sessions.
 * Uses the optional Render relay (`wss://`/`https://`) for cellular & Wireless Android Auto
 * support, while keeping the embedded LAN server active as a local Wi-Fi / hotspot fallback.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalGlideComposeApi::class)
@Composable
fun AudioAuraJamSheet(
    hostName: String? = null,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val room by JamSessionManager.room.collectAsState()
    val relayStatus by JamRelayClient.status.collectAsState()
    val relayPublicUrl by JamRelayClient.publicUrl.collectAsState()
    val relayError by JamRelayClient.lastError.collectAsState()

    var relayInput by remember { mutableStateOf(JamRelayClient.savedRelayUrl(context)) }
    var showRelayConfig by remember { mutableStateOf(false) }
    val onWifiNow = JamRelayClient.isOnWifi(context)

    LaunchedEffect(Unit) {
        ProfileCache.seed(context)
        SongPlayer.ensureJamBridge()
    }

    val resolvedHostName = hostName?.takeIf { it.isNotBlank() }
        ?: ProfileCache.name?.takeIf { it.isNotBlank() }
        ?: "Host"

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("AudioAura Jam", color = AppText, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                val badgeText = when {
                    relayStatus == JamRelayStatus.CONNECTED -> "Relay · Live"
                    relayStatus == JamRelayStatus.CONNECTING -> "Relay · Connecting…"
                    relayStatus == JamRelayStatus.RECONNECTING -> "Relay · Reconnecting…"
                    relayStatus == JamRelayStatus.ERROR -> "Relay · Offline"
                    relayInput.isNotBlank() && onWifiNow -> "Wi-Fi (Relay Standby)"
                    relayInput.isNotBlank() -> "Relay Ready"
                    else -> "Wi-Fi / Hotspot"
                }
                val badgeColor = when (relayStatus) {
                    JamRelayStatus.CONNECTED -> Color(0xFF22D3EE)
                    JamRelayStatus.ERROR -> Color(0xFFF87171)
                    JamRelayStatus.CONNECTING, JamRelayStatus.RECONNECTING -> Color(0xFFFBBF24)
                    else -> AppMuted
                }
                Text(
                    text = badgeText,
                    color = badgeColor,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(badgeColor.copy(alpha = 0.14f))
                        .clickable { showRelayConfig = !showRelayConfig }
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }

            if (showRelayConfig) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.White.copy(alpha = 0.05f))
                        .padding(12.dp),
                ) {
                    Text("Cellular Relay URL (Optional)", color = AppText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        "Paste your Render jam-relay URL so guests can join over cellular & Wireless Android Auto with no shared Wi-Fi.",
                        color = AppMuted,
                        fontSize = 11.5.sp,
                    )
                    OutlinedTextField(
                        value = relayInput,
                        onValueChange = { relayInput = it },
                        singleLine = true,
                        placeholder = { Text("https://audioaura-jam-relay.onrender.com") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        TextButton(
                            onClick = {
                                relayInput = JamRelayClient.saveRelayUrl(context, "")
                                Toast.makeText(context, "Using local Wi-Fi / hotspot", Toast.LENGTH_SHORT).show()
                                showRelayConfig = false
                            },
                        ) { Text("Clear") }
                        Spacer(Modifier.weight(1f))
                        Button(
                            onClick = {
                                relayInput = JamRelayClient.saveRelayUrl(context, relayInput)
                                Toast.makeText(
                                    context,
                                    if (relayInput.isNotBlank()) "Cellular relay saved" else "Relay cleared",
                                    Toast.LENGTH_SHORT,
                                ).show()
                                showRelayConfig = false
                            },
                        ) { Text("Save") }
                    }
                    if (relayError.isNotBlank() && relayStatus == JamRelayStatus.ERROR) {
                        Text("Last error: $relayError", color = Color(0xFFF87171), fontSize = 11.sp)
                    }
                }
            }

            val active = room
            if (active == null) {
                Text(
                    if (relayInput.isNotBlank() && !onWifiNow) {
                        "Not on Wi-Fi — starting a room connects through your cellular relay for a public HTTPS link + QR code."
                    } else if (relayInput.isNotBlank()) {
                        "On Wi-Fi — using fast local Wi-Fi mode (relay stays idle until you're off Wi-Fi)."
                    } else {
                        "Start a collaborative queue room on your Wi-Fi or hotspot. Guests scan the QR code to search and add Spotify or YouTube tracks. Tap \"Wi-Fi / Hotspot\" above to add a cellular relay URL."
                    },
                    color = AppMuted,
                    fontSize = 13.5.sp,
                )
                Button(
                    onClick = {
                        SongPlayer.ensureJamBridge()
                        JamSessionManager.createRoom(
                            hostName = resolvedHostName,
                            startLanServer = true,
                            relayBaseUrl = JamRelayClient.effectiveRelayUrl(context),
                        )
                        SongPlayer.refreshJamState()
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Start Jam", maxLines = 1, softWrap = false)
                }
            } else {
                val shareUrl = relayPublicUrl.ifBlank { active.relayUrl }.ifBlank { active.lanUrl }
                Text(
                    "Room Code: ${active.code}",
                    color = AppAccent,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                )
                if (shareUrl.isNotBlank()) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    ) {
                        PassQr(text = shareUrl)
                    }
                    Text(
                        shareUrl,
                        color = AppMuted,
                        fontSize = 12.5.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (relayPublicUrl.isNotBlank() && active.lanUrl.isNotBlank() && relayPublicUrl != active.lanUrl) {
                        Text("Local fallback: ${active.lanUrl}", color = AppMuted.copy(alpha = 0.7f), fontSize = 11.sp)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("AudioAura Jam", shareUrl))
                                Toast.makeText(context, "Jam link copied", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Copy Link", maxLines = 1, softWrap = false)
                        }
                        OutlinedButton(
                            onClick = {
                                val share = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, "Join my AudioAura Jam (code ${active.code}): $shareUrl")
                                }
                                runCatching { context.startActivity(Intent.createChooser(share, "Share Jam")) }
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Share", maxLines = 1, softWrap = false)
                        }
                    }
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
                            Spacer(Modifier.width(6.dp))
                            Text(if (active.locked) "Unlock" else "Lock", maxLines = 1, softWrap = false)
                        }
                        OutlinedButton(
                            onClick = {
                                JamSessionManager.leaveRoom()
                                SongPlayer.refreshJamState()
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("End Jam", maxLines = 1, softWrap = false)
                        }
                    }
                } else {
                    OutlinedButton(
                        onClick = {
                            JamSessionManager.leaveRoom()
                            SongPlayer.refreshJamState()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Leave Jam", maxLines = 1, softWrap = false)
                    }
                }

                Text("Members (${active.members.size})", color = AppText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                active.members.forEach { member ->
                    val label = when {
                        member.host && member.name.equals("Host", ignoreCase = true) -> "Host"
                        member.host -> "${member.name} (Host)"
                        else -> member.name
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = label,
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
                if (active.queue.isEmpty()) {
                    Text(
                        "Tracks guests add show up here and are queued into playback automatically.",
                        color = AppMuted,
                        fontSize = 12.5.sp,
                    )
                } else {
                    active.queue.forEachIndexed { idx, entry ->
                        val sourceColor = if (entry.source == JamTrackSource.SPOTIFY) Color(0xFF1ED760) else Color(0xFFFF4E45)
                        val sourceLabel = if (entry.source == JamTrackSource.SPOTIFY) "Spotify" else "YouTube"
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                        ) {
                            if (entry.coverUrl.isNotBlank()) {
                                GlideImage(
                                    model = entry.coverUrl,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.size(40.dp).clip(RoundedCornerShape(8.dp)),
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(Color.White.copy(alpha = 0.08f)),
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(entry.title, color = AppText, fontSize = 13.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        text = sourceLabel,
                                        color = sourceColor,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Text(
                                        text = buildString {
                                            if (entry.artist.isNotBlank()) append("${entry.artist} · ")
                                            append("by ${entry.addedByName}")
                                        },
                                        color = AppMuted,
                                        fontSize = 11.5.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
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
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}
