package com.nuvio.tv.launcher

import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.File

internal data class IconPack(val pkg: String, val name: String)
internal data class PackIndex(val pkg: String, val icons: List<String>, val targets: Map<String,String>) {
    fun match(tile: TvTile): String? {
        if (tile.pkg.isEmpty()) return null
        return tile.keys().firstNotNullOfOrNull { targets[fullComponent(it)] } ?: targets[tile.pkg]
    }
}

internal fun fullComponent(raw: String): String {
    val text = raw.trim().removePrefix("ComponentInfo{").removeSuffix("}")
    val pkg = text.substringBefore('/')
    val activity = text.substringAfter('/', "")
    return when {
        activity.isBlank() -> pkg
        activity.startsWith('.') -> "$pkg/$pkg$activity"
        else -> text
    }
}

internal fun Context.iconPacks(): List<IconPack> {
    val pm = packageManager
    return listOf("com.novalauncher.THEME", "org.adw.launcher.THEMES", "org.adw.launcher.icons.ACTION_PICK_ICON",
        "ginlemon.smartlauncher.THEMES").flatMap { pm.queryIntentActivities(Intent(it), 0) }
        .distinctBy { it.activityInfo.packageName }.map { info ->
            IconPack(info.activityInfo.packageName, info.activityInfo.applicationInfo.loadLabel(pm).toString())
        }.sortedBy { it.name.lowercase() }
}

// Read resources only. No code or provider from the icon APK is loaded into ReSeq.
internal fun Context.packIndex(pkg: String): PackIndex {
    val names = linkedSetOf<String>()
    val targets = mutableMapOf<String,String>()
    val resources = runCatching { packageManager.getResourcesForApplication(pkg) }.getOrNull()
        ?: return PackIndex(pkg, emptyList(), emptyMap())
    val validName = Regex("[a-zA-Z0-9_]{1,160}")
    fun parse(parser: XmlPullParser) {
        var events = 0
        while (++events < 120000 && parser.next() != XmlPullParser.END_DOCUMENT && names.size < 20000) {
            if (parser.eventType != XmlPullParser.START_TAG || parser.name != "item") continue
            val name = parser.getAttributeValue(null, "drawable")?.substringAfterLast('/') ?: continue
            if (!validName.matches(name)) continue
            names.add(name)
            val component = parser.getAttributeValue(null, "component") ?: continue
            val key = fullComponent(component)
            if (key.isNotBlank() && !key.startsWith('/')) targets.putIfAbsent(key, name)
        }
    }
    for (file in listOf("appfilter", "drawable")) {
        val id = resources.getIdentifier(file, "xml", pkg)
        if (id != 0) runCatching { resources.getXml(id).use { parse(it) } }
        runCatching {
            resources.assets.open("$file.xml").use { stream ->
                parse(Xml.newPullParser().apply { setInput(stream, "UTF-8") })
            }
        }
    }
    val existing = names.filter { resources.iconId(pkg, it) != 0 }
    val allowed = existing.toHashSet()
    val mapped = targets.filterValues { it in allowed }
    // Permit an activity rename only when the pack has one unambiguous icon for the package.
    val aliases = mapped.entries.groupBy { it.key.substringBefore('/') }.mapNotNull { (app, entries) ->
        entries.map { it.value }.distinct().singleOrNull()?.let { app to it }
    }.toMap()
    return PackIndex(pkg, existing, aliases + mapped)
}

private fun Resources.iconId(pkg: String, name: String): Int =
    getIdentifier(name, "drawable", pkg).takeIf { it != 0 } ?: getIdentifier(name, "mipmap", pkg)

internal fun Context.packDrawable(pkg: String, name: String) = runCatching {
    val res = packageManager.getResourcesForApplication(pkg)
    res.getDrawable(res.iconId(pkg, name), null)
}.getOrNull()

private fun Context.pictureFile(name: String): File? =
    if (Regex("art[a-zA-Z0-9_-]+[.]png").matches(name)) File(noBackupFilesDir, name) else null

internal fun Context.saveIcon(profile: Int, tile: TvTile, value: String?) {
    val key = "art.$profile.${tile.id}"
    val old = tvPrefs.getString(key, null)
    tvPrefs.edit().putString(key, value).apply()
    if (old != null && old != value) pictureFile(old)?.delete()
}

internal fun Context.importIcon(uri: Uri, profile: Int, tile: TvTile) {
    require(uri.scheme == "content")
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    val side = maxOf(bounds.outHeight, bounds.outWidth)
    require(side in 1..32768)
    val options = BitmapFactory.Options().apply { while (side / inSampleSize.coerceAtLeast(1) > 1024) inSampleSize = inSampleSize.coerceAtLeast(1) * 2 }
    val bitmap = requireNotNull(contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) })
    val file = File.createTempFile("art", ".png", noBackupFilesDir)
    try {
        file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        saveIcon(profile, tile, file.name)
    } catch (e: Exception) {
        file.delete()
        throw e
    } finally {
        bitmap.recycle()
    }
}

internal fun Context.customArtwork(tile: TvTile, override: String?, pack: PackIndex?): Any? {
    if (override == "original") return null
    if (override != null) {
        pictureFile(override)?.takeIf { it.isFile }?.let { return it }
        if ('/' in override) packDrawable(override.substringBefore('/'),override.substringAfter('/'))?.let { return it }
    }
    return pack?.match(tile)?.let { packDrawable(pack.pkg, it) }
}
