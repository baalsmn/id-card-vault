package vault.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp

/** Shows the suggested card outline on the photo; each corner can be dragged before the card is cut out. */
@Composable
fun CropScreen(model: VaultModel, pending: PendingCrop, back: Boolean, modifier: Modifier) {
    val area = pending.area
    val image = remember(area) { area.asImageBitmap() }
    // Corners in photo pixels, clockwise from top left.
    val corners = remember(pending) { mutableStateListOf(*pending.corners.toTypedArray()) }
    var shown by remember { mutableStateOf(IntSize.Zero) }
    var active by remember { mutableIntStateOf(-1) }
    val grab = with(LocalDensity.current) { 40.dp.toPx() }
    val accent = MaterialTheme.colorScheme.primary

    Column(
        modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Adjust the outline", style = MaterialTheme.typography.headlineSmall)
        Text("Drag the corners onto the corners of the card.", textAlign = TextAlign.Center)
        Box(Modifier.fillMaxWidth().aspectRatio(area.width.toFloat() / area.height).onSizeChanged { shown = it }) {
            Image(image, null, Modifier.fillMaxSize())
            Canvas(
                Modifier.fillMaxSize().pointerInput(area) {
                    detectDragGestures(
                        onDragStart = { at ->
                            val s = size.width.toFloat() / area.width
                            active = (0 until 4).minByOrNull { i ->
                                (Offset(corners[2 * i] * s, corners[2 * i + 1] * s) - at).getDistance()
                            }?.takeIf { i -> (Offset(corners[2 * i] * s, corners[2 * i + 1] * s) - at).getDistance() < grab * 1.5f } ?: -1
                        },
                        onDragEnd = { active = -1 },
                        onDragCancel = { active = -1 },
                    ) { change, drag ->
                        if (active < 0) return@detectDragGestures
                        change.consume()
                        val s = size.width.toFloat() / area.width
                        corners[2 * active] = (corners[2 * active] + drag.x / s).coerceIn(0f, area.width.toFloat())
                        corners[2 * active + 1] = (corners[2 * active + 1] + drag.y / s).coerceIn(0f, area.height.toFloat())
                    }
                },
            ) {
                if (shown.width == 0) return@Canvas
                val s = size.width / area.width
                val pts = List(4) { Offset(corners[2 * it] * s, corners[2 * it + 1] * s) }
                val outline = Path().apply { moveTo(pts[0].x, pts[0].y); pts.drop(1).forEach { lineTo(it.x, it.y) }; close() }
                // Dim everything outside the outline.
                val shade = Path().apply {
                    fillType = PathFillType.EvenOdd
                    addRect(androidx.compose.ui.geometry.Rect(0f, 0f, size.width, size.height))
                    addPath(outline)
                }
                drawPath(shade, Color.Black.copy(alpha = 0.5f))
                drawPath(outline, accent, style = Stroke(3.dp.toPx()))
                pts.forEachIndexed { i, p ->
                    drawCircle(Color.White, (if (i == active) 16 else 12).dp.toPx(), p)
                    drawCircle(accent, (if (i == active) 12 else 8).dp.toPx(), p)
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ model.pendingCrop = null; model.screen = Screen.Camera(back) }) { Text("Retake") }
            OutlinedButton({ pending.corners.forEachIndexed { i, v -> corners[i] = v } }) { Text("Reset") }
            Button({
                val card = straighten(area, corners.toFloatArray())
                model.pendingCrop = null
                accept(model, card, back)
            }) { Text("Use") }
        }
    }
}
