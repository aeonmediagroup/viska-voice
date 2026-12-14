package se.idealvision.viska.voice.settings

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LicenseAssetTest {
    private fun main(path: String) = File("src/main/$path")

    @Test fun bundledWhisperLicenseMatchesVendoredUpstreamLicense() {
        val asset = main("assets/${LegalText.WHISPER_LICENSE_ASSET}")
        assertTrue("missing $asset", asset.isFile)
        assertEquals(main("cpp/whisper.cpp/LICENSE").readText(), asset.readText())
        assertTrue(asset.readText().contains("Copyright (c) 2023-2026 The ggml authors"))
        assertTrue(asset.readText().contains("Permission is hereby granted, free of charge"))
    }
}
