package vault.app

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import vault.CardEdges
import vault.OcrParser
import java.io.ByteArrayOutputStream
import kotlin.math.min
import kotlin.math.roundToInt

const val CARD_RATIO = 1.586f // ID-1 card format
private const val FRAME_WIDTH = 0.84f
private const val MARGIN = 0.08f

/** The photo stays in memory: it is never written to disk or the gallery unencrypted. */
@Composable
fun CameraScreen(model: VaultModel, back: Boolean) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var granted by remember {
        mutableStateOf(context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        model.pickerOpen = false
        granted = it
    }
    LaunchedEffect(Unit) { if (!granted) { model.pickerOpen = true; ask.launch(Manifest.permission.CAMERA) } }
    if (!granted) {
        Text("Camera permission is needed to photograph cards.", Modifier.safeDrawingPadding().padding(20.dp))
        return
    }
    val controller = remember {
        LifecycleCameraController(context).apply { setEnabledUseCases(androidx.camera.view.CameraController.IMAGE_CAPTURE) }
    }
    DisposableEffect(owner) {
        controller.bindToLifecycle(owner)
        onDispose { controller.unbind() }
    }
    var taking by remember { mutableStateOf(false) }
    var viewRatio by remember { mutableStateOf(0.5f) }

    Box(Modifier.fillMaxSize()) {
        AndroidView({ PreviewView(it).apply { this.controller = controller } }, Modifier.fillMaxSize())
        Canvas(Modifier.fillMaxSize()) {
            viewRatio = size.width / size.height
            val w = size.width * FRAME_WIDTH
            val h = w / CARD_RATIO
            drawRect(Color.White, Offset((size.width - w) / 2, (size.height - h) / 2), Size(w, h), style = Stroke(3.dp.toPx()))
        }
        Button(
            onClick = {
                taking = true
                controller.takePicture(ContextCompat.getMainExecutor(context), object : ImageCapture.OnImageCapturedCallback() {
                    override fun onCaptureSuccess(image: ImageProxy) {
                        val area = image.use { frameArea(it, viewRatio) }
                        model.pendingCrop = PendingCrop(area, suggestCorners(area))
                        model.screen = Screen.Crop(back)
                    }

                    override fun onError(e: ImageCaptureException) {
                        taking = false
                        model.message = "Could not take the photo"
                    }
                })
            },
            enabled = !taking,
            modifier = Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(24.dp),
        ) { Text("Fit the card in the frame and tap") }
    }
}

/** Rotate upright and cut out the frame plus a margin, so the outline can be moved a little beyond the frame. */
private fun frameArea(image: ImageProxy, viewRatio: Float): Bitmap {
    val full = image.toBitmap()
    val r = image.cropRect
    val turn = Matrix().apply { postRotate(image.imageInfo.rotationDegrees.toFloat()) }
    val upright = Bitmap.createBitmap(full, r.left, r.top, r.width(), r.height(), turn, true)

    // The visible part of the photo has the same shape as the preview.
    val visibleW = min(upright.width.toFloat(), upright.height * viewRatio)
    val frameW = visibleW * FRAME_WIDTH
    val frameH = frameW / CARD_RATIO
    val mw = (frameW * (1 + 2 * MARGIN)).roundToInt().coerceAtMost(upright.width)
    val mh = (frameH + frameW * 2 * MARGIN).roundToInt().coerceAtMost(upright.height)
    val area = Bitmap.createBitmap(upright, (upright.width - mw) / 2, (upright.height - mh) / 2, mw, mh)
    // Keep the working copy a sensible size: the saved card is at most 1600 pixels wide anyway.
    return if (area.width > 2000) Bitmap.createScaledBitmap(area, 2000, (area.height * 2000f / area.width).roundToInt(), true) else area
}

/** Suggested card outline: the detected card edges, or the on-screen frame. Corners clockwise from top left. */
fun suggestCorners(area: Bitmap): FloatArray {
    val r = findEdges(area)?.let { RectF(it) } ?: run {
        val frameW = area.width / (1 + 2 * MARGIN)
        val frameH = frameW / CARD_RATIO
        RectF((area.width - frameW) / 2, (area.height - frameH) / 2, (area.width + frameW) / 2, (area.height + frameH) / 2)
    }
    return floatArrayOf(r.left, r.top, r.right, r.top, r.right, r.bottom, r.left, r.bottom)
}

/** Cuts out the four-cornered outline and straightens it into a flat card picture. */
fun straighten(area: Bitmap, corners: FloatArray): Bitmap {
    val w = 1600
    val h = (w / CARD_RATIO).roundToInt()
    val m = Matrix()
    m.setPolyToPoly(corners, 0, floatArrayOf(0f, 0f, w.toFloat(), 0f, w.toFloat(), h.toFloat(), 0f, h.toFloat()), 0, 4)
    val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    AndroidCanvas(out).drawBitmap(area, m, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
    return out
}

private fun findEdges(area: Bitmap): Rect? {
    val scale = 400f / area.width
    val w = 400
    val h = (area.height * scale).roundToInt().coerceAtLeast(1)
    val small = Bitmap.createScaledBitmap(area, w, h, true)
    val px = IntArray(w * h).also { small.getPixels(it, 0, w, 0, 0, w, h) }
    val gray = IntArray(px.size) { (((px[it] shr 16) and 255) * 3 + ((px[it] shr 8) and 255) * 6 + (px[it] and 255)) / 10 }
    val e = CardEdges.find(gray, w, h, CARD_RATIO) ?: return null
    fun up(v: Int, max: Int) = (v / scale).roundToInt().coerceIn(0, max)
    val rect = Rect(up(e[0], area.width), up(e[1], area.height), up(e[2], area.width), up(e[3], area.height))
    return rect.takeIf { it.width() > 50 && it.height() > 30 }
}

fun accept(model: VaultModel, card: Bitmap, back: Boolean) {
    val jpeg = ByteArrayOutputStream().also { card.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
    val draft = model.draft
    if (back) draft.back = jpeg else draft.front = jpeg
    model.screen = Screen.Edit(model.editingId)

    val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    recognizer.process(InputImage.fromBitmap(card, 0))
        .addOnSuccessListener { result ->
            if (model.draft !== draft) return@addOnSuccessListener // locked or moved on
            val guess = OcrParser.parse(result.text)
            if (draft.number.isEmpty()) draft.number = guess.number
            if (draft.expiry.isEmpty()) draft.expiry = guess.expiry
            draft.recognised = listOf(draft.recognised, result.text).filter { it.isNotBlank() }.joinToString("\n")
        }
        .addOnCompleteListener { recognizer.close() }
}
