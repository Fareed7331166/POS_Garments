package com.aurapos.platform

import androidx.compose.runtime.Composable

@Composable
actual fun rememberCameraScanner(onCode: (String) -> Unit): (() -> Unit)? = null
