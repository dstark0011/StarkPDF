package com.starkpdf.viewer.sign

import android.graphics.Bitmap
import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

private val InkColor = Color(0xFF0D1B4C) // dark blue ink, reads as a real signature

/**
 * Draw-your-signature dialog. If a saved signature exists it is offered first,
 * so signing a second document is two taps.
 */
@Composable
fun SignatureDialog(
    saved: Bitmap?,
    onDismiss: () -> Unit,
    onUse: (bitmap: Bitmap, isNew: Boolean) -> Unit,
) {
    var drawing by remember { mutableStateOf(saved == null) }
    val strokes = remember { mutableListOf<MutableList<Offset>>() }
    var version by remember { mutableIntStateOf(0) } // bumps to redraw while drawing
    val strokePx = with(LocalDensity.current) { 3.dp.toPx() }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
        ) {
            Column(Modifier.padding(16.dp)) {
                Text(
                    if (drawing) "Draw your signature" else "Your signature",
                    style = MaterialTheme.typography.titleLarge,
                )
                Spacer(Modifier.height(12.dp))

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp)
                        .background(Color.White, RoundedCornerShape(8.dp))
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp)),
                ) {
                    if (!drawing && saved != null) {
                        Image(
                            saved.asImageBitmap(),
                            contentDescription = "Saved signature",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.padding(16.dp),
                        )
                    } else {
                        if (strokes.isEmpty()) {
                            Text("Sign here", color = Color(0xFFB0B0B0), style = MaterialTheme.typography.headlineSmall)
                        }
                        Canvas(
                            Modifier
                                .fillMaxWidth()
                                .height(220.dp)
                                .pointerInput(Unit) {
                                    awaitEachGesture {
                                        val down = awaitFirstDown()
                                        down.consume()
                                        val stroke = mutableListOf(down.position)
                                        strokes += stroke
                                        version++
                                        while (true) {
                                            val event = awaitPointerEvent()
                                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                            if (!change.pressed) break
                                            stroke += change.position
                                            change.consume()
                                            version++
                                        }
                                    }
                                },
                        ) {
                            if (version < 0) return@Canvas // reading version redraws on each new point
                            for (s in strokes) {
                                if (s.size == 1) {
                                    drawCircle(InkColor, strokePx / 2, s[0])
                                } else {
                                    drawPath(
                                        smoothPath(s),
                                        InkColor,
                                        style = Stroke(strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round),
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))
                Row(
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (drawing) {
                        TextButton(onClick = { strokes.clear(); version++ }, enabled = version >= 0 && strokes.isNotEmpty()) {
                            Text("Clear")
                        }
                    } else {
                        TextButton(onClick = { drawing = true }) { Text("Draw new") }
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = {
                            if (drawing) {
                                renderSignature(strokes, strokePx)?.let { onUse(it, true) }
                            } else if (saved != null) {
                                onUse(saved, false)
                            }
                        },
                        enabled = !drawing || (version >= 0 && strokes.isNotEmpty()),
                    ) { Text("Use") }
                }
            }
        }
    }
}

private fun smoothPath(points: List<Offset>): Path = Path().apply {
    moveTo(points[0].x, points[0].y)
    for (i in 1 until points.size) {
        val prev = points[i - 1]
        val cur = points[i]
        quadraticTo(prev.x, prev.y, (prev.x + cur.x) / 2, (prev.y + cur.y) / 2)
    }
    lineTo(points.last().x, points.last().y)
}

/** Crops the strokes to their bounds and renders them, upscaled, onto a transparent bitmap. */
private fun renderSignature(strokes: List<List<Offset>>, strokePx: Float): Bitmap? {
    val all = strokes.flatten()
    if (all.isEmpty()) return null
    val pad = strokePx * 2
    val left = all.minOf { it.x } - pad
    val top = all.minOf { it.y } - pad
    val right = all.maxOf { it.x } + pad
    val bottom = all.maxOf { it.y } + pad
    val w = max(1f, right - left)
    val h = max(1f, bottom - top)
    // Render at up to 2x for crisp output when the signature is enlarged on the page.
    val scale = min(2f, 1600f / max(w, h))
    val bitmap = Bitmap.createBitmap(ceil(w * scale).toInt(), ceil(h * scale).toInt(), Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bitmap)
    canvas.scale(scale, scale)
    canvas.translate(-left, -top)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.rgb(0x0D, 0x1B, 0x4C)
        style = Paint.Style.STROKE
        strokeWidth = strokePx
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    for (s in strokes) {
        if (s.size == 1) {
            paint.style = Paint.Style.FILL
            canvas.drawCircle(s[0].x, s[0].y, strokePx / 2, paint)
            paint.style = Paint.Style.STROKE
            continue
        }
        val path = android.graphics.Path().apply {
            moveTo(s[0].x, s[0].y)
            for (i in 1 until s.size) {
                val p = s[i - 1]
                val c = s[i]
                quadTo(p.x, p.y, (p.x + c.x) / 2, (p.y + c.y) / 2)
            }
            lineTo(s.last().x, s.last().y)
        }
        canvas.drawPath(path, paint)
    }
    return bitmap
}
