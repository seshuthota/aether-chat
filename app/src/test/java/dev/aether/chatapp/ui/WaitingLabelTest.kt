package dev.aether.chatapp.ui

import dev.aether.chatapp.core.data.NetworkKind
import org.junit.Assert.assertEquals
import org.junit.Test

class WaitingLabelTest {
    @Test
    fun wifiOnlyOnMobileDataWaitsForWifi() {
        assertEquals("Waiting for Wi-Fi · or allow mobile data below", waitingLabel(false, NetworkKind.METERED))
        assertEquals("Waiting for Wi-Fi · or allow mobile data below", waitingLabel(false, NetworkKind.NONE))
    }

    @Test
    fun mobileDataAllowedWaitsOnlyForAnyConnection() {
        assertEquals("Waiting for a connection", waitingLabel(true, NetworkKind.NONE))
        assertEquals("Starting…", waitingLabel(true, NetworkKind.METERED))
    }

    @Test
    fun onWifiItIsAboutToStart() {
        assertEquals("Starting…", waitingLabel(false, NetworkKind.UNMETERED))
        assertEquals("Starting…", waitingLabel(true, NetworkKind.UNMETERED))
    }
}
