package pl.snowdog.kiosk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KioskSettingsTest {
    @Test
    fun `local edits override only the changed managed fields until reset`() {
        val source = KioskSettingsSource(
            local = mapOf(KioskSetting.URL to "https://local.example", KioskSetting.PIN to "0123"),
            managed = mapOf(KioskSetting.URL to "https://managed.example", KioskSetting.PIN to "0004"),
            overrides = emptyMap(),
        )
        val edited = source.withEdits(mapOf(KioskSetting.URL to "https://override.example"))
        val policyUpdate = edited.copy(
            managed = mapOf(KioskSetting.URL to "https://updated.example", KioskSetting.PIN to "0005"),
        )

        assertEquals("https://override.example", policyUpdate.effective().url)
        assertEquals("0005", policyUpdate.effective().pin)
        assertEquals("https://updated.example", policyUpdate.copy(overrides = emptyMap()).effective().url)
        assertEquals("https://local.example", policyUpdate.copy(managed = emptyMap(), overrides = emptyMap()).effective().url)
        assertTrue(policyUpdate.withEdits(mapOf(KioskSetting.URL to "https://updated.example")).overrides.isEmpty())
    }

    @Test
    fun `local changes to unmanaged fields are fallback values`() {
        val source = KioskSettingsSource(emptyMap(), emptyMap(), emptyMap())
            .withEdits(mapOf(KioskSetting.PIN to "0123"))
        assertEquals("0123", source.effective().pin)
        assertTrue(source.overrides.isEmpty())
        assertEquals("0007", source.copy(managed = mapOf(KioskSetting.PIN to "0007")).effective().pin)
    }

    @Test
    fun `a managed configuration without a valid PIN does not unlock local setup`() {
        val source = KioskSettingsSource(emptyMap(), emptyMap(), emptyMap())
        assertFalse(source.requiresSettingsPin)
        assertTrue(source.copy(managedConfigurationPresent = true).requiresSettingsPin)
        assertTrue(source.withEdits(mapOf(KioskSetting.PIN to "0123")).requiresSettingsPin)
    }

    @Test
    fun `a managed URL derives its origin unless policy or local override sets one`() {
        val source = KioskSettingsSource(
            local = mapOf(KioskSetting.ALLOWED_ORIGIN to "https://old.example"),
            managed = mapOf(KioskSetting.URL to "https://managed.example/kiosk"),
            overrides = emptyMap(),
        )
        assertEquals("https://managed.example", source.effective().allowedOrigin)
        assertTrue(source.effective().canOpenUrl)
        val customOrigin = source.withEdits(mapOf(KioskSetting.ALLOWED_ORIGIN to "https://different.example"))
        assertFalse(customOrigin.effective().canOpenUrl)
    }

    @Test
    fun `WebView-only mode needs no printer settings and enforces the origin despite legacy unsafe mode`() {
        val values = mapOf(
            KioskSetting.URL to "https://web.example/kiosk",
            KioskSetting.ADVANCED_FEATURES_DISABLED to true,
            KioskSetting.DIAGNOSTIC_MODE to true,
        )
        val settings = KioskSettings(values)
        assertTrue(settings.canOpenUrl)
        assertFalse(settings.validPrinterConfig)
        assertFalse(settings.useNativeBridge)
        assertFalse(settings.unsafeMode)
        assertFalse(KioskSettings(values + (KioskSetting.ALLOWED_ORIGIN to "https://different.example")).canOpenUrl)
    }

    @Test
    fun `normal and diagnostic modes keep their existing bridge behaviour`() {
        val values = mapOf(
            KioskSetting.URL to "https://kiosk.example",
            KioskSetting.KIOSK_TOKEN to "01234567890123456789",
            KioskSetting.KIOSK_LOCATION to "reception",
            KioskSetting.PRINTER_HOST to "printer.example",
        )
        val normal = KioskSettings(values)
        assertTrue(normal.canOpenUrl)
        assertTrue(normal.useNativeBridge)
        assertTrue(normal.validPrinterConfig)
        val diagnostic = KioskSettings(values + (KioskSetting.DIAGNOSTIC_MODE to true))
        assertTrue(diagnostic.unsafeMode)
        assertFalse(diagnostic.useNativeBridge)
    }

    @Test
    fun `managed types preserve leading PIN zeros and read typed false values`() {
        assertEquals("0004", KioskSetting.PIN.read("0004"))
        assertEquals(null, KioskSetting.PIN.read(4))
        assertEquals(false, KioskSetting.ADVANCED_FEATURES_DISABLED.read(false))
        assertEquals(null, KioskSetting.DIAGNOSTIC_MODE.read("false"))
        assertEquals(7f, KioskSetting.AUDIO_VOLUME.read(7))
    }
}
