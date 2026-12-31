package com.aurapos.ui.components

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import com.aurapos.util.nowMillis

/** Lets text fields inside a [ScannerArea] say that they are in use, so scans go into them instead. */
private val LocalTyping = staticCompositionLocalOf<(Boolean) -> Unit> { {} }

/** Put this on every text field inside a [ScannerArea]. */
@Composable
fun Modifier.typingField(): Modifier {
    val report = LocalTyping.current
    return onFocusChanged { report(it.isFocused) }
}

/**
 * Receives a USB or Bluetooth barcode scanner (which types like a keyboard and presses Enter) while
 * no text field has the cursor, even if a button was the last thing tapped. Not being a text field, it never opens the on-screen keyboard.
 * When a text field is focused the scan goes into that field as usual.
 *
 * [refocus] is a value that changes when the screen should take scans again, for example after a
 * dialog closes. [enabled] is false while a dialog is open.
 */
@Composable
fun ScannerArea(
    onScan: (String) -> Unit,
    refocus: Any?,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val focus = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    var typing by remember { mutableStateOf(false) }
    val buffer = remember { StringBuilder() }
    var lastKey by remember { mutableStateOf(0L) }

    LaunchedEffect(refocus, enabled) { if (enabled) focus.requestFocus() }

    Box(
        modifier
            .focusRequester(focus)
            .onFocusChanged { focused = it.hasFocus }
            .onPreviewKeyEvent { event ->
                if (!focused || typing || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val now = nowMillis()
                // A scanner sends a whole code in milliseconds; drop anything left from stray key presses.
                if (now - lastKey > 1000) buffer.clear()
                lastKey = now
                if (event.key == Key.Enter || event.key == Key.NumPadEnter) {
                    val code = buffer.toString().trim()
                    buffer.clear()
                    if (code.isNotEmpty()) onScan(code)
                    code.isNotEmpty()
                } else {
                    val char = event.utf16CodePoint
                    if (char in 32..126) buffer.append(char.toChar())
                    char in 32..126
                }
            }
            .focusable(),
    ) {
        CompositionLocalProvider(LocalTyping provides { typing = it }) { content() }
    }
}
