package com.aurapos.platform

import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning

/** Google's scanner screen: the app needs no camera permission of its own. */
@Composable
actual fun rememberCameraScanner(onCode: (String) -> Unit): (() -> Unit)? {
    val context = LocalContext.current
    val callback by rememberUpdatedState(onCode)
    return {
        GmsBarcodeScanning.getClient(context).startScan()
            .addOnSuccessListener { barcode -> barcode.rawValue?.let(callback) }
            .addOnFailureListener {
                Toast.makeText(context, "The camera scanner isn't ready. Check the internet connection and try again.", Toast.LENGTH_LONG).show()
            }
    }
}
