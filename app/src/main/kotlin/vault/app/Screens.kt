package vault.app

import android.graphics.BitmapFactory
import android.content.pm.ActivityInfo
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.ui.graphics.graphicsLayer
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyGridState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import vault.Secret

private const val MIN_PASSPHRASE = 12

@Composable
fun App(model: VaultModel, activity: FragmentActivity, modifier: Modifier) {
    val screen = model.screen
    // Messages pop up over every screen, so they can't be missed.
    if (model.message.isNotEmpty()) AlertDialog(
        onDismissRequest = { model.message = "" },
        text = { Text(model.message, style = MaterialTheme.typography.bodyLarge) },
        confirmButton = { TextButton({ model.message = "" }) { Text("OK") } },
    )
    if (screen is Screen.Camera) {
        BackHandler { model.screen = Screen.Edit(model.editingId) }
        CameraScreen(model, screen.back)
        return
    }
    if (screen is Screen.Crop) {
        val pending = model.pendingCrop
        if (pending == null) { LaunchedEffect(Unit) { model.screen = Screen.Edit(model.editingId) }; return }
        BackHandler { model.pendingCrop = null; model.screen = Screen.Camera(screen.back) }
        CropScreen(model, pending, screen.back, modifier)
        return
    }
    if (screen is Screen.Viewer) {
        CardViewer(model, screen.id, screen.back, activity)
        return
    }
    BackHandler(screen is Screen.Edit || screen is Screen.Settings) { model.message = ""; model.screen = Screen.Cards }
    BackHandler(screen is Screen.Setup || screen is Screen.Unlock || screen is Screen.Restore) {
        model.message = ""; model.screen = Screen.Start
    }
    val centered = screen is Screen.Start || screen is Screen.Unlock || screen is Screen.Setup || screen is Screen.Restore
    Column(
        modifier.fillMaxSize().padding(20.dp),
        verticalArrangement = if (centered) Arrangement.spacedBy(12.dp, Alignment.CenterVertically) else Arrangement.spacedBy(12.dp),
        horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start,
    ) {
        if (model.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        when (screen) {
            Screen.Start -> Start(model)
            Screen.Restore -> RestoreScreen(model)
            Screen.Setup -> Setup(model)
            Screen.Unlock -> Unlock(model, activity)
            is Screen.ShowRecovery -> Recovery(model, screen.key)
            Screen.Cards -> CardList(model)
            is Screen.Edit -> Editor(model, screen.id)
            Screen.Settings -> SettingsScreen(model, activity)
            is Screen.Camera, is Screen.Viewer, is Screen.Crop -> Unit
        }
    }
}

@Composable
private fun SecretField(
    value: String, onChange: (String) -> Unit, label: String,
    autofill: ContentType? = null, focus: FocusRequester? = null,
) {
    var visible by remember { mutableStateOf(false) }
    var mod = Modifier.fillMaxWidth()
    // Lets password managers such as 1Password fill in or save the passphrase.
    if (autofill != null) mod = mod.semantics { contentType = autofill }
    if (focus != null) mod = mod.focusRequester(focus)
    OutlinedTextField(
        value, onChange, mod, label = { Text(label) }, singleLine = true,
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
        trailingIcon = {
            IconButton({ visible = !visible }) {
                Icon(
                    painterResource(if (visible) R.drawable.ic_visibility_off else R.drawable.ic_visibility),
                    if (visible) "Hide" else "Show",
                )
            }
        },
    )
}

/** Says live why a new passphrase can't be used yet, so the button is never grey without a reason. */
@Composable
private fun PassphraseCheck(first: String, repeat: String) {
    val (text, ok) = when {
        first.length < MIN_PASSPHRASE -> "${first.length} of $MIN_PASSPHRASE characters, ${MIN_PASSPHRASE - first.length} more needed" to false
        repeat.isEmpty() -> "Long enough. Now repeat it." to false
        first != repeat -> "The two passphrases don't match yet" to false
        else -> "✓ Passphrases match" to true
    }
    Text(text, color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
}

/** Asks for a file, then for the passphrase or recovery key that opens it. */
@Composable
private fun RestoreScreen(model: VaultModel) {
    var uri by remember { mutableStateOf<android.net.Uri?>(null) }
    var secret by remember { mutableStateOf("") }
    var useKey by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        model.pickerOpen = false
        uri = it
    }
    Text("Open vault backup", style = MaterialTheme.typography.headlineSmall)
    if (model.hasVault) Text("Opening a backup replaces every card now on this phone.", textAlign = TextAlign.Center)
    OutlinedButton({ model.pickerOpen = true; picker.launch(arrayOf("*/*")) }) {
        Text(if (uri == null) "Choose backup file" else "Choose a different file")
    }
    val chosen = uri ?: return BackToStart(model)
    SecretField(secret, { secret = it }, if (useKey) "Backup's recovery key" else "Backup's passphrase",
        if (useKey) null else ContentType.Password)
    TextButton({ useKey = !useKey; secret = "" }) { Text(if (useKey) "Use passphrase" else "Use recovery key") }
    Button({
        model.restore(chosen, if (useKey) Secret.Recovery(secret) else Secret.Passphrase(secret.toCharArray()))
    }, enabled = !model.busy && secret.isNotEmpty()) { Text("Open backup") }
    BackToStart(model)
}

@Composable
private fun BackToStart(model: VaultModel) = TextButton({ model.message = ""; model.screen = Screen.Start }) { Text("Back") }

@Composable
private fun Start(model: VaultModel) {
    Text("ID Vault", style = MaterialTheme.typography.displaySmall)
    Spacer(Modifier.height(24.dp))
    val wide = Modifier.fillMaxWidth(0.8f)
    if (model.hasVault) Button({ model.message = ""; model.screen = Screen.Unlock }, wide) { Text("Unlock your vault") }
    OutlinedButton({ model.message = ""; model.screen = Screen.Restore }, wide) { Text("Open vault backup") }
    OutlinedButton({ model.message = ""; model.screen = Screen.Setup }, wide) { Text("Create new vault") }
}

@Composable
private fun Setup(model: VaultModel) = Column(
    Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
) {
    var a by remember { mutableStateOf("") }
    var b by remember { mutableStateOf("") }
    Text("Create your vault", style = MaterialTheme.typography.headlineSmall)
    Text("Use at least $MIN_PASSPHRASE characters; several random words work well. Nobody can reset it.", textAlign = TextAlign.Center)
    if (model.hasVault) Text(
        "This phone already has a vault. Creating a new one erases it and all its cards.",
        color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center,
    )
    SecretField(a, { a = it }, "Passphrase", ContentType.NewPassword)
    SecretField(b, { b = it }, "Repeat passphrase", ContentType.NewPassword)
    PassphraseCheck(a, b)
    Button({ model.create(a.toCharArray()) }, enabled = !model.busy && a.length >= MIN_PASSPHRASE && a == b) {
        Text("Create")
    }
    BackToStart(model)
}

@Composable
private fun Recovery(model: VaultModel, key: String) {
    Text("Recovery key", style = MaterialTheme.typography.headlineSmall)
    Text("Write this down and keep it away from the phone. It opens the vault without the passphrase. It is shown only once; if you miss it, make a new one in Settings.")
    SelectionContainer { Text(key, style = MaterialTheme.typography.titleLarge) }
    Button({ model.screen = Screen.Cards }) { Text("I have written it down") }
}

@Composable
private fun Unlock(model: VaultModel, activity: FragmentActivity) {
    var secret by remember { mutableStateOf("") }
    var useKey by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val bio = model.biometric.available && model.biometric.enabled()
    val fingerprint = {
        model.message = ""
        model.biometric.unlock(activity, { msg ->
            if (msg.isNotEmpty()) model.message = msg
            // Closed the prompt or chose the passphrase: go straight to typing it.
            focus.requestFocus()
        }) { model.unlockWithKey(it) }
    }
    // Ask for the fingerprint as soon as the screen opens.
    LaunchedEffect(Unit) { if (bio) fingerprint() else focus.requestFocus() }
    Text("Unlock", style = MaterialTheme.typography.headlineSmall)
    SecretField(secret, { secret = it }, if (useKey) "Recovery key" else "Passphrase",
        if (useKey) null else ContentType.Password, focus)
    Button({
        model.unlock(if (useKey) Secret.Recovery(secret) else Secret.Passphrase(secret.toCharArray()))
        secret = ""
    }, enabled = !model.busy && secret.isNotEmpty()) { Text("Unlock") }
    if (bio) {
        IconButton(fingerprint, Modifier.size(72.dp)) {
            Icon(painterResource(R.drawable.ic_fingerprint), "Unlock with fingerprint", Modifier.size(56.dp),
                tint = MaterialTheme.colorScheme.primary)
        }
    }
    TextButton({ useKey = !useKey; secret = "" }) { Text(if (useKey) "Use passphrase" else "Forgot passphrase?") }
    BackToStart(model)
}

@Composable
private fun ColumnScope.CardList(model: VaultModel) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button({ model.message = ""; model.edit(null) }) { Text("Add card") }
        OutlinedButton({ model.message = ""; model.screen = Screen.Settings }) { Text("Settings") }
        TextButton({ model.lock() }) { Text("Lock") }
    }
    if (model.cards.isEmpty()) Text("No cards yet.")
    else if (model.cards.size > 1) Text("Hold and drag a card to move it", style = MaterialTheme.typography.bodySmall)
    val gridState = rememberLazyGridState()
    val reorder = rememberReorderableLazyGridState(gridState) { from, to -> model.move(from.index, to.index) }
    LazyVerticalGrid(
        GridCells.Fixed(2), Modifier.weight(1f), state = gridState,
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        items(model.cards, key = { it.id }) { card ->
            ReorderableItem(reorder, key = card.id) { dragging ->
            Column(
                Modifier
                    .graphicsLayer { if (dragging) { scaleX = 1.06f; scaleY = 1.06f; alpha = 0.9f } }
                    .longPressDraggableHandle(onDragStopped = { model.saveOrder() })
                    .clickable { model.message = ""; model.edit(card) },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Thumbnail(card.front)
                Text(card.title, style = MaterialTheme.typography.titleSmall, maxLines = 2,
                    overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp))
            }
            }
        }
    }
}

