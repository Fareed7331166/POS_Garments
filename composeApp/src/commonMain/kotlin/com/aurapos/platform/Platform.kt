package com.aurapos.platform

import com.aurapos.print.StickerSize
import com.aurapos.print.Sticker
import com.aurapos.model.StoreSettings
import com.aurapos.print.ReceiptDoc

/** Saves or shares a generated file (Excel exports). Android/iOS: share sheet. Web: browser download. */
interface FileSaver {
    suspend fun save(fileName: String, bytes: ByteArray, mimeType: String)
}

/** Prints receipts. Android/iOS: ESC/POS over TCP (LAN printer, port 9100). Web: browser print dialog. */
interface ReceiptPrinter {
    suspend fun print(doc: ReceiptDoc, settings: StoreSettings)

    /** True when sticker-sized labels can be printed (through a printer driver). */
    val printsStickers: Boolean get() = false
    suspend fun printStickers(stickers: List<Sticker>, size: StickerSize): Unit = error("Print stickers from the web app.")
}

class PrinterNotConfiguredException : IllegalStateException("Add your printer's IP address in Settings to print.")
