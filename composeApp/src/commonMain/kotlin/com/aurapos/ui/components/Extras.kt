package com.aurapos.ui.components

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.HorizontalDivider
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.aurapos.model.Barcodes
import com.aurapos.print.Align
import com.aurapos.print.ReceiptDoc
import com.aurapos.ui.theme.PosColors
import com.aurapos.util.startOfDay

/** Date ranges used by the history and report screens. */
enum class DateRange(val label: String, private val fromDaysAgo: Int?, private val toDaysAgo: Int?) {
    TODAY("Today", 0, null), YESTERDAY("Yesterday", 1, 0), WEEK("Last 7 days", 6, null),
    MONTH("Last 30 days", 29, null), YEAR("Last 12 months", 364, null);

    val from: Long get() = fromDaysAgo?.let { startOfDay(it) } ?: 0L
    val to: Long? get() = toDaysAgo?.let { startOfDay(it) }
}

/**
 * A text field for barcode scanners and typed codes. USB and Bluetooth scanners type the code and
 * press Enter, which calls [onSubmit].
 */
@Composable
fun ScanField(value: String, onValueChange: (String) -> Unit, label: String, onSubmit: () -> Unit, modifier: Modifier = Modifier) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        shape = RoundedCornerShape(12.dp),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onSubmit() }),
        modifier = modifier.typingField().onPreviewKeyEvent {
            if (it.key == Key.Enter || it.key == Key.NumPadEnter) {
                if (it.type == KeyEventType.KeyDown) onSubmit()
                true
            } else false
        },
        colors = OutlinedTextFieldDefaults.colors(unfocusedContainerColor = Color.White, focusedContainerColor = Color.White),
    )
}

/** A dropdown that looks like a button. */
@Composable
fun <T> SelectButton(label: String, options: List<T>, optionLabel: (T) -> String, onSelect: (T) -> Unit, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedButton(onClick = { open = true }, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
            Text(label, maxLines = 1)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { o -> DropdownMenuItem(text = { Text(optionLabel(o)) }, onClick = { open = false; onSelect(o) }) }
        }
    }
}

@Composable
fun LabelValue(label: String, value: String, bold: Boolean = false, color: Color? = null) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(label, Modifier.weight(1f), color = if (bold) PosColors.Ink else PosColors.Muted)
        Text(value, color = color ?: PosColors.Ink, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal)
    }
}

@Composable
fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(bottom = 6.dp))
}

/** "label      value", as produced by twoColumns(). */
private val TWO_COLUMNS = Regex("^(.*?\\S)\\s{2,}(\\S.*)$")

/** Shows a receipt, credit note or job slip before it prints. */
@Composable
fun ReceiptPreviewDialog(doc: ReceiptDoc, onPrint: () -> Unit, onDismiss: () -> Unit, actions: @Composable () -> Unit = {}) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(16.dp), color = Color.White, modifier = Modifier.widthIn(max = 440.dp)) {
            Column(Modifier.padding(18.dp)) {
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    doc.lines.forEach { line ->
                        val align = when (line.align) { Align.LEFT -> TextAlign.Start; Align.CENTER -> TextAlign.Center; Align.RIGHT -> TextAlign.End }
                        if (line.barcode && Barcodes.clean(line.text).isNotEmpty()) {
                            BarcodeImage(Barcodes.clean(line.text), Modifier.fillMaxWidth().height(44.dp).padding(horizontal = 24.dp, vertical = 4.dp))
                            Text(line.text, Modifier.fillMaxWidth(), textAlign = TextAlign.Center, fontSize = 11.sp)
                        } else if (line.text.isNotEmpty() && line.text.all { it == '-' || it == '=' }) {
                            HorizontalDivider(Modifier.padding(vertical = 5.dp), color = Color.LightGray)
                        } else {
                            // The web has no monospace font, so space-padded columns are laid out as two texts.
                            val columns = if (line.align == Align.LEFT) TWO_COLUMNS.matchEntire(line.text) else null
                            val size = if (line.large) 17.sp else 12.sp
                            val weight = if (line.bold) FontWeight.Bold else FontWeight.Normal
                            if (columns != null) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(columns.groupValues[1], Modifier.weight(1f), fontSize = size, fontWeight = weight)
                                    Text(columns.groupValues[2], fontSize = size, fontWeight = weight)
                                }
                            } else {
                                Text(line.text, Modifier.fillMaxWidth(), textAlign = align, fontSize = size, fontWeight = weight)
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    actions()
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onDismiss) { Text("Close") }
                    PrimaryButton("Print", onPrint)
                }
            }
        }
    }
}

@Composable
fun BarcodeImage(code: String, modifier: Modifier = Modifier) {
    val widths = remember(code) { Barcodes.code128Widths(code) }
    Canvas(modifier) {
        val unit = size.width / widths.sum()
        var x = 0f
        widths.forEachIndexed { i, w ->
            if (i % 2 == 0) drawRect(Color.Black, Offset(x, 0f), Size(w * unit, size.height))
            x += w * unit
        }
    }
}
