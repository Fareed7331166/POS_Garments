package com.aurapos.platform

import androidx.compose.runtime.Composable

/** Longest side of a saved product photo. Photos live inside the Firestore product record, so they stay small. */
const val PHOTO_MAX_SIDE = 400

/**
 * Returns a function that opens the platform photo picker. [onResult] gets a JPEG thumbnail
 * (at most [PHOTO_MAX_SIDE] pixels), or null if the user cancels or the file can't be read.
 */
@Composable
expect fun rememberImagePicker(onResult: (ByteArray?) -> Unit): () -> Unit
