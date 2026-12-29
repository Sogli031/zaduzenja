package com.zaduzenja.app.azuriranje

import android.content.pm.PackageInstaller
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateTest {
    @Test
    fun `verzije se porede broj po broj`() {
        assertTrue(isNewerVersion("1.2", "1.1"))
        assertTrue(isNewerVersion("1.10", "1.9"))
        assertTrue(isNewerVersion("2.0", "1.12"))
        assertTrue(isNewerVersion("v1.2", "1.1"))
        assertFalse(isNewerVersion("1.1", "1.1"))
        assertFalse(isNewerVersion("1.0", "1.1"))
        assertFalse(isNewerVersion("beta", "1.1"))
    }

    @Test
    fun `iz release-a se cita verzija, izmene bez SHA i adresa apk-a`() {
        val json = """
            {"tag_name":"v1.2","body":"Izmene:\n- nova stvar\n\nSHA-256 APK-a: `abc`",
             "assets":[{"name":"mapping.txt","browser_download_url":"https://x/mapping.txt","size":1},
                       {"name":"zaduzenja.apk","browser_download_url":"https://github.com/Sogli031/zaduzenja/releases/download/v1.2/zaduzenja.apk","size":4367223}]}
        """.trimIndent()

        val update = parseLatestRelease(json)!!

        assertEquals("1.2", update.version)
        assertEquals("Izmene:\n• nova stvar", update.notes)
        assertEquals("https://github.com/Sogli031/zaduzenja/releases/download/v1.2/zaduzenja.apk", update.apkUrl)
        assertEquals(4_367_223L, update.apkSize)
    }

    @Test
    fun `izmene su bez markdown oznaka`() {
        assertEquals(
            "• Ažuriranje: iz aplikacije\n• Drugo",
            releaseNotesText("- **Ažuriranje:** iz aplikacije\n- Drugo\n\nSHA-256 APK-a: `x`")
        )
    }

    @Test
    fun `release bez apk-a pod stalnim imenom ili neispravan odgovor nije azuriranje`() {
        assertNull(parseLatestRelease("""{"tag_name":"v1.2","assets":[{"name":"dug-app-v1.2.apk","browser_download_url":"https://x"}]}"""))
        assertNull(parseLatestRelease("nije json"))
        assertNull(parseLatestRelease("""{"assets":[{"name":"zaduzenja.apk","browser_download_url":"https://x"}]}"""))
    }

    @Test
    fun `kad API odbije, verzija i adresa se citaju iz preusmerenja`() {
        val update = updateFromLatestLocation("https://github.com/Sogli031/zaduzenja/releases/tag/v1.10")!!
        assertEquals("1.10", update.version)
        assertEquals("https://github.com/Sogli031/zaduzenja/releases/download/v1.10/zaduzenja.apk", update.apkUrl)
        assertNull(updateFromLatestLocation(null))
        assertNull(updateFromLatestLocation("https://github.com/Sogli031/zaduzenja/releases"))
        assertNull(updateFromLatestLocation("https://github.com/login?return_to=x"))
    }

    @Test
    fun `blokada Play Protect-a ima svoju poruku`() {
        val aborted = PackageInstaller.STATUS_FAILURE_ABORTED
        assertTrue(updateInstallFailureText(aborted, "INSTALL_FAILED_VERIFICATION_FAILURE").contains("Play Protect"))
        assertTrue(updateInstallFailureText(PackageInstaller.STATUS_FAILURE_BLOCKED).contains("Play Protect"))
        assertTrue(updateInstallFailureText(aborted, "INSTALL_FAILED_ABORTED: User rejected permissions").contains("otkazano"))
    }
}
