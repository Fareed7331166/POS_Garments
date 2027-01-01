package com.aurapos.platform

import androidx.compose.runtime.Composable

/**
 * Returns a function that opens the camera and reports one barcode, or null where camera scanning
 * isn't available (everywhere except Android).
 */
@Composable
expect fun rememberCameraScanner(onCode: (String) -> Unit): (() -> Unit)?
