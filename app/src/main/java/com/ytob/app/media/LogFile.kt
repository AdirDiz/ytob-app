package com.ytob.app.media

import java.io.File

/**
 * The playback log on disk, so it survives the app being closed or killed. It never takes more
 * than [maxBytes]: when the current file reaches half of that, it replaces the older half.
 */
class LogFile(private val dir: File, private val maxBytes: Long = 200_000) {

    private val current = File(dir, "log.txt")
    private val older = File(dir, "log.old.txt")

    @Synchronized
    fun append(line: String) = quietly {
        val bytes = (line + "\n").toByteArray()
        if (bytes.size > maxBytes / 2) return@quietly
        dir.mkdirs()
        if (current.length() + bytes.size > maxBytes / 2) {
            older.delete()
            current.renameTo(older)
        }
        current.appendBytes(bytes)
    }

    @Synchronized
    fun lastLines(count: Int): List<String> {
        val lines = mutableListOf<String>()
        for (file in listOf(older, current)) quietly { if (file.exists()) lines += file.readLines() }
        return lines.takeLast(count)
    }

    @Synchronized
    fun clear() = quietly {
        older.delete()
        current.delete()
    }

    /** A full or broken disk must never stop the video. */
    private inline fun quietly(action: () -> Unit) {
        try {
            action()
        } catch (e: java.io.IOException) {
            // the log stays in memory only
        }
    }
}
