package com.pereiranord.ilhadinamica.anim

import android.content.Context
import android.net.Uri
import com.pereiranord.ilhadinamica.data.BoolPref
import com.pereiranord.ilhadinamica.data.StringPref
import com.pereiranord.ilhadinamica.data.SystemEvent
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipInputStream

/**
 * Lottie animations the user imports from their own phone. Nothing ships inside the app: the files are copied
 * to the app's private folder and stay there. Each place that can show one (a notice, an activity) is a slot;
 * a slot points at one animation of the library, chosen automatically by name or by hand.
 */
object AnimPack {
    data class Anim(val id: String, val name: String)

    /** Places of the island that can play an animation, besides the [SystemEvent] notices. */
    const val CHARGING = "ONGOING_CHARGING"
    const val FLASHLIGHT = "ONGOING_FLASHLIGHT"
    const val TIMER = "ONGOING_TIMER"
    const val STOPWATCH = "ONGOING_STOPWATCH"
    val ongoingSlots = listOf(CHARGING, FLASHLIGHT, TIMER, STOPWATCH)

    val enabled = BoolPref("anim.enabled", true)
    val tint = BoolPref("anim.tint", true)
    val loop = BoolPref("anim.loop", true)

    /** Bumped on every change, so the island and the screens read the files again. */
    val version = MutableStateFlow(0)

    private val prefs = ConcurrentHashMap<String, StringPref>()
    fun pref(slot: String) = prefs.getOrPut(slot) { StringPref("anim.slot.$slot", "") }

    private lateinit var root: File
    private val lib get() = File(root, "lib")
    private val index get() = File(root, "index.tsv")
    @Volatile private var cache: List<Anim>? = null
    private val paths = ConcurrentHashMap<String, String>()

    fun init(ctx: Context) {
        root = File(ctx.filesDir, "anim")
    }

    fun library(): List<Anim> = cache ?: synchronized(this) {
        cache ?: runCatching {
            index.readLines().mapNotNull { l -> l.split('\t').takeIf { it.size == 2 }?.let { Anim(it[0], it[1]) } }
        }.getOrDefault(emptyList()).also { cache = it }
    }

    fun path(id: String): String = File(lib, "$id.json").absolutePath

    /** File of the animation for [slot], or null for the plain icon. */
    fun fileFor(slot: String): String? {
        if (!::root.isInitialized || !enabled.get()) return null
        val id = pref(slot).get()
        if (id.isEmpty()) return null
        return paths.getOrPut(id) { File(lib, "$id.json").takeIf { it.exists() }?.absolutePath ?: "" }.ifEmpty { null }
    }

    /** "Turned off" notices that share the animation of their "turned on" pair play it backwards. */
    fun reversed(slot: String): Boolean {
        if (!slot.endsWith("_OFF")) return false
        val on = slot.removeSuffix("_OFF") + "_ON"
        val id = pref(slot).get()
        return id.isNotEmpty() && id == pref(on).get()
    }

    fun changed() {
        cache = null
        paths.clear()
        version.value++
    }

    // ------------------------------------------------------------------ import

    /** Copies every Lottie animation found in [uri] (a .zip pack or one .json) into the library. Returns how many. */
    fun import(ctx: Context, uri: Uri): Int {
        val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return 0
        val fileName = uri.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast('.') ?: "anim"
        val found = LinkedHashMap<String, ByteArray>()
        var names = emptyMap<String, String>()
        if (bytes.size > 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) {
            ZipInputStream(bytes.inputStream()).use { z ->
                while (true) {
                    val e = z.nextEntry ?: break
                    val n = e.name.substringAfterLast('/')
                    if (e.isDirectory || n.startsWith(".")) continue
                    when {
                        n.endsWith(".csv", true) -> names = names + readCsvNames(z.readBytes().decodeToString())
                        n.endsWith(".json", true) -> {
                            val b = z.readBytes()
                            if (b.size < 4_000_000) found[n] = b
                        }
                    }
                }
            }
        } else {
            found["$fileName.json"] = bytes
        }
        lib.mkdirs()
        val known = library().associateBy { it.id }.toMutableMap()
        var count = 0
        for ((n, b) in found) {
            val json = runCatching { JSONObject(b.decodeToString()) }.getOrNull() ?: continue
            if (!json.has("layers") || !json.has("v")) continue // inventories and other json files
            val name = names[n] ?: json.optString("nm").ifBlank { n.substringBeforeLast('.') }
            val id = (n.substringBeforeLast('.') + "_" + name).lowercase().replace(Regex("[^a-z0-9_]+"), "_").trim('_').take(60)
            File(lib, "$id.json").writeBytes(b)
            known[id] = Anim(id, name.trim())
            count++
        }
        if (count == 0) return 0
        root.mkdirs()
        index.writeText(known.values.sortedBy { it.name.lowercase() }.joinToString("\n") { "${it.id}\t${it.name.replace('\t', ' ')}" })
        changed()
        autoAssign(onlyEmpty = true)
        return count
    }

