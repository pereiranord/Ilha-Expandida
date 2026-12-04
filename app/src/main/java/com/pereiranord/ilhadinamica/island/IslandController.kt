package com.pereiranord.ilhadinamica.island

import android.os.Handler
import android.os.Looper
import com.pereiranord.ilhadinamica.data.CardType
import com.pereiranord.ilhadinamica.data.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.Calendar

/** What the phone is doing right now, as far as the island cares. */
data class Environment(
    val fullscreen: Boolean = false,
    val landscape: Boolean = false,
    val locked: Boolean = false,
    val screenOn: Boolean = true,
    val foregroundPkg: String? = null,
    val batteryLevel: Int = 100,
    val charging: Boolean = false,
    val powerSave: Boolean = false,
    val cameraInUse: Boolean = false,
    val micInUse: Boolean = false,
)

/**
 * Single source of truth of the island. Sources (system events, notifications, media sessions) push here;
 * the island windows read from here. Everything runs on the main thread.
 */
object IslandController {
    private val main = Handler(Looper.getMainLooper())

    private val _ongoing = MutableStateFlow<Map<String, Ongoing>>(emptyMap())
    val ongoing: StateFlow<Map<String, Ongoing>> = _ongoing.asStateFlow()

    private val queue = ArrayDeque<IslandAlert>()
    private val _alert = MutableStateFlow<IslandAlert?>(null)
    val alert: StateFlow<IslandAlert?> = _alert.asStateFlow()

    private val _expanded = MutableStateFlow(false)
    val expanded: StateFlow<Boolean> = _expanded.asStateFlow()

    /**
     * Resting size of an ongoing activity: true = short (the camera plus one icon on each side), false =
     * standard (text on both sides of the camera). Something new opens expanded, then standard, then short.
     */
    private val _short = MutableStateFlow(true)
    val short: StateFlow<Boolean> = _short.asStateFlow()
    private val toShort = Runnable { if (Settings.restingShort.get()) _short.value = true }

    /** A notification that finished its full view shows small for a moment before it goes. */
    private val _alertCompact = MutableStateFlow(false)
    val alertCompact: StateFlow<Boolean> = _alertCompact.asStateFlow()

    /** Activities the user swiped away (up); a tap on the camera brings them back. */
    private val _dismissed = MutableStateFlow<Set<String>>(emptySet())
    val dismissed: StateFlow<Set<String>> = _dismissed.asStateFlow()

    private val _selected = MutableStateFlow(0)
    val selected: StateFlow<Int> = _selected.asStateFlow()

    private val _hiddenUntil = MutableStateFlow(0L)
    val hiddenUntil: StateFlow<Long> = _hiddenUntil.asStateFlow()

    private val _env = MutableStateFlow(Environment())
    val env: StateFlow<Environment> = _env.asStateFlow()

    /** Bumped whenever settings change, so the island redraws with the new look. */
    private val _settingsVersion = MutableStateFlow(0)
    val settingsVersion: StateFlow<Int> = _settingsVersion.asStateFlow()

    /** Set while the user types a quick reply, so the alert does not time out under their fingers. */
    @Volatile var holdAlert = false
        set(v) { field = v; if (!v) scheduleAlertEnd() }

    private val endAlert = Runnable {
        val a = _alert.value
        if (a is NotificationAlert && !_alertCompact.value && Settings.notifShrink.get()) {
            // expanded -> small, then gone
            _alertCompact.value = true
            main.postDelayed(endAlertNow, 2600)
        } else nextAlert()
    }
    private val endAlertNow = Runnable { nextAlert() }

    /** Standard size for a moment, then short. */
    private fun standardThenShort() {
        main.removeCallbacks(toShort)
        _short.value = false
        main.postDelayed(toShort, 2600)
    }

    fun settingsChanged() = main.post { _settingsVersion.update { it + 1 } }

    fun updateEnv(block: (Environment) -> Environment) = main.post { _env.update(block) }

