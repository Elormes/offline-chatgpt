package com.pocket.assistant.core

import org.junit.Assert.*
import org.junit.Test

class CapabilityReportTest {
    @Test fun distinguishesSupportedButDisconnectedFromUnavailable() {
        val report = CapabilityReport(
            modelLoaded = true,
            adbSupported = true,
            adbConnected = false,
            notificationAccess = false,
            installedApps = listOf("Instagram", "Messages"),
            memoryEntries = 4
        ).render()

        assertTrue(report.contains("Text model: READY"))
        assertTrue(report.contains("SUPPORTED, NOT CONNECTED"))
        assertTrue(report.contains("UNAVAILABLE until built-in ADB connects"))
        assertTrue(report.contains("Notification reading and quick replies: UNAVAILABLE"))
        assertTrue(report.contains("Shared on-device conversation memory: AVAILABLE (4 saved exchanges)"))
    }

    @Test fun doesNotClaimUnsupportedDeviceCanUseAdb() {
        val report = CapabilityReport(
            modelLoaded = false,
            adbSupported = false,
            adbConnected = false,
            notificationAccess = true,
            installedApps = emptyList(),
            memoryEntries = 0
        ).render()

        assertTrue(report.contains("Text model: UNAVAILABLE"))
        assertTrue(report.contains("UNSUPPORTED on this Android version/device"))
        assertTrue(report.contains("Notification reading and quick replies: AVAILABLE"))
        assertTrue(report.contains("NOT YET VERIFIED"))
    }
}
