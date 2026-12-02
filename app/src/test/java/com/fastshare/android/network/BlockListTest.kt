package com.fastshare.android.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BlockListTest {
    private val key = "a".repeat(64)

    @Test
    fun aBlockedDeviceIsKnownByItsKeyAndListedByName() {
        val list = BlockList.inMemory()
        list.block(key, "Stranger's phone")
        assertTrue(list.isBlocked(key))
        assertEquals(listOf("Stranger's phone"), list.devices.value.map { it.name })
    }

    @Test
    fun blockingTwiceKeepsOneEntry() {
        val list = BlockList.inMemory()
        list.block(key, "Phone")
        list.block(key, "Phone again")
        assertEquals(1, list.devices.value.size)
    }

    @Test
    fun removingABlockForgetsIt() {
        val list = BlockList.inMemory()
        list.block(key, "Phone")
        list.unblock(key)
        assertFalse(list.isBlocked(key))
        assertTrue(list.devices.value.isEmpty())
    }

    @Test
    fun somethingThatIsNotAKeyIsNeitherBlockedNorKept() {
        val list = BlockList.inMemory()
        list.block("not-a-key", "Phone")
        assertFalse(list.isBlocked("not-a-key"))
        assertFalse(list.isBlocked(null))
        assertTrue(list.devices.value.isEmpty())
    }
}