    fun setOngoing(item: Ongoing) = main.post {
        val old = _ongoing.value[item.key]
        _ongoing.update { it + (item.key to item) }
        if (Settings.peekOnStart.get() && peekWorthy(old, item)) peek(item)
        else if (old == null && !_expanded.value) standardThenShort()
    }

    /** True while the island is open only because something just started (it closes by itself). */
    private var peeking = false
    private val endPeek = Runnable { if (peeking) { peeking = false; _expanded.value = false; standardThenShort() } }

    /** Music that starts or changes track, a call, a timer, a route, a download or the charger: worth a look. */
    private fun peekWorthy(old: Ongoing?, new: Ongoing): Boolean = when (new) {
        is MediaOngoing -> new.playing && (old !is MediaOngoing || old.trackId != new.trackId) &&
            android.os.SystemClock.elapsedRealtime() - lastMediaPeek > 8000
        is FlashlightOngoing -> false
        else -> old == null
    }

    /** Opens the island on [item] for a few seconds, then it shrinks back to the compact pill, like on iOS. */
    private var lastMediaPeek = 0L

    private fun peek(item: Ongoing) {
        if (_alert.value != null || (_expanded.value && !peeking)) return
        if (item is MediaOngoing) lastMediaPeek = android.os.SystemClock.elapsedRealtime()
        val list = visibleOngoing()
        val i = list.indexOfFirst { it.key == item.key }
        if (i < 0) return
        _selected.value = i
        peeking = true
        _expanded.value = true
        main.removeCallbacks(endPeek)
        main.postDelayed(endPeek, if (item is MediaOngoing) 3200L else 2600L)
    }

    fun removeOngoing(key: String) = main.post {
        _ongoing.update { it - key }
        if (key in _dismissed.value) _dismissed.update { it - key }
        if (_ongoing.value.isEmpty()) _expanded.value = false
    }

    fun removeOngoingWhere(predicate: (Ongoing) -> Boolean) = main.post {
        _ongoing.update { m -> m.filterValues { !predicate(it) } }
    }

    /** Shows an alert now, or after the current one. Notifications replace an alert of the same key. */
    fun alert(a: IslandAlert) = main.post {
        if (!Settings.enabled.get()) return@post
        if (inQuietHours() && a !is VolumeAlert && a !is SliderAlert && a !is ShortcutsAlert) return@post
        val cur = _alert.value
        when {
            cur == null -> show(a)
            cur.sameSlot(a) -> show(a)
            a is VolumeAlert || a is SliderAlert || a is ShortcutsAlert -> show(a)
            else -> {
                queue.removeAll { it.sameSlot(a) }
                if (queue.size < 6) queue.addLast(a)
            }
        }
    }

    /** A notification was removed by its app: drop it from the island too. */
    fun dismissNotification(key: String) = main.post {
        queue.removeAll { it is NotificationAlert && it.key == key }
        val cur = _alert.value
        if (cur is NotificationAlert && cur.key == key) nextAlert()
    }

    fun dismissAlert() = main.post { holdAlert = false; nextAlert() }

    fun setExpanded(value: Boolean) = main.post {
        peeking = false
        main.removeCallbacks(endPeek)
        val v = value && visibleOngoing().isNotEmpty()
        main.removeCallbacks(autoCollapse)
        if (v) main.postDelayed(autoCollapse, 12_000)
        if (_expanded.value && !v) standardThenShort()
        if (_expanded.value != v) com.pereiranord.ilhadinamica.util.Diag.log("ilha ${if (v) "aberta" else "recolhida"}")
        _expanded.value = v
    }

    /** An island the user opened closes by itself after 12 s without being touched, like on iOS. */
    private val autoCollapse = Runnable { if (_expanded.value) { _expanded.value = false; standardThenShort(); com.pereiranord.ilhadinamica.util.Diag.log("ilha recolhida sozinha") } }

    /** Any touch on the open island (buttons, seek bar...) restarts the auto-close countdown. */
    fun touched() = main.post { if (_expanded.value && !peeking) { main.removeCallbacks(autoCollapse); main.postDelayed(autoCollapse, 12_000) } }

