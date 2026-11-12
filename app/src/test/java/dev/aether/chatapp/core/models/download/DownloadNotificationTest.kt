package dev.aether.chatapp.core.models.download

import org.junit.Assert.assertEquals
import org.junit.Test

class DownloadNotificationTest {
    @Test
    fun sizesMatchTheCatalogsDecimalUnits() {
        // Qwen2.5 0.5B Q4_0: the catalog says 429 MB, not 408 (MiB).
        assertEquals("429 MB", DownloadNotification.sizeLabel(428_730_208))
        assertEquals("1.1 GB", DownloadNotification.sizeLabel(1_055_609_536))
        assertEquals("0 MB", DownloadNotification.sizeLabel(0))
    }
}
