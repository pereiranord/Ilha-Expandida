package com.pereiranord.ilhadinamica

import android.app.Application
import com.pereiranord.ilhadinamica.data.Prefs
import com.pereiranord.ilhadinamica.island.IslandFeedback

class IlhaApp : Application() {
    override fun onCreate() {
        super.onCreate()
        com.pereiranord.ilhadinamica.util.Diag.init(this)
        Prefs.init(this)
        com.pereiranord.ilhadinamica.anim.AnimPack.init(this)
        afterUpdate()
        migrate()
        IslandFeedback.init(this)
    }

    /**
     * First start after an update: empties the app's caches, as "Clear cache" in Android settings does.
     * Graphics caches left by the previous version (shaders in code_cache) could freeze the island until
     * the cache was cleared by hand. Runs before anything is drawn.
     */
    private fun afterUpdate() {
        val s = com.pereiranord.ilhadinamica.data.Settings
        val now = BuildConfig.VERSION_CODE
        val last = s.lastVersionCode.get()
        if (last == now) return
        if (last != 0) runCatching {
            cacheDir.listFiles()?.forEach { it.deleteRecursively() }
            codeCacheDir.listFiles()?.forEach { it.deleteRecursively() }
            com.pereiranord.ilhadinamica.util.Diag.log("atualizado de $last para $now: caches limpos")
        }
        s.lastVersionCode.set(now)
    }

    /** 0.1.2: the old look (see-through glass, colour glow, wide compact pill) gives way to the new defaults. */
    private fun migrate() {
        val s = com.pereiranord.ilhadinamica.data.Settings
        if (s.migration.get() < 105 && s.expandedWidth.get() == 360f) s.expandedWidth.set(400f)
        if (s.migration.get() >= 102) { s.migration.set(maxOf(s.migration.get(), 105)); return }
        if (s.effect.get() == com.pereiranord.ilhadinamica.data.IslandEffect.GLOW) s.effect.set(com.pereiranord.ilhadinamica.data.IslandEffect.NONE)
        if (s.glassTint.get() < 0.75f) s.glassTint.set(0.75f)
        if (s.compactWidth.get() == 210f) s.compactWidth.set(176f)
        s.entryColorFlash.set(false)
        s.migration.set(105)
    }
}
