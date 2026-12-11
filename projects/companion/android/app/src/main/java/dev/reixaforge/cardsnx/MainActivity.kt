package dev.reixaforge.cardsnx

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import dev.reixaforge.cardsnx.alerts.StayConnectedPrefs
import dev.reixaforge.cardsnx.alerts.StayConnectedService
import dev.reixaforge.cardsnx.ui.AppViewModel
import dev.reixaforge.cardsnx.ui.CardsApp
import dev.reixaforge.cardsnx.ui.theme.AppTheme
import dev.reixaforge.cardsnx.ui.theme.Cards
import dev.reixaforge.cardsnx.ui.theme.ThemePrefs
import dev.reixaforge.cardsnx.ui.theme.palette

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        Cards.theme = ThemePrefs.load(this)
        applyBars(Cards.theme)
        super.onCreate(savedInstanceState)
        application.graph // built here, on the main thread, before anything is shown
        // "Stay connected" (Settings): its service starts with the app (Android lets it from here).
        if (StayConnectedPrefs.load(this)) StayConnectedService.apply(this, true)
        val factory = viewModelFactory {
            initializer {
                val g = application.graph
                AppViewModel(g.pairing, g.connection, g.repository, g.icons, g.keeper::repaired, g.updates, g.files, g.usb.status, g.online)
            }
        }
        val vm = ViewModelProvider(this, factory)[AppViewModel::class.java]
        setContent {
            val theme = Cards.theme
            LaunchedEffect(theme) { applyBars(theme) }
            CardsApp(vm)
        }
    }

    /** Transparent bars over our own background: light icons on Halo's night, dark ones on Paper. */
    private fun applyBars(theme: AppTheme) {
        val style = if (theme.palette().dark) {
            SystemBarStyle.dark(Color.TRANSPARENT)
        } else {
            SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        }
        enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
        // Behind the first frame and any gap while a screen changes.
        window.setBackgroundDrawable(ColorDrawable(theme.palette().night.toArgb()))
    }
}
