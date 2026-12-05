package dev.reixaforge.cardsnx

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import dev.reixaforge.cardsnx.ui.AppViewModel
import dev.reixaforge.cardsnx.ui.CardsApp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // Always dark: light status and navigation bar icons over our own background.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        application.graph // built here, on the main thread, before anything is shown
        val factory = viewModelFactory {
            initializer {
                val g = application.graph
                AppViewModel(g.pairing, g.connection, g.repository, g.icons, g.keeper::repaired, g.updates, g.files, g.usb.status, g.online)
            }
        }
        val vm = ViewModelProvider(this, factory)[AppViewModel::class.java]
        setContent { CardsApp(vm) }
    }
}