/** A small, memory-light copy of the card photo for the grid. */
@Composable
private fun Thumbnail(bytes: ByteArray) {
    val bitmap = remember(bytes) {
        val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)?.asImageBitmap()
    }
    val shape = RoundedCornerShape(8.dp)
    Box(Modifier.fillMaxWidth().aspectRatio(CARD_RATIO).clip(shape).background(MaterialTheme.colorScheme.surfaceVariant)) {
        if (bitmap != null) Image(bitmap, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}

@Composable
private fun Photo(bytes: ByteArray, onClick: () -> Unit) {
    val bitmap = remember(bytes) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }
    if (bitmap != null) Image(bitmap, "Open full screen",
        Modifier.fillMaxWidth().aspectRatio(CARD_RATIO).clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick))
}

/** The card photos full screen in landscape: swipe between front and back, X goes back to the details. */
@Composable
private fun CardViewer(model: VaultModel, id: String?, startBack: Boolean, activity: FragmentActivity) {
    val photos = listOfNotNull(model.draft.front, model.draft.back)
    val close = { model.screen = Screen.Edit(id) }
    BackHandler(onBack = close)
    DisposableEffect(Unit) {
        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        val bars = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            bars.show(WindowInsetsCompat.Type.systemBars())
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
    }
    if (photos.isEmpty()) { LaunchedEffect(Unit) { close() }; return }
    val pager = rememberPagerState(if (startBack && photos.size > 1) 1 else 0) { photos.size }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        HorizontalPager(pager, Modifier.fillMaxSize()) { page ->
            val bytes = photos[page]
            val bitmap = remember(bytes) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }
            if (bitmap != null) Image(bitmap, if (page == 0) "Front" else "Back",
                Modifier.fillMaxSize().padding(12.dp), contentScale = ContentScale.Fit)
        }
        if (photos.size > 1) Text(
            if (pager.currentPage == 0) "Front · swipe for back" else "Back · swipe for front",
            Modifier.align(Alignment.BottomCenter).padding(12.dp), color = Color.White.copy(alpha = 0.7f),
        )
        FilledTonalIconButton(close, Modifier.align(Alignment.TopEnd).padding(16.dp).size(48.dp)) {
            Text("✕", style = MaterialTheme.typography.titleLarge)
        }
    }
}

