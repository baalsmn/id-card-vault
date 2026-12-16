package vault.app

import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
    if (screen is Screen.Camera) {
        BackHandler { model.screen = Screen.Edit(model.editingId) }
        CameraScreen(model, screen.back)
        return
    }
    BackHandler(screen is Screen.Edit || screen is Screen.Settings) { model.message = ""; model.screen = Screen.Cards }
    Column(modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (model.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (model.message.isNotEmpty()) Text(model.message, color = MaterialTheme.colorScheme.tertiary)
        when (screen) {
            Screen.Setup -> Setup(model)
            Screen.Unlock -> Unlock(model, activity)
            is Screen.ShowRecovery -> Recovery(model, screen.key)
            Screen.Cards -> CardList(model)
            is Screen.Edit -> Editor(model, screen.id)
            Screen.Settings -> SettingsScreen(model, activity)
            is Screen.Camera -> Unit
        }
    }
}

@Composable
private fun SecretField(value: String, onChange: (String) -> Unit, label: String) {
    var visible by remember { mutableStateOf(false) }
    OutlinedTextField(
        value, onChange, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true,
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
        trailingIcon = { TextButton({ visible = !visible }) { Text(if (visible) "Hide" else "Show") } },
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
private fun RestoreSection(model: VaultModel) {
    var uri by remember { mutableStateOf<android.net.Uri?>(null) }
    var secret by remember { mutableStateOf("") }
    var useKey by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        model.pickerOpen = false
        uri = it
    }
    OutlinedButton({ model.pickerOpen = true; picker.launch(arrayOf("*/*")) }) { Text("Restore from backup") }
    val chosen = uri ?: return
    Text("Restoring replaces every card now on this phone.")
    SecretField(secret, { secret = it }, if (useKey) "Backup's recovery key" else "Backup's passphrase")
    TextButton({ useKey = !useKey; secret = "" }) { Text(if (useKey) "Use passphrase" else "Use recovery key") }
    Button({
        model.restore(chosen, if (useKey) Secret.Recovery(secret) else Secret.Passphrase(secret.toCharArray()))
    }, enabled = !model.busy && secret.isNotEmpty()) { Text("Restore") }
}

@Composable
private fun Setup(model: VaultModel) = Column(
    Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)
) {
    var a by remember { mutableStateOf("") }
    var b by remember { mutableStateOf("") }
    Text("Create your vault", style = MaterialTheme.typography.headlineSmall)
    Text("Use at least $MIN_PASSPHRASE characters; several random words work well. Nobody can reset it.")
    SecretField(a, { a = it }, "Passphrase")
    SecretField(b, { b = it }, "Repeat passphrase")
    PassphraseCheck(a, b)
    Button({ model.create(a.toCharArray()) }, enabled = !model.busy && a.length >= MIN_PASSPHRASE && a == b) {
        Text("Create")
    }
    HorizontalDivider()
    RestoreSection(model)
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
    Text("Unlock", style = MaterialTheme.typography.headlineSmall)
    SecretField(secret, { secret = it }, if (useKey) "Recovery key" else "Passphrase")
    Button({
        model.unlock(if (useKey) Secret.Recovery(secret) else Secret.Passphrase(secret.toCharArray()))
        secret = ""
    }, enabled = !model.busy && secret.isNotEmpty()) { Text("Unlock") }
    if (model.biometric.available && model.biometric.enabled()) {
        OutlinedButton({
            model.biometric.unlock(activity, { model.message = it }) { model.unlockWithKey(it) }
        }) { Text("Use fingerprint") }
    }
    TextButton({ useKey = !useKey; secret = "" }) { Text(if (useKey) "Use passphrase" else "Forgot passphrase?") }
}

@Composable
private fun ColumnScope.CardList(model: VaultModel) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button({ model.message = ""; model.edit(null) }) { Text("Add card") }
        OutlinedButton({ model.message = ""; model.screen = Screen.Settings }) { Text("Settings") }
        TextButton({ model.lock() }) { Text("Lock") }
    }
    if (model.cards.isEmpty()) Text("No cards yet.")
    LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(model.cards, key = { it.id }) { card ->
            ElevatedCard(Modifier.fillMaxWidth().clickable { model.message = ""; model.edit(card) }) {
                Column(Modifier.padding(16.dp)) {
                    Text(card.title, style = MaterialTheme.typography.titleMedium)
                    if (card.expiry.isNotEmpty()) Text("Expires ${card.expiry}")
                }
            }
        }
    }
}

@Composable
private fun Photo(bytes: ByteArray) {
    val bitmap = remember(bytes) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }
    if (bitmap != null) Image(bitmap, null, Modifier.fillMaxWidth().aspectRatio(CARD_RATIO))
}

@Composable
private fun Editor(model: VaultModel, id: String?) = Column(
    Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)
) {
    val d = model.draft
    var confirmDelete by remember { mutableStateOf(false) }
    d.front?.let { Photo(it) }
    OutlinedButton({ model.capture(id, false) }) { Text(if (d.front == null) "Photograph front" else "Retake front") }
    d.back?.let { Photo(it) }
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
    RestoreSection(model)

    if (model.biometric.available) OutlinedButton({
        if (bioOn) { model.biometric.disable(); bioOn = false }
        else model.biometric.enable(activity, model.dataKey()) { model.message = it; bioOn = model.biometric.enabled() }
    }) { Text(if (bioOn) "Turn off fingerprint unlock" else "Turn on fingerprint unlock") }

    HorizontalDivider()
    Text("Change passphrase", style = MaterialTheme.typography.titleMedium)
    SecretField(current, { current = it }, "Current")
    SecretField(next, { next = it }, "New (at least $MIN_PASSPHRASE characters)")
    SecretField(repeat, { repeat = it }, "Repeat new")
    if (next.isNotEmpty() || repeat.isNotEmpty()) PassphraseCheck(next, repeat)
    Button({
        model.changePassphrase(current.toCharArray(), next.toCharArray())
        current = ""; next = ""; repeat = ""
    }, enabled = !model.busy && next.length >= MIN_PASSPHRASE && next == repeat) { Text("Change") }
    OutlinedButton({
        model.newRecoveryKey(current.toCharArray())
        current = ""
    }, enabled = !model.busy && current.isNotEmpty()) { Text("New recovery key (needs current passphrase)") }
    TextButton({ model.message = ""; model.screen = Screen.Cards }) { Text("Back") }
}
