package com.pereiranord.ilhadinamica.ui.screens

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.FlashlightOn
import androidx.compose.material.icons.rounded.FormatColorFill
import androidx.compose.material.icons.rounded.HourglassTop
import androidx.compose.material.icons.rounded.Loop
import androidx.compose.material.icons.rounded.Animation
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pereiranord.ilhadinamica.R
import com.pereiranord.ilhadinamica.anim.AnimIcon
import com.pereiranord.ilhadinamica.anim.AnimPack
import com.pereiranord.ilhadinamica.anim.LottieFile
import com.pereiranord.ilhadinamica.data.SystemEvent
import com.pereiranord.ilhadinamica.data.state
import com.pereiranord.ilhadinamica.ui.components.GhostButton
import com.pereiranord.ilhadinamica.ui.components.GlassField
import com.pereiranord.ilhadinamica.ui.components.GlassScaffold
import com.pereiranord.ilhadinamica.ui.components.LocalSheet
import com.pereiranord.ilhadinamica.ui.components.NavRow
import com.pereiranord.ilhadinamica.ui.components.RowDivider
import com.pereiranord.ilhadinamica.ui.components.SectionTitle
import com.pereiranord.ilhadinamica.ui.components.SettingRow
import com.pereiranord.ilhadinamica.ui.components.SettingsGroup
import com.pereiranord.ilhadinamica.ui.components.SwitchRow
import com.pereiranord.ilhadinamica.ui.theme.LocalIlha
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class Slot(val key: String, val title: Int, val icon: ImageVector, val tint: Color, val loop: Boolean)

private val ongoing = listOf(
    Slot(AnimPack.CHARGING, R.string.anim_slot_charging, Icons.Rounded.Bolt, Color(0xFF5EE6A8), true),
    Slot(AnimPack.FLASHLIGHT, R.string.anim_slot_flash, Icons.Rounded.FlashlightOn, Color(0xFFFFE08A), false),
    Slot(AnimPack.TIMER, R.string.anim_slot_timer, Icons.Rounded.HourglassTop, Color(0xFFFFC46B), true),
    Slot(AnimPack.STOPWATCH, R.string.anim_slot_stopwatch, Icons.Rounded.Timer, Color(0xFFFFC46B), true),
)

