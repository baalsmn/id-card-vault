package vault

import java.time.DateTimeException
import java.time.LocalDate

data class Suggestion(val number: String, val expiry: String)

/** Best-effort guesses from recognised text. The user always reviews them. */
object OcrParser {
    private val dmy = Regex("""\b(\d{2})[ .\-/]{1,2}(\d{2})[ .\-/]{1,2}((?:19|20)\d{2})\b""")
    private val ymd = Regex("""\b((?:19|20)\d{2})[ .\-/]{1,2}(\d{2})[ .\-/]{1,2}(\d{2})\b""")
    // Hungarian ID card (123456AB) first, then any 6-12 character code with at least 5 digits.
    private val hungarianId = Regex("""\b\d{6} ?[A-Z]{2}\b""")
    private val generic = Regex("""\b(?=(?:[A-Z]*\d){5})[A-Z0-9]{6,12}\b""")

    fun parse(text: String): Suggestion {
        val dates = dmy.findAll(text).mapNotNull { date(it.groupValues[3], it.groupValues[2], it.groupValues[1]) } +
            ymd.findAll(text).mapNotNull { date(it.groupValues[1], it.groupValues[2], it.groupValues[3]) }
        val expiry = dates.maxOrNull()?.toString().orEmpty() // the latest date is normally the expiry
        val stripped = text.replace(dmy, " ").replace(ymd, " ")
        val number = (hungarianId.find(stripped) ?: generic.find(stripped))?.value?.replace(" ", "").orEmpty()
        return Suggestion(number, expiry)
    }

    private fun date(y: String, m: String, d: String) =
        try { LocalDate.of(y.toInt(), m.toInt(), d.toInt()) } catch (e: DateTimeException) { null }
}
