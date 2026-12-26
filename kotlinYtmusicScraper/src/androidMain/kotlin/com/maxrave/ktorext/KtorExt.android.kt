/*
 * SPDX-License-Identifier: GPL-3.0-only
 * Minimal Android-only shim for Audioaura's integration of SimpMusic's kotlinYtmusicScraper.
 */
package com.maxrave.ktorext

import io.ktor.client.engine.HttpClientEngineFactory
import io.ktor.client.engine.okhttp.OkHttp

actual fun getEngine(): HttpClientEngineFactory<*> = OkHttp