@Composable
private fun Editor(model: VaultModel, id: String?) = Column(
    Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)
) {
    val d = model.draft
    var confirmDelete by remember { mutableStateOf(false) }
    if (d.front != null || d.back != null) Text("Tap a photo to see it full screen", style = MaterialTheme.typography.bodySmall)
    d.front?.let { Photo(it) { model.screen = Screen.Viewer(id, false) } }
    OutlinedButton({ model.capture(id, false) }) { Text(if (d.front == null) "Photograph front" else "Retake front") }
    d.back?.let { Photo(it) { model.screen = Screen.Viewer(id, true) } }
    OutlinedButton({ model.capture(id, true) }) { Text(if (d.back == null) "Photograph back (optional)" else "Retake back") }

    Field("Title, e.g. Personal ID", d.title) { d.title = it }
    Field("Name", d.holder) { d.holder = it }
    Field("Document number", d.number) { d.number = it }
    Field("Expiry (YYYY-MM-DD)", d.expiry) { d.expiry = it }
    Field("Notes", d.notes) { d.notes = it }
    if (d.recognised.isNotEmpty()) {
        Text("Text read from the photo. Check the fields above against the card.")
        SelectionContainer { Text(d.recognised, style = MaterialTheme.typography.bodySmall) }
    }
    Button({ model.save(id) }, enabled = !model.busy) { Text("Save") }
    if (id != null) TextButton({ confirmDelete = true }) { Text("Delete card") }
    if (confirmDelete && id != null) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Delete this card?") },
        text = { Text("This cannot be undone.") },
        confirmButton = { TextButton({ confirmDelete = false; model.delete(id) }) { Text("Delete") } },
        dismissButton = { TextButton({ confirmDelete = false }) { Text("Cancel") } },
    )
}

