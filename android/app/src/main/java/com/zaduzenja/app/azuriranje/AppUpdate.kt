package com.zaduzenja.app.azuriranje

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONException
import org.json.JSONObject

/** Poslednji release sa GitHub-a: isti onaj koji čita Obtainium i link `latest/download/zaduzenja.apk`. */
internal const val UPDATE_RELEASES_API = "https://api.github.com/repos/Sogli031/zaduzenja/releases/latest"
private const val UPDATE_LATEST_PAGE = "https://github.com/Sogli031/zaduzenja/releases/latest"
private const val UPDATE_DOWNLOAD_BASE = "https://github.com/Sogli031/zaduzenja/releases/download/"
internal const val UPDATE_APK_NAME = "zaduzenja.apk"
internal const val UPDATE_APK_LINK = "https://github.com/Sogli031/zaduzenja/releases/latest/download/$UPDATE_APK_NAME"

private const val CONNECT_TIMEOUT_MS = 10_000
private const val READ_TIMEOUT_MS = 20_000
private const val MAX_NOTES_CHARS = 1_500

/** Novija verzija na GitHub-u: broj („1.2“), izmene iz release-a i adresa APK-a. */
internal data class AvailableUpdate(
    val version: String,
    val notes: String,
    val apkUrl: String,
    val apkSize: Long
)

/**
 * Iz odgovora GitHub API-ja (`releases/latest`) izvlači verziju i `zaduzenja.apk`; null ako nema
 * tog fajla ili je odgovor neispravan. Iz izmena se skida dodatak sa SHA otiscima, ako ga ima.
 */
internal fun parseLatestRelease(json: String): AvailableUpdate? = try {
    val release = JSONObject(json)
    val version = release.optString("tag_name").removePrefix("v").trim()
    val assets = release.optJSONArray("assets")
    val apk = (0 until (assets?.length() ?: 0))
        .mapNotNull { assets?.optJSONObject(it) }
        .firstOrNull { it.optString("name") == UPDATE_APK_NAME }
    val url = apk?.optString("browser_download_url").orEmpty()
    if (version.isEmpty() || !url.startsWith("https://")) {
        null
    } else {
        AvailableUpdate(
            version = version,
            notes = releaseNotesText(release.optString("body")),
            apkUrl = url,
            apkSize = apk?.optLong("size") ?: 0L
        )
    }
} catch (e: JSONException) {
    null
}

/** Izmene iz release-a bez markdown oznaka: „**“ se skida, „- “ na početku reda postaje „• “. */
internal fun releaseNotesText(body: String): String =
    body.substringBefore("SHA-256 APK-a")
        .replace("**", "")
        .lines()
        .joinToString("\n") { line -> if (line.startsWith("- ")) "• " + line.removePrefix("- ") else line }
        .trim()
        .take(MAX_NOTES_CHARS)

/** „1.10“ je novije od „1.9“: poredi se broj po broj, ne kao tekst. */
internal fun isNewerVersion(remote: String, current: String): Boolean {
    val a = versionParts(remote)
    val b = versionParts(current)
    if (a.isEmpty() || b.isEmpty()) return false
    for (i in 0 until maxOf(a.size, b.size)) {
        val x = a.getOrElse(i) { 0 }
        val y = b.getOrElse(i) { 0 }
        if (x != y) return x > y
    }
    return false
}

private fun versionParts(version: String): List<Int> =
    version.trim().removePrefix("v").split('.').map { it.toIntOrNull() ?: return emptyList() }

/** Ishod provere, da korisnik vidi razliku između „imaš najnoviju“ i „provera nije uspela“. */
internal sealed interface UpdateCheckResult {
    data class UpdateAvailable(val update: AvailableUpdate) : UpdateCheckResult
    data class UpToDate(val latestVersion: String) : UpdateCheckResult
    data object Failed : UpdateCheckResult
}

/**
 * Pita GitHub za poslednji release (van glavne niti). API dozvoljava 60 zahteva na sat po IP adresi,
 * a mobilni operateri dele IP adresu, pa kad API odbije, verzija se čita iz preusmerenja stranice
 * `releases/latest` (bez tog ograničenja).
 */
internal fun checkForAvailableUpdate(currentVersion: String): UpdateCheckResult {
    val latest = orNull(::latestRelease) ?: return UpdateCheckResult.Failed
    return if (isNewerVersion(latest.version, currentVersion)) {
        UpdateCheckResult.UpdateAvailable(latest)
    } else {
        UpdateCheckResult.UpToDate(latest.version)
    }
}

private fun orNull(fetch: () -> AvailableUpdate?): AvailableUpdate? = try {
    fetch()
} catch (e: IOException) {
    null
} catch (e: SecurityException) {
    null
}

/** Preusmerenje samo kad API odbije; objava bez APK-a pod pravim imenom se ne nudi. */
private fun latestRelease(): AvailableUpdate? = try {
    latestFromApi()
} catch (e: IOException) {
    latestFromRedirect()
}

private fun openConnection(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
    connectTimeout = CONNECT_TIMEOUT_MS
    readTimeout = READ_TIMEOUT_MS
}

private fun latestFromApi(): AvailableUpdate? {
    val connection = openConnection(UPDATE_RELEASES_API).apply {
        setRequestProperty("Accept", "application/vnd.github+json")
    }
    try {
        if (connection.responseCode != HttpURLConnection.HTTP_OK) throw IOException("HTTP ${connection.responseCode}")
        return parseLatestRelease(connection.inputStream.bufferedReader().use { it.readText() })
    } finally {
        connection.disconnect()
    }
}

private fun latestFromRedirect(): AvailableUpdate? {
    val connection = openConnection(UPDATE_LATEST_PAGE).apply {
        instanceFollowRedirects = false
        requestMethod = "HEAD"
    }
    try {
        connection.responseCode
        return updateFromLatestLocation(connection.getHeaderField("Location"))
    } finally {
        connection.disconnect()
    }
}

/** „…/releases/tag/v1.10“ → verzija 1.10 i adresa njenog APK-a; null za bilo šta drugo. */
internal fun updateFromLatestLocation(location: String?): AvailableUpdate? {
    val tag = location?.substringAfter("/releases/tag/", "")?.takeIf { it.matches(Regex("v?[0-9.]+")) }
        ?: return null
    return AvailableUpdate(
        version = tag.removePrefix("v"),
        notes = "",
        apkUrl = "$UPDATE_DOWNLOAD_BASE$tag/$UPDATE_APK_NAME",
        apkSize = 0L
    )
}
