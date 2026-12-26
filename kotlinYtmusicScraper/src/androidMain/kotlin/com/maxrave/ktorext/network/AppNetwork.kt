/*
 * SPDX-License-Identifier: GPL-3.0-only
 * Minimal Android-only shim for Audioaura's integration of SimpMusic's kotlinYtmusicScraper.
 */
package com.maxrave.ktorext.network

import okhttp3.OkHttpClient

fun OkHttpClient.Builder.applyAppNetwork(): OkHttpClient.Builder = this
