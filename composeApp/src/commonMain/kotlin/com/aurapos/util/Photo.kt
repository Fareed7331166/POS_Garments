package com.aurapos.util

import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/** Product photos are stored in the product record itself as a "data:" URL, so no file storage is needed. */
private const val PREFIX = "data:image/jpeg;base64,"

@OptIn(ExperimentalEncodingApi::class)
fun photoDataUrl(jpeg: ByteArray): String = PREFIX + Base64.encode(jpeg)

/** The bytes of a "data:" URL, or null for an ordinary web address. */
@OptIn(ExperimentalEncodingApi::class)
fun photoBytes(url: String): ByteArray? =
    if (url.startsWith("data:")) runCatching { Base64.decode(url.substringAfter(",")) }.getOrNull() else null
