package com.fastshare.android.update

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/** The Android file of a release: where to download it, how big it is, and its SHA-256 when GitHub states one. */
data class ApkAsset(val url: String, val size: Long, val sha256: String?)

/**
 * A published FastShare release. [apk] is null when the release has no Android file. [profiles] are its optional
 * compile profiles ("FastShare.dm" for Android 12 and later, "FastShare-api28.dm" for Android 9 to 11), keyed by the
 * lowest Android version each is for: installed with the app, they let Android compile it at install so it runs fast at once.
 */
data class Release(val version: String, val notes: String, val pageUrl: String?, val apk: ApkAsset?,
    val profiles: Map<Int, ApkAsset> = emptyMap())

/** Reads GitHub's "latest release" answer and decides what counts as newer. Pure logic, no network. */
object Releases {
    private const val DAY_MILLIS = 24L * 60 * 60 * 1000
    private val json = Json { ignoreUnknownKeys = true }

    /** The release in GitHub's JSON, or null for anything else (an error page, a draft, a test release). */
    fun parse(text: String): Release? = runCatching {
        val root = json.parseToJsonElement(text).jsonObject
        if (root.flag("draft") || root.flag("prerelease")) return null
        val tag = root.text("tag_name") ?: return null
        val assets = root["assets"]?.jsonArray?.map { it.jsonObject }.orEmpty()
        val apk = assets.firstOrNull { it.text("name")?.endsWith(".apk", ignoreCase = true) == true }?.let(::trusted)
        val profiles = buildMap {
            assets.firstOrNull { it.text("name") == PROFILE }?.let(::trusted)?.let { put(31, it) }
            assets.firstOrNull { it.text("name") == PROFILE_API28 }?.let(::trusted)?.let { put(28, it) }
        }
        Release(tag.removePrefix("v").removePrefix("V"), root.text("body").orEmpty().trim(), root.text("html_url"), apk, profiles)
    }.getOrNull()

    /** The compile profile to install with the app on Android [sdk], or null when there is none for it. */
    fun profileFor(release: Release, sdk: Int): ApkAsset? =
        release.profiles.filterKeys { it <= sdk && (it >= 31 || sdk <= 30) }.maxByOrNull { it.key }?.value

    private const val PROFILE = "FastShare.dm"
    private const val PROFILE_API28 = "FastShare-api28.dm"

    /** A download from GitHub's own host over HTTPS only, with its size and SHA-256 when GitHub states one. */
    private fun trusted(asset: JsonObject): ApkAsset? {
        val url = asset.text("browser_download_url") ?: return null
        if (!url.startsWith("https://github.com/") && !url.startsWith("https://objects.githubusercontent.com/")) return null
        return ApkAsset(url, asset.text("size")?.toLongOrNull() ?: 0L,
            asset.text("digest")?.removePrefix("sha256:")?.lowercase()?.takeIf { it.matches(Regex("[0-9a-f]{64}")) })
    }

    /** Whether [candidate] is a later version than [current]: 1.10 is after 1.9, and 1.1.0 is after 1.1.0-beta. */
    fun isNewer(current: String, candidate: String): Boolean {
        val a = parts(current) ?: return false
        val b = parts(candidate) ?: return false
        for (i in 0 until maxOf(a.first.size, b.first.size)) {
            val x = a.first.getOrElse(i) { 0 }
            val y = b.first.getOrElse(i) { 0 }
            if (x != y) return y > x
        }
        // Same numbers: a final release is newer than a pre-release of it.
        return a.second && !b.second
    }

    /** At most one automatic check a day. A clock set back counts as due. */
    fun dueForCheck(lastCheckMillis: Long, nowMillis: Long): Boolean =
        nowMillis < lastCheckMillis || nowMillis - lastCheckMillis >= DAY_MILLIS

    /** The numbers of a version and whether it is a pre-release ("-beta"), or null when it isn't a version. */
    private fun parts(version: String): Pair<List<Int>, Boolean>? {
        val clean = version.trim().removePrefix("v").removePrefix("V")
        val main = clean.substringBefore('-')
        val numbers = main.split('.').map { it.toIntOrNull() ?: return null }
        if (numbers.isEmpty()) return null
        return numbers to clean.contains('-')
    }

    private fun JsonObject.text(name: String): String? = (this[name] as? JsonPrimitive)?.takeIf { it.isString || it.content != "null" }?.content
    private fun JsonObject.flag(name: String): Boolean = (this[name] as? JsonPrimitive)?.content == "true"
}
