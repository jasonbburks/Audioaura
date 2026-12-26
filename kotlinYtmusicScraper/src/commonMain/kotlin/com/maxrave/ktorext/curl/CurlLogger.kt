/*
 * SPDX-License-Identifier: GPL-3.0-only
 * Minimal Android-only shim for Audioaura's integration of SimpMusic's kotlinYtmusicScraper.
 */
package com.maxrave.ktorext.curl

import io.ktor.client.plugins.api.createClientPlugin

class CurlLoggerConfig {
    var logger: (String) -> Unit = {}
}

val CurlLogger = createClientPlugin("CurlLogger", ::CurlLoggerConfig) {
    // No-op in Audioaura to avoid leaking auth headers/cookies into logs.
}
