package dev.aether.chatapp.core.data

import org.junit.Assert.assertEquals
import org.junit.Test

class DownloadStateTest {
    @Test
    fun aFinishedOrFailedDownloadIsNotInProgress() {
        val all = listOf(
            DownloadState.QUEUED,
            DownloadState.DOWNLOADING,
            DownloadState.PAUSED,
            DownloadState.COMPLETE,
            DownloadState.FAILED,
        )
        assertEquals(
            listOf(DownloadState.QUEUED, DownloadState.DOWNLOADING, DownloadState.PAUSED),
            all.filter(DownloadState::inProgress),
        )
    }
}
