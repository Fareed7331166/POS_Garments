package com.aurapos.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.browser.document
import org.khronos.webgl.ArrayBuffer
import org.khronos.webgl.Int8Array
import org.w3c.dom.HTMLInputElement
import org.w3c.files.FileReader
import org.w3c.files.get

@Composable
actual fun rememberFilePicker(onResult: (ByteArray?) -> Unit): () -> Unit {
    val callback by rememberUpdatedState(onResult)
    return remember {
        {
            val input = document.createElement("input") as HTMLInputElement
            input.type = "file"
            input.accept = ".xlsx,.csv"
            input.onchange = {
                val file = input.files?.get(0)
                if (file == null) callback(null)
                else {
                    val reader = FileReader()
                    // On Kotlin/JS a ByteArray is an Int8Array at runtime.
                    reader.onload = { callback(Int8Array(reader.result as ArrayBuffer).unsafeCast<ByteArray>()) }
                    reader.onerror = { callback(null) }
                    reader.readAsArrayBuffer(file)
                }
            }
            input.click()
        }
    }
}
