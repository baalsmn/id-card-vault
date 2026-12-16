package vault.app

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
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
import vault.OcrParser
import java.io.ByteArrayOutputStream
import kotlin.math.min
import kotlin.math.roundToInt

const val CARD_RATIO = 1.586f // ID-1 card format
private const val FRAME_WIDTH = 0.92f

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
                        val card = image.use { crop(it, viewRatio) }
                        accept(model, card, back)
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

/** Rotate upright, then cut out the area that was inside the on-screen frame. */
private fun crop(image: ImageProxy, viewRatio: Float): Bitmap {
    val full = image.toBitmap()
    val r = image.cropRect
    val turn = Matrix().apply { postRotate(image.imageInfo.rotationDegrees.toFloat()) }
    val upright = Bitmap.createBitmap(full, r.left, r.top, r.width(), r.height(), turn, true)

    // The visible part of the photo has the same shape as the preview.
    val visibleW = min(upright.width.toFloat(), upright.height * viewRatio)
    val w = (visibleW * FRAME_WIDTH).roundToInt()
    val h = (w / CARD_RATIO).roundToInt().coerceAtMost(upright.height)
    val cut = Bitmap.createBitmap(upright, (upright.width - w) / 2, (upright.height - h) / 2, w, h)
    return if (w > 1600) Bitmap.createScaledBitmap(cut, 1600, (1600 / CARD_RATIO).roundToInt(), true) else cut
}

private fun accept(model: VaultModel, card: Bitmap, back: Boolean) {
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
