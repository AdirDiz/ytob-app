package com.ytob.app.style

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * The user's own user.css and user.js. They live next to rules.json (by default in the public
 * AdirDiz/ytob-rules repository), are downloaded with "Обновить фильтры" and kept in the app's
 * private storage. Until the first download, or when the repository has no such file, the
 * copies bundled in the APK (assets/user/) are used.
 */
class UserFiles(private val context: Context) {

    enum class Kind(val fileName: String) { CSS("user.css"), JS("user.js") }

    enum class Origin { BUNDLED, DOWNLOADED }

    class Loaded(val text: String, val origin: Origin)

    /** Result of one check of both files. */
    data class UpdateResult(
        val changed: Set<Kind>,
        /** Files the sources do not have (404): the bundled copy is used for them. */
        val missing: Set<Kind>,
        /** Null when every file was checked; otherwise why the check failed. */
        val error: String?,
    )

    private val dir = File(context.filesDir, "user").apply { mkdirs() }

    fun load(kind: Kind): Loaded {
        val cached = File(dir, kind.fileName)
        if (cached.exists()) {
            try {
                return Loaded(cached.readText(), Origin.DOWNLOADED)
            } catch (e: Exception) {
                cached.delete()
            }
        }
        return Loaded(bundled(kind), Origin.BUNDLED)
    }

    private fun bundled(kind: Kind): String = try {
        context.assets.open("user/${kind.fileName}").bufferedReader().use { it.readText() }
    } catch (e: Exception) {
        ""
    }

    /**
     * Downloads both files from the first source that answers. [rulesSources] are the rules.json
     * addresses; the files are looked for in the same folder. Blocking: run off the main thread.
     */
    fun download(rulesSources: List<String>): UpdateResult {
        val changed = mutableSetOf<Kind>()
        val missing = mutableSetOf<Kind>()
        val failures = mutableListOf<String>()
        for (kind in Kind.entries) {
            val errors = mutableListOf<String>()
            var answered = false
            for (rules in rulesSources) {
                val url = siblingUrl(rules, kind) ?: continue
                val text = try {
                    fetch(url)
                } catch (e: Exception) {
                    errors += e.message ?: e.javaClass.simpleName
                    continue
                }
                answered = true
                val cached = File(dir, kind.fileName)
                if (text == null) {
                    // No such file in the repository: go back to the bundled one.
                    missing += kind
                    if (cached.exists()) {
                        cached.delete()
                        changed += kind
                    }
                } else {
                    val before = load(kind).text
                    cached.writeText(text)
                    if (before != text) changed += kind
                }
                break
            }
            if (!answered) {
                failures += kind.fileName + ": " + errors.distinct().joinToString(", ").ifEmpty { "нет адреса" }
            }
        }
        return UpdateResult(changed, missing, failures.joinToString("; ").ifEmpty { null })
    }

    /** Where a user file is looked for: the folder of the rules file. */
    fun siblingUrl(rulesUrl: String, kind: Kind): String? {
        if (!rulesUrl.startsWith("https://")) return null
        val clean = rulesUrl.substringBefore('?').substringBefore('#')
        val slash = clean.lastIndexOf('/')
        if (slash < "https://".length) return null
        return clean.substring(0, slash + 1) + kind.fileName
    }

    /** Text of the file, or null when the server says there is none (404). */
    private fun fetch(source: String): String? {
        val connection = URL(source).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 15_000
            connection.useCaches = false
            connection.setRequestProperty("Cache-Control", "no-cache")
            connection.setRequestProperty("Accept", "text/css, text/javascript, text/plain")
            val code = connection.responseCode
            if (code == 404) return null
            if (code !in 200..299) throw IllegalStateException("ответ сервера $code")
            val text = connection.inputStream.bufferedReader().use { it.readText() }
            if (text.length > MAX_SIZE) throw IllegalStateException("файл слишком большой")
            return text
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val MAX_SIZE = 300_000
    }
}
