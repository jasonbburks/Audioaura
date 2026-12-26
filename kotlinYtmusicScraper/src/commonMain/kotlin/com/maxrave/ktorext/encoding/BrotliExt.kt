/*
 * SPDX-License-Identifier: GPL-3.0-only
 * Minimal Android-only shim for Audioaura's integration of SimpMusic's kotlinYtmusicScraper.
 */
package com.maxrave.ktorext.encoding

import io.ktor.client.plugins.compression.ContentEncodingConfig

fun ContentEncodingConfig.brotli(quality: Float? = null) {
    // Audioaura uses gzip/deflate via Ktor ContentEncoding without bundling a separate brotli decoder here.
}
