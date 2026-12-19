package com.starkpdf.viewer.sign

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * Full-screen overlay that lets the user drag the signature into place and resize it
 * with the corner handle. Touches outside the signature fall through to the page
 * underneath, so the document can still be scrolled and zoomed while placing.
 * [onPlace] receives the signature's rectangle in this overlay's pixel coordinates.
 */
@Composable
fun SignaturePlacer(
    signature: ImageBitmap,
    onCancel: () -> Unit,
    onPlace: (Rect) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val aspect = signature.height.toFloat() / signature.width.coerceAtLeast(1)
    val minWidth = with(density) { 56.dp.toPx() }
    val handle = with(density) { 28.dp.toPx() }

    BoxWithConstraints(modifier.fillMaxSize()) {
        val vw = constraints.maxWidth.toFloat()
        val vh = constraints.maxHeight.toFloat()
        var width by remember { mutableFloatStateOf(vw * 0.45f) }
        var position by remember { mutableStateOf(Offset(vw / 2 - vw * 0.225f, vh / 2 - vw * 0.225f * aspect)) }
        val height = width * aspect

        fun clampPosition(p: Offset) = Offset(
            p.x.coerceIn(0f, (vw - width).coerceAtLeast(0f)),
            p.y.coerceIn(0f, (vh - width * aspect).coerceAtLeast(0f)),
        )

        // The signature
        Box(
            Modifier
                .offset { IntOffset(position.x.roundToInt(), position.y.roundToInt()) }
                .size(with(density) { width.toDp() }, with(density) { height.toDp() })
                .background(Color(0x1A2962FF))
                .border(1.5.dp, MaterialTheme.colorScheme.primary)
                .pointerInput(vw, vh) {
                    detectDragGestures { change, drag ->
                        change.consume()
                        position = clampPosition(position + drag)
                    }
                }
        ) {
            Image(signature, contentDescription = "Signature", contentScale = ContentScale.FillBounds, modifier = Modifier.fillMaxSize())
        }

        // Resize handle (bottom-right corner)
        Box(
            Modifier
                .offset {
                    IntOffset(
                        (position.x + width - handle / 2).roundToInt(),
                        (position.y + height - handle / 2).roundToInt(),
                    )
                }
                .size(28.dp)
                .background(MaterialTheme.colorScheme.primary, CircleShape)
                .border(2.dp, Color.White, CircleShape)
                .pointerInput(vw, vh) {
                    detectDragGestures { change, drag ->
                        change.consume()
                        val maxWidth = vw - position.x
                        width = (width + drag.x).coerceIn(minWidth, maxWidth.coerceAtLeast(minWidth))
                    }
                }
        )

        Surface(
            color = MaterialTheme.colorScheme.surface,
            shadowElevation = 8.dp,
            shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth(),
        ) {
            Column(
                Modifier
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Text(
                    "Drag the signature into place. Pull the corner dot to resize. You can still scroll and zoom the page.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    horizontalArrangement = Arrangement.End,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                ) {
                    TextButton(onClick = onCancel) { Text("Cancel") }
                    Button(onClick = { onPlace(Rect(position, Size(width, height))) }) { Text("Place here") }
                }
            }
        }
    }
}
