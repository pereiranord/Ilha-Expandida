package com.pereiranord.ilhadinamica

import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.padding
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.pereiranord.ilhadinamica.data.Prefs
import com.pereiranord.ilhadinamica.data.Settings
import com.pereiranord.ilhadinamica.ui.LocalNav
import com.pereiranord.ilhadinamica.ui.Nav
import com.pereiranord.ilhadinamica.ui.Route
import com.pereiranord.ilhadinamica.ui.screens.CalibrationScreen
import com.pereiranord.ilhadinamica.ui.screens.MainScreen
import com.pereiranord.ilhadinamica.ui.screens.PermissionsScreen
import com.pereiranord.ilhadinamica.ui.screens.WelcomeScreen
import com.pereiranord.ilhadinamica.ui.theme.IlhaTheme
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Renders the main screens to PNG files (build/outputs/roborazzi) for the README and progress reviews. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xxhdpi", application = android.app.Application::class)
class ScreenshotTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val out = System.getProperty("shots.dir") ?: "build/shots"

    @Before fun setup() {
        Prefs.init(rule.activity)
        Prefs.store.edit().clear().commit()
        rule.mainClock.autoAdvance = false
    }

    private fun shoot(name: String, lang: String = "pt", start: Route, clickTab: String? = null, advance: Long = 3200) {
        rule.setContent {
            IlhaTheme {
                CompositionLocalProvider(LocalNav provides Nav(start)) {
                    when (start) {
                        Route.Welcome -> WelcomeScreen()
                        is Route.Calibration -> CalibrationScreen(start.onboarding)
                        is Route.Permissions -> PermissionsScreen(start.onboarding)
                        Route.Player -> com.pereiranord.ilhadinamica.ui.screens.PlayerScreen()
                        else -> MainScreen()
                    }
                }
            }
        }
        rule.mainClock.advanceTimeBy(600)
        if (clickTab != null) { rule.onNodeWithText(clickTab).performClick(); rule.mainClock.advanceTimeBy(900) }
        rule.mainClock.advanceTimeBy(advance)
        rule.onRoot().captureRoboImage("$out/$name.png")
    }

    @Test @Config(qualifiers = "+pt") fun welcome() = shoot("01-boas-vindas", start = Route.Welcome)
    @Test @Config(qualifiers = "+pt") fun calibration() { Settings.calibrated.set(true); shoot("02-calibracao", start = Route.Calibration(true)) }
    @Test @Config(qualifiers = "+pt") fun permissions() = shoot("03-permissoes", start = Route.Permissions(true))
    @Test @Config(qualifiers = "+pt") fun home() = shoot("04-inicio", start = Route.Main, advance = 6000)
    @Test @Config(qualifiers = "+pt") fun island() = shoot("05-ilha", start = Route.Main, clickTab = "Ilha", advance = 9000)
    @Test @Config(qualifiers = "+pt") fun cards() = shoot("06-cartoes", start = Route.Main, clickTab = "Cartões")
    @Test @Config(qualifiers = "+pt") fun events() = shoot("07-eventos", start = Route.Main, clickTab = "Eventos")
    @Test @Config(qualifiers = "+pt") fun settings() = shoot("08-ajustes", start = Route.Main, clickTab = "Ajustes")
    @Test @Config(qualifiers = "+pt-night") fun light() { Settings.appTheme.set(com.pereiranord.ilhadinamica.data.AppTheme.LIGHT); shoot("09-tema-claro", start = Route.Main) }
    @Test @Config(qualifiers = "+pt") fun modes() {
        rule.setContent {
            IlhaTheme {
                androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.padding(8.dp), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp)) {
                    val ev = com.pereiranord.ilhadinamica.island.EventAlert(com.pereiranord.ilhadinamica.data.SystemEvent.CHARGING_ON, "Carregando", androidx.compose.material.icons.Icons.Rounded.Bolt, androidx.compose.ui.graphics.Color(0xFF5EE6A8), 0.68f, "68%")
                    val n = com.pereiranord.ilhadinamica.ui.components.Demo.notification("Chego às 7, pode ser?", "Ana", "Mensagens")
                    listOf(
                        com.pereiranord.ilhadinamica.island.ui.IslandMode.Alerting(ev) to 70,
                        com.pereiranord.ilhadinamica.island.ui.IslandMode.Compact(com.pereiranord.ilhadinamica.ui.components.Demo.media(), null, short = true) to 70,
                        com.pereiranord.ilhadinamica.island.ui.IslandMode.Compact(com.pereiranord.ilhadinamica.ui.components.Demo.media(), null) to 70,
                        com.pereiranord.ilhadinamica.island.ui.IslandMode.Alerting(n, compact = true) to 70,
                        com.pereiranord.ilhadinamica.island.ui.IslandMode.Alerting(n) to 200,
                        com.pereiranord.ilhadinamica.island.ui.IslandMode.Expanded(com.pereiranord.ilhadinamica.ui.components.Demo.media()) to 280,
                    ).forEach { (m, hh) -> com.pereiranord.ilhadinamica.ui.components.IslandPreview(height = hh, fixed = m, cycle = false) }
                }
            }
        }
        rule.mainClock.advanceTimeBy(3000)
        rule.onRoot().captureRoboImage("$out/11-modos.png")
    }
    @Test @Config(qualifiers = "+pt") fun player() { Settings.lyricsOnline.set(true); shoot("10-player-letras", start = Route.Player) }
}
