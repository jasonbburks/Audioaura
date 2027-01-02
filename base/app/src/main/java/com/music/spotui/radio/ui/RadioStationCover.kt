package com.music.spotui.radio.ui

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.engine.R
import com.bumptech.glide.Glide
import com.music.spotui.radio.RadioCoverGenerator
import com.music.spotui.radio.RadioCoverMetadataParser
import com.music.spotui.radio.RadioCoverPrefs
import com.music.spotui.radio.RadioStation
import com.music.spotui.ui.components.LookSheet
import com.music.spotui.ui.theme.AppAccent
import com.music.spotui.ui.theme.AppBorder
import com.music.spotui.ui.theme.AppMuted
import com.music.spotui.ui.theme.AppOnAccent
import com.music.spotui.ui.theme.AppSurface
import com.music.spotui.ui.theme.AppSurfaceElevated
import com.music.spotui.ui.theme.AppText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Displays a radio station cover resolved through [com.music.spotui.radio.RadioStationCoverResolver]:
 * 1. User local image override (always wins immediately)
 * 2. Tier 1: Artist-dedicated station -> Spotify / YTM artist profile photo (full-bleed)
 * 3. Tier 2: Quality-gated favicon (`>=128` full-bleed, `64..127` inset glass, `<64` reject)
 * 4. Tier 3: Homepage `<head>` high-res logo (`apple-touch-icon`, `og:image`, `icon >= 128`)
 * 5. Tier 4: Wikipedia REST summary thumbnail (`>=64px`)
 * 6. Tier 5: Genre-tinted Liquid Glass card (never blurry icons or raw `"EEJ"` initials)
 */
@OptIn(com.bumptech.glide.integration.compose.ExperimentalGlideComposeApi::class)
@Composable
fun RadioStationCover(
    station: RadioStation,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val version = RadioCoverPrefs.overrideVersion
    val localOverride = remember(station.stationUuid, version) {
        RadioCoverPrefs.localImageOverride(station.stationUuid)
    }

    // Memory-only read on the main thread (never calls SharedPreferences synchronously during composition).
    val cached = remember(station.stationUuid, station.favicon, station.homepage, version) {
        if (!localOverride.isNullOrBlank()) null
        else com.music.spotui.radio.RadioStationCoverResolver.getCachedInMemory(station.stationUuid)
    }

    var resolved by remember(station.stationUuid, station.favicon, station.homepage, localOverride, version) {
        mutableStateOf(cached)
    }
    var overrideBitmap by remember(localOverride) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(station.stationUuid, station.favicon, station.homepage, localOverride, version) {
        if (!localOverride.isNullOrBlank()) {
            overrideBitmap = withContext(Dispatchers.IO) {
                runCatching {
                    Glide.with(context).asBitmap().load(Uri.parse(localOverride)).submit().get()
                }.getOrNull()
            }
            return@LaunchedEffect
        }
        overrideBitmap = null
        if (resolved == null) {
            val diskCached = withContext(Dispatchers.IO) {
                com.music.spotui.radio.RadioStationCoverResolver.getCached(context, station.stationUuid)
            }
            if (diskCached != null) {
                resolved = diskCached
            } else {
                resolved = com.music.spotui.radio.RadioStationCoverResolver.resolve(context, station)
            }
        }
    }

    val meta = remember(station.stationUuid, station.name, version) {
        RadioCoverMetadataParser.parse(
            station = station,
            paletteOverrideId = RadioCoverPrefs.paletteOverride(station.stationUuid),
            motifSeedOffset = RadioCoverPrefs.motifSeedOffset(station.stationUuid),
        )
    }

    val localBmp = overrideBitmap
    if (localBmp != null && !localBmp.isRecycled) {
        Image(
            bitmap = localBmp.asImageBitmap(),
            contentDescription = station.name,
            contentScale = ContentScale.Crop,
            modifier = modifier,
        )
        return
    }

    val res = resolved
    if (res != null && !res.imageUrl.isNullOrBlank()) {
        when {
            station.isSiriusXm -> {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = modifier.background(Color(0xFF0B1120)),
                ) {
                    com.bumptech.glide.integration.compose.GlideImage(
                        model = res.imageUrl,
                        contentDescription = station.name,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize().padding(if (compact) 2.dp else 6.dp),
                    )
                }
            }
            res.displayMode == com.music.spotui.radio.RadioCoverDisplayMode.INSET_GLASS -> {
                val startColor = Color(meta.palette.startArgb)
                val endColor = Color(meta.palette.endArgb)
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = modifier
                        .background(Brush.linearGradient(listOf(startColor.copy(alpha = 0.72f), endColor.copy(alpha = 0.90f))))
                        .border(0.75.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(if (compact) 6.dp else 12.dp)),
                ) {
                    com.bumptech.glide.integration.compose.GlideImage(
                        model = res.imageUrl,
                        contentDescription = station.name,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize(if (compact) 0.72f else 0.56f)
                            .clip(RoundedCornerShape(if (compact) 4.dp else 8.dp)),
                    )
                }
            }
            else -> {
                com.bumptech.glide.integration.compose.GlideImage(
                    model = res.imageUrl,
                    contentDescription = station.name,
                    contentScale = ContentScale.Crop,
                    modifier = modifier,
                )
            }
        }
    } else if (station.isSiriusXm) {
        SxmMonogramFallback(
            name = station.name,
            channelNumber = station.channelNumber,
            compact = compact,
            modifier = modifier,
        )
    } else {
        // Tier 5: Genre-tinted Liquid Glass card with crisp radio emblem (no ugly raw initials).
        Box(
            contentAlignment = Alignment.Center,
            modifier = modifier
                .background(
                    Brush.linearGradient(
                        listOf(
                            Color(meta.palette.startArgb).copy(alpha = 0.88f),
                            Color(meta.palette.endArgb).copy(alpha = 0.96f),
                        ),
                    ),
                )
                .border(0.75.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(if (compact) 6.dp else 12.dp)),
        ) {
            androidx.compose.material3.Icon(
                painter = androidx.compose.ui.res.painterResource(R.drawable.ic_radio_filled),
                contentDescription = station.name,
                tint = Color.White.copy(alpha = 0.90f),
                modifier = Modifier.size(if (compact) 22.dp else 44.dp),
            )
        }
    }
}

