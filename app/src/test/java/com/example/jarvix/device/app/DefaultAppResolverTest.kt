package com.example.jarvix.device.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DefaultAppResolverTest {

    private val installedApps = listOf(
        InstalledAppEntry("com.google.android.youtube", "YouTube", "youtube"),
        InstalledAppEntry("com.whatsapp.w4b", "WhatsApp Business", "whatsapp business"),
        InstalledAppEntry("com.google.android.gm", "Gmail", "gmail"),
        InstalledAppEntry("com.android.settings", "Settings", "settings"),
        InstalledAppEntry("com.sec.android.app.camera", "Camera", "camera"),
        InstalledAppEntry("com.spotify.music", "Spotify", "spotify"),
        InstalledAppEntry("com.google.android.apps.maps", "Maps", "maps"),
        InstalledAppEntry("com.grofers.customerapp", "Blinkit: Grocery in 10 min", "blinkit: grocery in 10 min"),
        InstalledAppEntry("com.twitter.android", "X", "x")
    )

    private val resolver = PackageManagerAppResolver(installedAppsOverride = installedApps)

    @Test
    fun fuzzyMatching_resolvesMisspelledApps() {
        assertEquals("com.google.android.youtube", resolver.resolvePackageName("Youtub"))
        assertEquals("com.google.android.youtube", resolver.resolvePackageName("youtueb"))
        assertEquals("com.google.android.gm", resolver.resolvePackageName("Gmaill"))
        assertEquals("com.android.settings", resolver.resolvePackageName("Setings"))
        assertEquals("com.spotify.music", resolver.resolvePackageName("Spotfy"))
        assertEquals("com.sec.android.app.camera", resolver.resolvePackageName("Camra"))
    }

    @Test
    fun installedPackageVerification_prefersRealOemCameraAndWhatsAppBusiness() {
        // Real device may have Samsung Camera instead of com.android.camera
        assertEquals("com.sec.android.app.camera", resolver.resolvePackageName("camera"))
        // Real Xiaomi phone has com.whatsapp.w4b (WhatsApp Business) instead of com.whatsapp
        assertEquals("com.whatsapp.w4b", resolver.resolvePackageName("WhatsApp"))
        assertEquals("com.whatsapp.w4b", resolver.resolvePackageName("Whatsap"))
    }

    @Test
    fun regression_shortAliasX_neverMatchesUnrelatedApps() {
        assertEquals("com.twitter.android", resolver.resolvePackageName("x"))
        assertNull(resolver.resolvePackageName("firefox"))
        assertNull(resolver.resolvePackageName("excel"))
        assertNull(resolver.resolvePackageName("netflix"))
        assertNull(resolver.resolvePackageName("max"))
    }

    @Test
    fun fuzzyMatching_preventsShortWordFalsePositives() {
        assertNull(resolver.resolvePackageName("chat"))
        assertNull(resolver.resolvePackageName("play"))
        assertNull(resolver.resolvePackageName("news"))
    }

    @Test
    fun packageSyntaxCheck_rejectsArbitraryDottedStrings() {
        assertNull(resolver.resolvePackageName("hello.world"))
        assertNull(resolver.resolvePackageName("foo..bar"))
        assertEquals("com.google.android.youtube", resolver.resolvePackageName("com.google.android.youtube"))
    }

    @Test
    fun compactPrimaryToken_resolvesBlinkItWithVerboseLabel() {
        assertEquals("com.grofers.customerapp", resolver.resolvePackageName("blink it"))
        assertEquals("com.grofers.customerapp", resolver.resolvePackageName("blinkit"))
        assertEquals("com.grofers.customerapp", resolver.resolvePackageName("blnkit"))
        assertEquals("com.whatsapp.w4b", resolver.resolvePackageName("whats app"))
    }
}
