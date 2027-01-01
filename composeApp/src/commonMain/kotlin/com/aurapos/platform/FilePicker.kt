package com.aurapos.platform

import androidx.compose.runtime.Composable

/** Returns a function that opens the file chooser. [onResult] gets the file's bytes, or null if cancelled. */
@Composable
expect fun rememberFilePicker(onResult: (ByteArray?) -> Unit): () -> Unit