/** Per-station cover customization bottom sheet (palette preset, re-roll motif, local image, reset). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CustomizeRadioCoverSheet(
    station: RadioStation,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val version = RadioCoverPrefs.overrideVersion
    val activePalette = remember(station.stationUuid, version) {
        RadioCoverPrefs.paletteOverride(station.stationUuid)
    }
    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            RadioCoverPrefs.setLocalImageOverride(context, station.stationUuid, uri.toString())
        }
    }

    LookSheet(onDismissRequest = onDismiss, containerColor = AppSurface) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                RadioStationCover(
                    station = station,
                    compact = false,
                    modifier = Modifier.size(72.dp).clip(RoundedCornerShape(10.dp)),
                )
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.aa_radio_cover_customize), color = AppText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Text(station.name, color = AppMuted, fontSize = 13.sp, maxLines = 1)
                }
            }
            Text(stringResource(R.string.aa_radio_cover_palette), color = AppMuted, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            ) {
                RadioCoverMetadataParser.GenrePalette.entries.forEach { pal ->
                    val selected = activePalette == pal.id
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(if (selected) AppSurfaceElevated else Color.Transparent)
                            .border(1.dp, if (selected) AppAccent else AppBorder, RoundedCornerShape(50))
                            .clickable {
                                RadioCoverPrefs.setLocalImageOverride(context, station.stationUuid, null)
                                RadioCoverPrefs.setPaletteOverride(context, station.stationUuid, pal.id)
                            }
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                    ) {
                        Box(
                            Modifier
                                .size(14.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(Brush.linearGradient(listOf(Color(pal.startArgb), Color(pal.endArgb)))),
                        )
                        Text(pal.displayName, color = AppText, fontSize = 12.sp, maxLines = 1)
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = { RadioCoverPrefs.rerollMotif(context, station.stationUuid) },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(R.string.aa_radio_cover_reroll), color = AppText, maxLines = 1)
                }
                OutlinedButton(
                    onClick = { pickImage.launch(arrayOf("image/*")) },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(R.string.aa_radio_cover_pick_image), color = AppText, maxLines = 1)
                }
            }
            Spacer(Modifier.height(2.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = { RadioCoverPrefs.resetOverride(context, station.stationUuid) },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(R.string.aa_radio_cover_reset), color = AppMuted)
                }
                Button(
                    onClick = onDismiss,
                    colors = ButtonDefaults.buttonColors(containerColor = AppAccent, contentColor = AppOnAccent),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(R.string.aa_filter_done), fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
