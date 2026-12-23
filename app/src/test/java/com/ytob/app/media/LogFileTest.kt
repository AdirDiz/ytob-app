package com.ytob.app.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LogFileTest {

    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun neverGrowsOverTheLimitAndKeepsTheNewest() {
        val log = LogFile(folder.root, maxBytes = 10_000)
        repeat(5_000) { log.append("строка $it") }
        assertTrue(folder.root.listFiles()!!.sumOf { it.length() } <= 10_000)
        assertEquals(listOf("строка 4998", "строка 4999"), LogFile(folder.root).lastLines(2))
        log.clear()
        assertEquals(emptyList<String>(), log.lastLines(10))
    }
}
