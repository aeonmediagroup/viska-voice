package se.idealvision.viska.voice.net

import org.junit.Assert.*
import se.idealvision.viska.voice.R
import se.idealvision.viska.voice.ui.UiText
import org.junit.Test

class UpdateCheckerTest {
    @Test fun compareNumericVersions() {
        assertEquals(1, UpdateChecker.compareVersions("0.10.0", "0.9.9"))
        assertEquals(-1, UpdateChecker.compareVersions("0.7.2", "0.8.0"))
        assertEquals(0, UpdateChecker.compareVersions("1.2", "1.2.0"))
        assertNull(UpdateChecker.compareVersions("1.2-beta", "1.2"))
        assertNull(UpdateChecker.compareVersions("1..2", "1.2"))
    }

    @Test fun parseManifest() {
        val manifest = """{"voice":{"version":"0.10.0","apk":{"file":"voice.apk"}}}"""
        assertEquals(UpdateResult.Available("0.10.0"), UpdateChecker.parse(manifest, "0.9.9"))
        assertEquals(UpdateChecker.DOWNLOAD_URL, (UpdateChecker.parse(manifest, "0.9.9") as UpdateResult.Available).url)
        assertEquals(UpdateResult.UpToDate, UpdateChecker.parse(manifest, "0.10.0"))
        assertEquals(UpdateResult.UpToDate, UpdateChecker.parse(manifest, "0.11.0"))
        assertEquals(UpdateResult.Failed(UiText.Res(R.string.invalid_version_response)), UpdateChecker.parse("""{"voice":{"version":"1.0","apk":{}}}""", "0.9"))
        assertEquals(UpdateResult.Failed(UiText.Res(R.string.invalid_version_response)), UpdateChecker.parse("not json", "0.9"))
        assertEquals(UpdateResult.Failed(UiText.Res(R.string.invalid_version_number)), UpdateChecker.parse(manifest, "bad-version"))
    }
}