@Composable
private fun Field(label: String, value: String, onChange: (String) -> Unit) = OutlinedTextField(
    value, onChange, Modifier.fillMaxWidth(), label = { Text(label) },
    // Keeps ID details out of the keyboard's learned words.
    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
)

@Composable
private fun SettingsScreen(model: VaultModel, activity: FragmentActivity) = Column(
    Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)
) {
    var current by remember { mutableStateOf("") }
    var next by remember { mutableStateOf("") }
    var repeat by remember { mutableStateOf("") }
    var bioOn by remember { mutableStateOf(model.biometric.enabled()) }
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) {
        model.pickerOpen = false
        if (it != null) model.export(it)
    }
    Button({
        model.pickerOpen = true
        saver.launch("idvault-${java.time.LocalDate.now()}.idvault")
    }, enabled = !model.busy) { Text("Save encrypted backup") }
    OutlinedButton({ model.lock(); model.screen = Screen.Restore }, enabled = !model.busy) { Text("Open vault backup") }

    if (model.biometric.available) OutlinedButton({
        if (bioOn) { model.biometric.disable(); bioOn = false }
        else model.biometric.enable(activity, model.dataKey()) { model.message = it; bioOn = model.biometric.enabled() }
    }) { Text(if (bioOn) "Turn off fingerprint unlock" else "Turn on fingerprint unlock") }

    HorizontalDivider()
    Text("Change passphrase", style = MaterialTheme.typography.titleMedium)
    SecretField(current, { current = it }, "Current", ContentType.Password)
    SecretField(next, { next = it }, "New (at least $MIN_PASSPHRASE characters)", ContentType.NewPassword)
    SecretField(repeat, { repeat = it }, "Repeat new", ContentType.NewPassword)
    if (next.isNotEmpty() || repeat.isNotEmpty()) PassphraseCheck(next, repeat)
    Button({
        model.changePassphrase(current.toCharArray(), next.toCharArray())
        current = ""; next = ""; repeat = ""
    }, enabled = !model.busy && next.length >= MIN_PASSPHRASE && next == repeat) { Text("Change") }
    OutlinedButton({
        model.newRecoveryKey(current.toCharArray())
        current = ""
    }, enabled = !model.busy && current.isNotEmpty()) { Text("New recovery key (needs current passphrase)") }
    HorizontalDivider()
    Text("Look", style = MaterialTheme.typography.titleMedium)
    Text("Background")
    Swatches(BACKGROUNDS.map { it.color to it.name }, model.look.background) { model.look.chooseBackground(it) }
    Text("Accent colour")
    Swatches(ACCENTS.map { it.color to it.name }, model.look.accent) { model.look.chooseAccent(it) }
    TextButton({ model.message = ""; model.screen = Screen.Cards }) { Text("Back") }
}

/** A row of colour circles; the chosen one has a ring and its name shows below. */
@Composable
private fun Swatches(colors: List<Pair<Color, String>>, chosen: Int, pick: (Int) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        colors.forEachIndexed { i, (c, name) ->
            val ring = if (i == chosen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
            Box(
                Modifier.size(44.dp).clip(CircleShape).border(if (i == chosen) 3.dp else 1.dp, ring, CircleShape)
                    .padding(4.dp).clip(CircleShape).background(c)
                    .clickable { pick(i) }.semantics { contentDescription = name },
            )
        }
    }
    Text(colors[chosen].second, style = MaterialTheme.typography.bodySmall)
}
