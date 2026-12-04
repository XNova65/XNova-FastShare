package com.fastshare.android.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadFromTest {
    private val original = "content://media/external/video/media/1000000042"
    private val cleaned = "content://com.fastshare.android.nolocation/3f2c9a1e-0b7d-4c55-9e2a-6d1f0c8b7a11/VID_20261204_101500.mp4"
    private val originals = mapOf("3f2c9a1e-0b7d-4c55-9e2a-6d1f0c8b7a11" to original)

    @Test fun aVideoChosenWithoutLocationIsKnownByItsAddress() {
        assertTrue(ReadFrom.isWithoutLocation(cleaned))
        assertEquals("3f2c9a1e-0b7d-4c55-9e2a-6d1f0c8b7a11", ReadFrom.idOf(cleaned))
        assertFalse("the gallery's own address", ReadFrom.isWithoutLocation(original))
        assertNull(ReadFrom.idOf(original))
        assertFalse("a file, not a content address", ReadFrom.isWithoutLocation("file:///x.nolocation/abc/v.mp4"))
        assertFalse("no id", ReadFrom.isWithoutLocation("content://com.fastshare.android.nolocation"))
        assertFalse("another app named like it", ReadFrom.isWithoutLocation("content://com.other.nolocationx/abc/v.mp4"))
    }

    @Test fun thePictureOfAVideoWithLocationOffIsDrawnFromTheOriginal() {
        // The picture stays on the phone, so its location doesn't matter; the version without location is a one-way
        // pipe a thumbnail reader can't seek in (seen on a Redmi 9 Power: a plain MP4 icon instead of the video's frame).
        assertEquals(original, ReadFrom.preview(cleaned, originals::get))
    }

    @Test fun anyOtherFileIsDrawnFromItsOwnAddress() {
        assertEquals(original, ReadFrom.preview(original, originals::get))
        val photoCopy = "content://com.fastshare.android.files/location_copies/IMG_1.jpg"
        assertEquals(photoCopy, ReadFrom.preview(photoCopy, originals::get))
        // No longer chosen (the app restarted): the address is all there is.
        val gone = "content://com.fastshare.android.nolocation/another-id/VID.mp4"
        assertEquals(gone, ReadFrom.preview(gone, originals::get))
    }

    @Test fun theVideoAsSentIsStillTheOneWithoutLocation() {
        assertEquals(LocationSetting.Open.WithoutLocation, ReadFrom.send(cleaned, sendLocation = false, stillOriginal = false))
        assertEquals("even with the switch turned on since", LocationSetting.Open.WithoutLocation,
            ReadFrom.send(cleaned, sendLocation = true, stillOriginal = false))
        assertEquals("the gallery's address goes the way the switch says", LocationSetting.Open.CleanNow,
            ReadFrom.send(original, sendLocation = false, stillOriginal = true))
    }

    @Test fun aReaderThatStopsEarlyIsNotAnError() {
        // What the writer sees when a thumbnail reader has read the header and closed its end.
        assertTrue(ReadFrom.readerLeftEarly(java.io.IOException("write failed: EPIPE (Broken pipe)")))
        assertTrue(ReadFrom.readerLeftEarly(java.io.IOException("Broken pipe")))
        assertTrue("wrapped", ReadFrom.readerLeftEarly(RuntimeException("copy", java.io.IOException("write failed: EPIPE (Broken pipe)"))))
    }

    @Test fun aRealReadFailureIsStillAnError() {
        assertFalse(ReadFrom.readerLeftEarly(java.io.IOException("The video changed since it was chosen")))
        assertFalse(ReadFrom.readerLeftEarly(java.io.FileNotFoundException("Couldn't open VID.mp4")))
        assertFalse(ReadFrom.readerLeftEarly(java.io.IOException()))
        assertFalse(ReadFrom.readerLeftEarly(IllegalStateException("EPIPE")))
    }
}
