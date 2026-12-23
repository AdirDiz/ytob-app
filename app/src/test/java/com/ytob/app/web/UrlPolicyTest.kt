package com.ytob.app.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlPolicyTest {

    private val watch = "https://m.youtube.com/watch?v=vGM4aOI2fxY"

    @Test
    fun appLinksWithHost() {
        assertEquals(watch, UrlPolicy.fromAppLink("//www.youtube.com/watch?v=vGM4aOI2fxY", bareId = false))
        assertEquals(watch, UrlPolicy.fromAppLink("//youtube.com/watch?v=vGM4aOI2fxY", bareId = true))
        assertEquals("$watch&t=30", UrlPolicy.fromAppLink("//youtu.be/vGM4aOI2fxY?t=30", bareId = false))
        assertEquals(UrlPolicy.HOME_URL, UrlPolicy.fromAppLink("//www.youtube.com", bareId = false))
    }

    @Test
    fun appLinksWithoutHost() {
        assertEquals(watch, UrlPolicy.fromAppLink("//watch?v=vGM4aOI2fxY", bareId = false))
        assertEquals("https://m.youtube.com/playlist?list=PL1", UrlPolicy.fromAppLink("//playlist?list=PL1", bareId = false))
        assertEquals(watch, UrlPolicy.fromAppLink("vGM4aOI2fxY", bareId = true))
        assertEquals("$watch&t=30", UrlPolicy.fromAppLink("vGM4aOI2fxY?t=30", bareId = true))
        assertEquals(UrlPolicy.HOME_URL, UrlPolicy.fromAppLink("", bareId = true))
    }

    @Test
    fun googleAppsLeaveButSignInStays() {
        assertTrue(UrlPolicy.isGoogleApp("play.google.com", "/store/apps"))
        assertTrue(UrlPolicy.isGoogleApp("docs.google.com", "/document/d/1"))
        assertTrue(UrlPolicy.isGoogleApp("www.google.com", "/maps/place/x"))
        assertFalse(UrlPolicy.isGoogleApp("accounts.google.com", "/signin"))
        assertFalse(UrlPolicy.isGoogleApp("www.google.com", "/recaptcha/api2"))
    }
}
