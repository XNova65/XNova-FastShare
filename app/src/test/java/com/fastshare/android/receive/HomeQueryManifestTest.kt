package com.fastshare.android.receive

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/**
 * Android 11+ hides other apps unless the manifest asks to see them. Without a query for the home-screen intent the
 * launcher can't be found, so HomeDetector never knows the phone is on its home screen and the home effects never play.
 */
class HomeQueryManifestTest {
    private fun manifest(): File =
        listOf(File("src/main/AndroidManifest.xml"), File("app/src/main/AndroidManifest.xml")).first { it.exists() }

    @Test
    fun theManifestAsksToSeeTheHomeScreen() {
        val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(manifest())
        val ns = "http://schemas.android.com/apk/res/android"
        val queries = doc.getElementsByTagName("queries")
        var found = false
        for (q in 0 until queries.length) {
            val intents = (queries.item(q) as Element).getElementsByTagName("intent")
            for (i in 0 until intents.length) {
                val intent = intents.item(i) as Element
                fun has(tag: String, value: String): Boolean {
                    val nodes = intent.getElementsByTagName(tag)
                    return (0 until nodes.length).any { (nodes.item(it) as Element).getAttributeNS(ns, "name") == value }
                }
                if (has("action", "android.intent.action.MAIN") && has("category", "android.intent.category.HOME")) found = true
            }
        }
        assertTrue("AndroidManifest.xml needs <queries><intent> MAIN + HOME", found)
    }
}