    /** `json_file -> name` from an inventory table, when the pack has one. */
    private fun readCsvNames(csv: String): Map<String, String> {
        val lines = csv.lines().filter { it.isNotBlank() }
        if (lines.isEmpty()) return emptyMap()
        val head = lines[0].split(',')
        val f = head.indexOf("json_file")
        val n = head.indexOf("name")
        if (f < 0 || n < 0) return emptyMap()
        return lines.drop(1).mapNotNull { l ->
            val c = l.split(',')
            if (c.size > maxOf(f, n)) c[f].trim() to c[n].trim() else null
        }.toMap()
    }

    fun clear() {
        if (::root.isInitialized) root.deleteRecursively()
        (SystemEvent.entries.map { it.name } + ongoingSlots).forEach { pref(it).set("") }
        changed()
    }

    // ------------------------------------------------------------------ automatic choice

    /** Words looked for in the animation names, most wanted first. */
    private val rules: Map<String, List<String>> = buildMap {
        fun both(base: String, vararg w: String) { put("${base}_ON", w.toList()); put("${base}_OFF", w.toList()) }
        put("UNLOCKED", listOf("unlock_outlined", "unlock"))
        put("CHARGING_ON", listOf("anim_charging", "charge", "charging"))
        put("CHARGING_OFF", listOf("discharge", "cable"))
        put("BATTERY_LOW", listOf("anim_battery", "warning"))
        put("BATTERY_FULL", listOf("complete", "check"))
        both("SAVER", "battery_saving", "saving")
        both("WIFI", "anim_wifi", "wifi")
        both("VPN", "anim_vpn", "vpn")
        both("HEADPHONES", "anim_headphones", "headphones")
        put("HEADPHONES_BATTERY", listOf("anim_battery", "battery"))
        both("BLUETOOTH", "bluetooth")
        both("AIRPLANE", "anim_airplane", "airplane")
        both("LOCATION", "location_on", "location")
        put("RINGER", listOf("normal_sound", "volume_mode", "sound"))
        both("DND", "anim_dnd", "dnd")
        put("ADAPTIVE_BRIGHTNESS", listOf("brightness_auto", "bright"))
        put("DARK_THEME", listOf("night_theme", "theme"))
        both("ROTATION", "anim_rotate", "rotat")
        both("USB", "anim_usb", "usb")
        both("HOTSPOT", "anim_hotspot", "hotspot")
        put(CHARGING, listOf("anim_charging", "charge"))
        put(FLASHLIGHT, listOf("flashlight"))
        put(TIMER, listOf("anim_timer", "hourglass", "timer"))
        put(STOPWATCH, listOf("anim_stopwatch", "stopwatch"))
    }

    fun autoAssign(onlyEmpty: Boolean) {
        val all = library()
        val norm = all.map { it to it.name.lowercase().replace(' ', '_') }
        for ((slot, words) in rules) {
            val p = pref(slot)
            if (onlyEmpty && p.get().isNotEmpty() && File(lib, "${p.get()}.json").exists()) continue
            val pick = words.firstNotNullOfOrNull { w ->
                norm.filter { it.second.contains(w) }
                    .minWithOrNull(compareBy<Pair<Anim, String>>({ !it.second.startsWith("anim_") }, { !it.second.contains("outline") }, { it.second.length }))
            }
            p.set(pick?.first?.id ?: "")
        }
        changed()
    }
}
