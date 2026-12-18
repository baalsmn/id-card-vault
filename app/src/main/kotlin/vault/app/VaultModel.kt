package vault.app

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import vault.*

sealed class Screen {
    object Start : Screen()
    object Restore : Screen()
    object Setup : Screen()
    object Unlock : Screen()
    class ShowRecovery(val key: String) : Screen()
    object Cards : Screen()
    class Edit(val id: String?) : Screen()
    class Camera(val back: Boolean) : Screen()
    class Crop(val back: Boolean) : Screen()
    class Viewer(val id: String?, val back: Boolean) : Screen()
    object Settings : Screen()
}

/** Unsaved card being edited. Lives only in memory. */
class Draft(card: Card? = null) {
    var title by mutableStateOf(card?.title.orEmpty())
    var holder by mutableStateOf(card?.holder.orEmpty())
    var number by mutableStateOf(card?.number.orEmpty())
    var expiry by mutableStateOf(card?.expiry.orEmpty())
    var notes by mutableStateOf(card?.notes.orEmpty())
    var front by mutableStateOf(card?.front)
    var back by mutableStateOf(card?.back)
    var recognised by mutableStateOf("")
}

/** A photo waiting for the user to confirm or adjust the card outline. Memory only. */
class PendingCrop(val area: android.graphics.Bitmap, val corners: FloatArray)

class VaultModel(app: Application) : AndroidViewModel(app) {
    private val vault = Vault(app.filesDir)
    private var session: Vault.Session? = null
    private var job: Job? = null
    val biometric = BiometricStore(app)
    val look = ThemePrefs(app)

    var screen by mutableStateOf<Screen>(Screen.Start)
    var cards by mutableStateOf(listOf<Card>())
        private set
    var draft = Draft()
        private set
    var pendingCrop: PendingCrop? = null
    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf("")

    /** True while a system file picker is open, so that leaving the app for it does not lock the vault. */
    var pickerOpen = false

    private fun <T> work(error: String, block: () -> T, done: (T) -> Unit) {
        if (busy) return
        busy = true
        message = ""
        job = viewModelScope.launch {
            try {
                done(withContext(Dispatchers.Default) { block() })
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                message = error
            } finally {
                busy = false
            }
        }
    }

    private fun opened(s: Vault.Session, next: Screen = Screen.Cards) {
        session = s
        work("Could not read the cards", { s.cards() }) { cards = it; screen = next }
    }

    val hasVault get() = vault.exists()

    /** Makes a new, empty vault. Any vault already on this phone is erased first. */
    fun create(pass: CharArray) = work("Could not create the vault", {
        if (vault.exists()) { biometric.disable(); vault.erase() }
        vault.create(pass).also { pass.fill('\u0000') }
    }) {
        session = it.first
        screen = Screen.ShowRecovery(it.second)
    }

    fun unlock(secret: Secret) = work("Wrong passphrase or recovery key", {
        val s = vault.unlock(secret)
        s to s.cards()
    }) { (s, list) -> session = s; cards = list; screen = Screen.Cards }

    fun unlockWithKey(dek: ByteArray) = work("Could not unlock. Use your passphrase.", {
        val s = vault.unlockWithDataKey(dek)
        dek.fill(0)
        s to s.cards()
    }) { (s, list) -> session = s; cards = list; screen = Screen.Cards }

    fun dataKey() = session!!.dataKeyCopy()

    fun lock() {
        job?.cancel()
        session?.lock()
        session = null
        cards = emptyList()
        draft = Draft()
        pendingCrop = null
        busy = false
        message = ""
        pickerOpen = false
        screen = Screen.Start
    }

    fun edit(card: Card?) {
        draft = Draft(card)
        screen = Screen.Edit(card?.id)
    }

    var editingId: String? = null
        private set

    fun capture(id: String?, back: Boolean) {
        editingId = id
        message = ""
        screen = Screen.Camera(back)
    }

    fun save(id: String?) {
        val s = session ?: return
        val d = draft
        val front = d.front
        if (front == null || d.title.isBlank()) {
            message = "A title and a front photo are needed"
            return
        }
        val card = Card(id ?: java.util.UUID.randomUUID().toString(), d.title.trim(), d.holder.trim(),
            d.number.trim(), d.expiry.trim(), d.notes.trim(), front, d.back)
        work("Could not save", { s.save(card); s.cards() }) { cards = it; draft = Draft(); screen = Screen.Cards }
    }

    /** Moves a card while it is being dragged; the order is saved when the drag ends. */
    fun move(from: Int, to: Int) {
        cards = cards.toMutableList().apply { add(to, removeAt(from)) }
    }

    fun saveOrder() {
        val s = session ?: return
        val ids = cards.map { it.id }
        viewModelScope.launch(Dispatchers.Default) {
            try { s.saveOrder(ids) } catch (e: Exception) {
                withContext(Dispatchers.Main) { message = "Could not save the card order" }
            }
        }
    }

    fun delete(id: String) {
        val s = session ?: return
        work("Could not delete", { s.delete(id); s.cards() }) { cards = it; draft = Draft(); screen = Screen.Cards }
    }

    fun export(uri: Uri) {
        val s = session ?: return
        val resolver = getApplication<Application>().contentResolver
        work("Backup failed", { resolver.openOutputStream(uri, "wt")!!.use { s.export(it) } }) {
            message = "Encrypted backup saved"
        }
    }

    fun restore(uri: Uri, secret: Secret) {
        val resolver = getApplication<Application>().contentResolver
        work("Restore failed: wrong passphrase or damaged file", {
            val s = resolver.openInputStream(uri)!!.use { vault.restore(it, secret) }
            biometric.disable()
            s
        }) { s -> busy = false; opened(s) }
    }

    fun newRecoveryKey(current: CharArray) {
        val s = session ?: return
        work("Current passphrase is wrong", { s.newRecoveryKey(current) }) { screen = Screen.ShowRecovery(it) }
    }

    fun changePassphrase(current: CharArray, next: CharArray) {
        val s = session ?: return
        work("Current passphrase is wrong", { s.changePassphrase(current, next) }) {
            message = "Passphrase changed. Make a new backup."
        }
    }
}
