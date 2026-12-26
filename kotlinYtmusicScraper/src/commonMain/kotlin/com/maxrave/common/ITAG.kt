/*
 * SPDX-License-Identifier: GPL-3.0-only
 * Minimal Android-only shim for Audioaura's integration of SimpMusic's kotlinYtmusicScraper.
 */
package com.maxrave.common

object ITAG {
    const val AUDIO_OPUS_MEDIUM: Int = 250
    val AUDIO: Set<Int> = setOf(139, 140, 141, 249, 250, 251, 599, 600, 774)
    val VIDEO: Set<Int> = setOf(
        18, 22, 133, 134, 135, 136, 137, 160,
        242, 243, 244, 247, 248, 271, 278, 313,
        394, 395, 396, 397, 398, 399, 400, 401,
    )
}
