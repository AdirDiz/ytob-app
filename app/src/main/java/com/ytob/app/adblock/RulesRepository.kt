package com.ytob.app.adblock

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Where the rules come from: the copy bundled in the APK (assets/rules.json) or a newer copy
 * downloaded with "Обновить фильтры" and cached in the app's private storage.
 * The newer version of the two always wins, so a fresh APK never runs older rules.
 */
class RulesRepository(
    private val context: Context,
    private val settings: AdBlockSettings,
) {

    sealed class UpdateResult {
        data class Updated(val rules: AdRules) : UpdateResult()
        data class AlreadyLatest(val rules: AdRules) : UpdateResult()
        data class Failed(val reason: String) : UpdateResult()
    }

    enum class Origin { BUNDLED, DOWNLOADED }

    private val cacheFile = File(context.filesDir, "rules.json")

    fun loadBundled(): AdRules =
        AdRules.parse(context.assets.open(BUNDLED_ASSET).bufferedReader().use { it.readText() })

    /** Best rules available offline, with where they came from. */
    fun loadBest(): Pair<AdRules, Origin> {
        val bundled = loadBundled()
        val cached = readCache()
        return if (cached != null && cached.version >= bundled.version) {
            cached to Origin.DOWNLOADED
        } else {
            bundled to Origin.BUNDLED
        }
    }

    /** Downloads the rules. Blocking network call: run it off the main thread. */
    fun download(current: AdRules): UpdateResult {
        val errors = mutableListOf<String>()
        for (source in sources()) {
            val text = try {
                fetch(source)
            } catch (e: Exception) {
                errors += e.message ?: e.javaClass.simpleName
                continue
            }
            val rules = try {
                AdRules.parse(text)
            } catch (e: IllegalArgumentException) {
                errors += "неверный файл правил"
                continue
            }
            settings.lastDownloadAt = System.currentTimeMillis()
            if (rules.version <= current.version) return UpdateResult.AlreadyLatest(current)
            cacheFile.writeText(text)
            return UpdateResult.Updated(rules)
        }
        return UpdateResult.Failed(errors.distinct().joinToString("; ").ifEmpty { "нет адреса" })
    }

    fun sources(): List<String> {
        val custom = settings.customSourceUrl
        return if (custom.isNotEmpty()) listOf(custom) else DEFAULT_SOURCES
    }

    private fun readCache(): AdRules? {
        if (!cacheFile.exists()) return null
        return try {
            AdRules.parse(cacheFile.readText())
        } catch (e: Exception) {
            cacheFile.delete()
            null
        }
    }

    private fun fetch(source: String): String {
        val url = URL(source)
        val connection = url.openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 15_000
            connection.useCaches = false
            connection.setRequestProperty("Cache-Control", "no-cache")
            connection.setRequestProperty("Accept", "application/json, text/plain")
            val code = connection.responseCode
            if (code == 404) throw IllegalStateException("файл не найден (404)")
            if (code !in 200..299) throw IllegalStateException("ответ сервера $code")
            val text = connection.inputStream.bufferedReader().use { it.readText() }
            if (text.length > MAX_SIZE) throw IllegalStateException("файл слишком большой")
            return text
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        const val BUNDLED_ASSET = "rules.json"
        private const val MAX_SIZE = 1_000_000

        /**
         * Tried in order. The first is a separate public repository just for rules; the second
         * is this app's own repository, which works once it is public.
         */
        val DEFAULT_SOURCES = listOf(
            "https://raw.githubusercontent.com/AdirDiz/ytob-rules/main/rules.json",
            "https://raw.githubusercontent.com/AdirDiz/ytob-app/main/app/src/main/assets/rules.json",
        )
    }
}
