package com.fastshare.android.model

import com.fastshare.android.transfer.DeviceProgress
import com.fastshare.android.transfer.DeviceResult
import org.junit.Assert.assertEquals
import org.junit.Test

class MultiSendCopyTest {
    @Test
    fun theTitleSaysHowManyDevices() {
        assertEquals("Sending to 3 devices", MultiSendCopy.title(listOf(DeviceProgress.Queued, DeviceProgress.Sending(0.5f), DeviceProgress.Queued)))
    }

    @Test
    fun theTitleSaysHowItWentOnceEveryDeviceHasFinished() {
        val done = DeviceProgress.Finished(DeviceResult.Done)
        val failed = DeviceProgress.Finished(DeviceResult.Failed("gone"))
        val stopped = DeviceProgress.Finished(DeviceResult.Stopped)
        assertEquals("Sent to 2 devices", MultiSendCopy.title(listOf(done, done)))
        assertEquals("Sent to 1 of 2 devices", MultiSendCopy.title(listOf(done, failed)))
        assertEquals("Stopped", MultiSendCopy.title(listOf(stopped, stopped)))
        assertEquals("Didn't send", MultiSendCopy.title(listOf(failed, failed)))
    }

    @Test
    fun twoDevicesReadBothAndMoreReadAtTheSameTime() {
        assertEquals("Both at the same time · 1.20 GB each", MultiSendCopy.subtitle(2, 1_200_000_000))
        assertEquals("At the same time · 64.0 MB each", MultiSendCopy.subtitle(3, 64_000_000))
    }

    @Test
    fun eachDeviceSaysWhereItsSendIs() {
        assertEquals("Waiting", MultiSendCopy.deviceLabel(DeviceProgress.Queued))
        assertEquals("64%", MultiSendCopy.deviceLabel(DeviceProgress.Sending(0.649f)))
        assertEquals("Done ✓", MultiSendCopy.deviceLabel(DeviceProgress.Finished(DeviceResult.Done)))
        assertEquals("Didn't finish", MultiSendCopy.deviceLabel(DeviceProgress.Finished(DeviceResult.Failed("gone"))))
        assertEquals("Stopped", MultiSendCopy.deviceLabel(DeviceProgress.Finished(DeviceResult.Stopped)))
    }

    @Test
    fun theRingIsFullOnlyWhenThatDeviceHasEverything() {
        assertEquals(0f, MultiSendCopy.ring(DeviceProgress.Queued), 0f)
        assertEquals(0.4f, MultiSendCopy.ring(DeviceProgress.Sending(0.4f)), 0f)
        assertEquals(1f, MultiSendCopy.ring(DeviceProgress.Finished(DeviceResult.Done)), 0f)
        assertEquals(0f, MultiSendCopy.ring(DeviceProgress.Finished(DeviceResult.Failed("gone"))), 0f)
    }

    @Test
    fun addedFilesThatGoToOneDeviceSayWhere() {
        assertEquals("To 1 device · 1.0 MB", MultiSendCopy.subtitle(1, 1_000_000))
    }
}
