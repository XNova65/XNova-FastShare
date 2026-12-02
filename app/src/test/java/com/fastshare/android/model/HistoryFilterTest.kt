package com.fastshare.android.model

import org.junit.Assert.assertEquals
import org.junit.Test

class HistoryFilterTest {
    private fun entry(name: String, peer: String, received: Boolean, folder: String? = null, count: Int = 1) =
        HistoryEntry(time = 1L, received = received, peer = peer, firstName = name, firstMime = "", count = count, bytes = 1L, speed = null, folder = folder)

    private val all = listOf(
        entry("Holiday.JPG", "Redmi", received = true),
        entry("report.pdf", "Redmi", received = false),
        entry("clip.mp4", "M35", received = true),
        entry("beach.heic", "Work laptop", received = false),
        entry("pics", "M35", received = true, folder = "Trip photos", count = 40),
    )

    private fun names(list: List<HistoryEntry>) = list.map { it.folder ?: it.firstName }

    @Test fun `empty query with All returns everything`() {
        assertEquals(all, History.filter(all, "", Filter.All))
        assertEquals(all, History.filter(all, "   ", Filter.All))
    }

    @Test fun `query matches part of a file name, ignoring case`() {
        assertEquals(listOf("Holiday.JPG"), names(History.filter(all, "holi", Filter.All)))
        assertEquals(listOf("report.pdf"), names(History.filter(all, "PORT", Filter.All)))
    }

    @Test fun `query matches the device name`() {
        assertEquals(listOf("Holiday.JPG", "report.pdf"), names(History.filter(all, "redmi", Filter.All)))
        assertEquals(listOf("beach.heic"), names(History.filter(all, "laptop", Filter.All)))
    }

    @Test fun `query matches a folder name`() {
        assertEquals(listOf("Trip photos"), names(History.filter(all, "trip", Filter.All)))
    }

    @Test fun `query with no match returns nothing`() {
        assertEquals(emptyList<HistoryEntry>(), History.filter(all, "zzz", Filter.All))
    }

    @Test fun `Photos keeps image extensions only`() {
        assertEquals(listOf("Holiday.JPG", "beach.heic"), names(History.filter(all, "", Filter.Photos)))
    }

    @Test fun `Photos covers every image extension`() {
        val images = listOf("a.jpg", "a.jpeg", "a.png", "a.heic", "a.heif", "a.webp", "a.gif").map { entry(it, "p", true) }
        assertEquals(images, History.filter(images, "", Filter.Photos))
        assertEquals(emptyList<HistoryEntry>(), History.filter(listOf(entry("a.jpg.zip", "p", true), entry("jpg", "p", true)), "", Filter.Photos))
    }

    @Test fun `Received and Sent follow the direction`() {
        assertEquals(listOf("Holiday.JPG", "clip.mp4", "Trip photos"), names(History.filter(all, "", Filter.Received)))
        assertEquals(listOf("report.pdf", "beach.heic"), names(History.filter(all, "", Filter.Sent)))
    }

    @Test fun `filters combine with the query`() {
        assertEquals(listOf("Holiday.JPG"), names(History.filter(all, "redmi", Filter.Photos)))
        assertEquals(listOf("clip.mp4", "Trip photos"), names(History.filter(all, "m35", Filter.Received)))
        assertEquals(emptyList<HistoryEntry>(), History.filter(all, "m35", Filter.Sent))
    }
}
