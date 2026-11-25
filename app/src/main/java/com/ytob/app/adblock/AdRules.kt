package com.ytob.app.adblock

import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject

/**
 * Parsed rules.json. The whole JSON goes to the page scripts as is; Kotlin only needs the
 * version info and the network lists.
 */
class AdRules private constructor(
    val version: Int,
    val updated: String,
    /** Compact JSON text handed to the injected scripts. */
    val json: String,
    private val blockHosts: List<String>,
    private val blockUrlContains: List<String>,
    private val allowUrlContains: List<String>,
) {

    /** True if a request to this URL is an ad or ad tracking request and must not leave the app. */
    fun shouldBlock(uri: Uri): Boolean {
        val host = uri.host?.lowercase() ?: return false
        val url = uri.toString()
        // The part after the scheme, e.g. "m.youtube.com/pagead/...", so rules can name host+path.
        val hostAndPath = url.substringAfter("://")
        if (allowUrlContains.any { hostAndPath.contains(it) }) return false
        if (blockHosts.any { host == it || host.endsWith(".$it") }) return true
        return blockUrlContains.any { hostAndPath.contains(it) }
    }

    companion object {

        /** Parses and checks rules text; throws [IllegalArgumentException] if it is not usable. */
        fun parse(text: String): AdRules {
            val root = try {
                JSONObject(text)
            } catch (e: Exception) {
                throw IllegalArgumentException("not JSON", e)
            }
            val version = root.optInt("version", -1)
            require(version > 0) { "no version" }
            val network = root.optJSONObject("network") ?: JSONObject()
            require(root.has("prune") && root.has("cosmetic")) { "missing sections" }
            return AdRules(
                version = version,
                updated = root.optString("updated", ""),
                json = root.toString(),
                blockHosts = network.optJSONArray("blockHosts").toStringList().map { it.lowercase() },
                blockUrlContains = network.optJSONArray("blockUrlContains").toStringList(),
                allowUrlContains = network.optJSONArray("allowUrlContains").toStringList(),
            )
        }

        private fun JSONArray?.toStringList(): List<String> {
            if (this == null) return emptyList()
            return (0 until length()).mapNotNull { i -> optString(i).takeIf { it.isNotBlank() } }
        }
    }
}
