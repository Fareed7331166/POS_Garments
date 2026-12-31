package com.aurapos.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.browser.document
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import org.w3c.dom.CanvasRenderingContext2D
import org.w3c.dom.HTMLCanvasElement
import org.w3c.dom.HTMLImageElement
import org.w3c.dom.HTMLInputElement
import org.w3c.files.FileReader
import org.w3c.files.get

@Composable
actual fun rememberImagePicker(onResult: (ByteArray?) -> Unit): () -> Unit {
    val callback by rememberUpdatedState(onResult)
    return remember {
        {
            val input = document.createElement("input") as HTMLInputElement
            input.type = "file"
            input.accept = "image/png,image/jpeg,image/webp"
            input.onchange = {
                val file = input.files?.get(0)
                if (file == null) {
                    callback(null)
                } else {
                    val reader = FileReader()
                    reader.onload = { thumbnail(reader.result as String, callback) }
                    reader.onerror = { callback(null) }
                    reader.readAsDataURL(file)
                }
            }
            input.click()
        }
    }
}

/** Draws the chosen picture onto a small canvas and returns it as JPEG bytes. */
@OptIn(ExperimentalEncodingApi::class)
private fun thumbnail(source: String, onResult: (ByteArray?) -> Unit) {
    val image = document.createElement("img") as HTMLImageElement
    image.onload = {
        val scale = minOf(1.0, PHOTO_MAX_SIDE.toDouble() / maxOf(image.width, image.height))
        val canvas = document.createElement("canvas") as HTMLCanvasElement
        canvas.width = (image.width * scale).toInt().coerceAtLeast(1)
        canvas.height = (image.height * scale).toInt().coerceAtLeast(1)
        val context = canvas.getContext("2d") as CanvasRenderingContext2D
        context.drawImage(image, 0.0, 0.0, canvas.width.toDouble(), canvas.height.toDouble())
        onResult(Base64.decode(canvas.toDataURL("image/jpeg", 0.75).substringAfter(",")))
    }
    image.onerror = { _, _, _, _, _ -> onResult(null) }
    image.src = source
}