    /** Tap on the island: opens it; during the automatic peek, keeps it open; when open, closes it. */
    fun toggleExpanded() = main.post {
        val open = if (peeking) true else !_expanded.value
        peeking = false
        main.removeCallbacks(endPeek)
        val was = _expanded.value
        _expanded.value = open && visibleOngoing().isNotEmpty()
        if (was && !_expanded.value) standardThenShort()
        main.removeCallbacks(autoCollapse)
        if (_expanded.value) main.postDelayed(autoCollapse, 12_000)
        com.pereiranord.ilhadinamica.util.Diag.log("toque: ilha ${if (_expanded.value) "aberta" else "recolhida"}")
    }

    fun nextCard(step: Int = 1) = main.post {
        val n = visibleOngoing().size
        if (n > 1) _selected.value = ((_selected.value + step) % n + n) % n
    }

    fun hideFor(ms: Long) = main.post {
        _hiddenUntil.value = System.currentTimeMillis() + ms
        _expanded.value = false
        main.postDelayed({ _hiddenUntil.value = 0 }, ms)
    }

    /** Ongoing activities the user turned on, in the order they chose. */
    fun visibleOngoing(map: Map<String, Ongoing> = _ongoing.value): List<Ongoing> {
        val order = Settings.cardOrder()
        val enabled = Settings.cardsEnabled.get()
        val gone = _dismissed.value
        return map.values
            .filter { it.type.name in enabled && it.key !in gone }
            .sortedBy { order.indexOf(it.type).let { i -> if (i < 0) 99 else i } }
    }

    /** Swipe up on the island: this activity leaves until the camera is tapped. */
    fun dismissOngoing(key: String) = main.post {
        _dismissed.update { it + key }
        if (visibleOngoing().isEmpty()) _expanded.value = false
        com.pereiranord.ilhadinamica.util.Diag.log("atividade escondida: $key")
    }

    /** Tap on the camera after a swipe: everything swiped away comes back (short). */
    fun restoreDismissed(): Boolean {
        if (_dismissed.value.isEmpty()) return false
        main.post { _dismissed.value = emptySet(); standardThenShort() }
        return true
    }

    /** Tap on a notification shown small: back to its full view. */
    fun expandAlert() = main.post {
        main.removeCallbacks(endAlertNow)
        _alertCompact.value = false
        scheduleAlertEnd()
    }

    private fun show(a: IslandAlert) {
        main.removeCallbacks(endAlert)
        main.removeCallbacks(endAlertNow)
        _alertCompact.value = false
        _alert.value = a
        IslandFeedback.onAlert(a)
        scheduleAlertEnd()
    }

    private fun scheduleAlertEnd() {
        main.removeCallbacks(endAlert)
        val a = _alert.value ?: return
        if (holdAlert || a.durationMs <= 0) return
        main.postDelayed(endAlert, a.durationMs)
    }

    private fun nextAlert() {
        main.removeCallbacks(endAlert)
        main.removeCallbacks(endAlertNow)
        _alertCompact.value = false
        val next = queue.removeFirstOrNull()
        if (next != null) show(next) else _alert.value = null
    }

    private fun IslandAlert.sameSlot(other: IslandAlert): Boolean = when {
        this is NotificationAlert && other is NotificationAlert -> key == other.key
        this is EventAlert && other is EventAlert -> event != null && event.category == other.event?.category
        else -> this::class == other::class && this !is NotificationAlert
    }

    fun inQuietHours(): Boolean {
        if (!Settings.quietHours.get()) return false
        val c = Calendar.getInstance()
        val now = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
        val s = Settings.quietStart.get()
        val e = Settings.quietEnd.get()
        return if (s <= e) now in s until e else now >= s || now < e
    }

    /** Economy mode: the island drops live blur and effects when the battery is low or saver is on. */
    fun economyActive(env: Environment = _env.value): Boolean =
        Settings.economyMode.get() && (env.powerSave || (!env.charging && env.batteryLevel <= Settings.economyThreshold.get()))

    fun hasCard(type: CardType) = _ongoing.value.values.any { it.type == type }
}
