package com.fastshare.android

import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.fastshare.android.model.IncomingOffer
import com.fastshare.android.model.OfferedFile
import com.fastshare.android.receive.AcceptDropCard
import com.fastshare.android.receive.DropArrival
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/**
 * The Accept card's window really comes down over the home screen: after the drop it sits at its place under the
 * status bar, fully on screen, as WindowManager reports it (not only as the app thinks it is).
 *
 * Needs "draw over other apps"; the test grants it itself.
 */
@RunWith(AndroidJUnit4::class)
class DropCardWindowTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    private fun shell(command: String): String {
        val pfd = instrumentation.uiAutomation.executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(pfd).use { it.readBytes().decodeToString() }
    }

    /** The top of the app's overlay window(s) on screen, as WindowManager has laid them out. */
    private fun overlayTops(): List<Int> {
        val dump = shell("dumpsys window windows")
        val tops = mutableListOf<Int>()
        // Each "Window #" block names its package on one line, its type in mAttrs and its frame on the "Frames:" line.
        var ours = false
        var overlay = false
        for (line in dump.lines()) {
            val t = line.trim()
            if (t.startsWith("Window #")) { ours = false; overlay = false }
            if (t.contains("package=${context.packageName} ") || t.endsWith("package=${context.packageName}")) ours = true
            if (t.contains("ty=APPLICATION_OVERLAY")) overlay = true
            if (ours && overlay && t.startsWith("Frames:")) {
                Regex("""\sframe=\[(-?\d+),(-?\d+)]\[(-?\d+),(-?\d+)]""").find(t)?.let { tops += it.groupValues[2].toInt() }
                ours = false
            }
        }
        return tops
    }

    @After fun tearDown() {
        AcceptDropCard.stallSlideInForTest = false
        AcceptDropCard.dismiss()
        SystemClock.sleep(1000)
    }

    /** Puts the card up over the home screen; returns the y it should come to rest at. */
    private fun showCard(): Int {
        shell("appops set ${context.packageName} SYSTEM_ALERT_WINDOW allow")
        shell("input keyevent KEYCODE_HOME")
        SystemClock.sleep(1500)
        val offer = IncomingOffer("Office PC", listOf(OfferedFile("1".repeat(32), "IMG_2041.jpg", 2_400_000, "image/jpeg")))
        val up = CountDownLatch(1)
        var shown = false
        val deadline = SystemClock.elapsedRealtime() + 30_000
        AcceptDropCard.show(context, offer, deadline, 30_000, AcceptDropCard.Answers({}, {}, {})) { shown = it; up.countDown() }
        up.await(5, TimeUnit.SECONDS)
        assertEquals("the card's window was added", true, shown)
        val density = context.resources.displayMetrics.density
        val id = context.resources.getIdentifier("status_bar_height", "dimen", "android")
        val bar = if (id > 0) context.resources.getDimensionPixelSize(id) else 0
        return maxOf((46 * density).roundToInt(), bar + (8 * density).roundToInt())
    }

    private fun screenshot(name: String) {
        val dir = "/sdcard/Download/drop-card"
        shell("mkdir -p $dir")
        shell("screencap -p $dir/$name.png")
    }

    private fun assertAt(top: Int, what: String) {
        val tops = overlayTops()
        android.util.Log.i("DropCardWindowTest", "$what: expected top=$top, overlay tops=$tops")
        assertNotNull("an overlay window is on screen", tops.firstOrNull())
        assertEquals(what, top, tops.first())
    }

    /** Polls WindowManager until the card's window is at [top] or [withinMs] passes; returns how long it took. */
    private fun waitUntilAt(top: Int, withinMs: Long): Long? {
        val start = SystemClock.uptimeMillis()
        while (SystemClock.uptimeMillis() - start < withinMs) {
            if (overlayTops().firstOrNull() == top) return SystemClock.uptimeMillis() - start
            SystemClock.sleep(50)
        }
        return null
    }

    private fun safetyLines() = shell("logcat -d -s FastShare").lines().filter { it.contains("put at its place") }

    @Test fun cardComesDownToItsPlace() {
        shell("logcat -c")
        val top = showCard()
        // Its first frame (slow on a cold start) and then the slide, which lands well under a second.
        val took = waitUntilAt(top, DropArrival.FIRST_FRAME_MS + DropArrival.SLIDE_MS)
        android.util.Log.i("DropCardWindowTest", "slide: at $top after $took ms")
        assertNotNull("the slide brought the card's window to its place", took)
        // The spring bounces past its place once; give it time to settle there.
        SystemClock.sleep(DropArrival.SLIDE_MS)
        assertAt(top, "the card's window sits at its place")
        assertEquals("the slide landed it, not the safety check", emptyList<String>(), safetyLines())
        screenshot("slide")
    }

    /** The M35 failure: the window is snapped to -height and the spring never gets a frame. The safety check lands it. */
    @Test fun cardStillLandsWhenItsSlideStalls() {
        AcceptDropCard.stallSlideInForTest = true
        shell("logcat -c")
        val top = showCard()
        val shownAt = SystemClock.uptimeMillis()
        SystemClock.sleep(1_000)
        val stuck = overlayTops().firstOrNull()
        android.util.Log.i("DropCardWindowTest", "stalled: window at $stuck before the check, place $top")
        assertTrue("stalled like on the M35: the window waits above the screen", stuck != null && stuck < 0)
        screenshot("stalled")
        val took = waitUntilAt(top, DropArrival.AFTER_SHOWN_MS + 500)
        android.util.Log.i("DropCardWindowTest", "stalled: at $top ${took?.let { SystemClock.uptimeMillis() - shownAt }} ms after it was shown")
        assertAt(top, "the safety check put the card's window at its place")
        assertEquals("the safety check did it", 1, safetyLines().size)
        screenshot("snapped")
    }
}