@Composable
fun AnimationsScreen() {
    val ctx = LocalContext.current
    val c = LocalIlha.current
    val sheet = LocalSheet.current
    val scope = rememberCoroutineScope()
    val v by AnimPack.version.collectAsState()
    val count = remember(v) { AnimPack.library().size }
    var busy by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            val n = withContext(Dispatchers.IO) { runCatching { AnimPack.import(ctx, uri) }.getOrDefault(0) }
            busy = false
            Toast.makeText(ctx, if (n > 0) ctx.getString(R.string.anim_imported, n) else ctx.getString(R.string.anim_import_fail), Toast.LENGTH_LONG).show()
        }
    }
    val slots = remember {
        ongoing + SystemEvent.entries.map { Slot(it.name, it.title, it.icon, it.tint, false) }
    }
    GlassScaffold(stringResource(R.string.anim_title), subtitle = stringResource(R.string.anim_d)) {
        item(key = "pack") {
            var on by AnimPack.enabled.state()
            var tint by AnimPack.tint.state()
            var loop by AnimPack.loop.state()
            SettingsGroup {
                NavRow(stringResource(R.string.anim_import), stringResource(R.string.anim_import_d), Icons.Rounded.FileOpen, Color(0xFF6FD3FF),
                    value = if (busy) "…" else null) {
                    if (!busy) pick.launch(arrayOf("application/zip", "application/json", "application/octet-stream", "text/plain"))
                }
                RowDivider()
                SettingRow(if (count > 0) stringResource(R.string.anim_count, count) else stringResource(R.string.anim_none), icon = Icons.Rounded.Animation, tint = c.accent)
                if (count > 0) {
                    RowDivider()
                    SwitchRow(stringResource(R.string.anim_use), on, { on = it; AnimPack.changed() }, stringResource(R.string.anim_use_d), Icons.Rounded.AutoAwesome)
                    RowDivider()
                    SwitchRow(stringResource(R.string.anim_tint), tint, { tint = it; AnimPack.changed() }, stringResource(R.string.anim_tint_d), Icons.Rounded.FormatColorFill)
                    RowDivider()
                    SwitchRow(stringResource(R.string.anim_loop), loop, { loop = it; AnimPack.changed() }, stringResource(R.string.anim_loop_d), Icons.Rounded.Loop)
                    RowDivider()
                    NavRow(stringResource(R.string.anim_auto), stringResource(R.string.anim_reverse), Icons.Rounded.AutoAwesome) { AnimPack.autoAssign(onlyEmpty = false) }
                    RowDivider()
                    NavRow(stringResource(R.string.anim_clear), null, Icons.Rounded.DeleteSweep, Color(0xFFFF6B7A)) {
                        AnimPack.clear()
                        Toast.makeText(ctx, R.string.done, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
        if (count > 0) {
            item(key = "slotsTitle") { SectionTitle(stringResource(R.string.anim_slots)) }
            slots.chunked(6).forEachIndexed { i, chunk ->
                item(key = "slots$i") {
                    SettingsGroup {
                        chunk.forEachIndexed { j, s ->
                            val name = remember(v, s.key) {
                                val id = AnimPack.pref(s.key).get()
                                AnimPack.library().firstOrNull { it.id == id }?.name
                            }
                            SettingRow(stringResource(s.title), summary = name ?: stringResource(R.string.anim_default_icon), onClick = {
                                sheet.show { AnimPicker(s) { sheet.hide() } }
                            }) {
                                Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(s.tint.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                                    androidx.compose.runtime.key(v) { AnimIcon(s.key, s.icon, s.tint, 28.dp, iconSize = 22.dp, loop = true) }
                                }
                            }
                            if (j < chunk.lastIndex) RowDivider()
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                }
            }
        }
    }
}

@Composable
private fun AnimPicker(slot: Slot, done: () -> Unit) {
    val c = LocalIlha.current
    var q by remember { mutableStateOf("") }
    val all = remember { AnimPack.library() }
    val current = remember { AnimPack.pref(slot.key).get() }
    val list = remember(q) { if (q.isBlank()) all else all.filter { it.name.contains(q.trim(), ignoreCase = true) } }
    Text(stringResource(R.string.anim_pick), style = MaterialTheme.typography.titleLarge, color = c.fg)
    Text(stringResource(slot.title), style = MaterialTheme.typography.bodyMedium, color = c.fg2)
    Spacer(Modifier.height(10.dp))
    GlassField(q, { q = it }, placeholder = stringResource(R.string.anim_search))
    Spacer(Modifier.height(10.dp))
    GhostButton(stringResource(R.string.anim_default_icon), Modifier.fillMaxWidth(), slot.icon) {
        AnimPack.pref(slot.key).set("")
        AnimPack.changed()
        done()
    }
    Spacer(Modifier.height(10.dp))
    LazyVerticalGrid(
        GridCells.Adaptive(76.dp),
        Modifier.fillMaxWidth().height(420.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(list, key = { it.id }) { a ->
            val selected = a.id == current
            Column(
                Modifier.clip(RoundedCornerShape(16.dp))
                    .background(if (selected) slot.tint.copy(alpha = 0.18f) else c.fg.copy(alpha = 0.06f))
                    .border(1.dp, if (selected) slot.tint else Color.Transparent, RoundedCornerShape(16.dp))
                    .clickable {
                        AnimPack.pref(slot.key).set(a.id)
                        AnimPack.changed()
                        done()
                    }
                    .padding(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(Modifier.fillMaxWidth().aspectRatio(1.4f), contentAlignment = Alignment.Center) {
                    LottieFile(AnimPack.path(a.id), slot.tint.takeIf { AnimPack.tint.get() }, 34.dp, loop = true) {
                        Icon(slot.icon, null, Modifier.size(20.dp), tint = c.fg3)
                    }
                }
                Text(a.name.removePrefix("anim_").removePrefix("animation_").replace('_', ' '), color = c.fg2, fontSize = 10.sp, maxLines = 2,
                    overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, lineHeight = 12.sp)
            }
        }
    }
}
