package com.tienda.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.tienda.shared.crearTiendaDbAndroid
import io.ktor.client.engine.cio.CIO
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val db = crearTiendaDbAndroid(applicationContext)
        val ensamblaje = Ensamblaje(db, { CIO.create() }, CoroutineScope(SupervisorJob() + Dispatchers.IO))
        setContent {
            TiendaCompose { url -> ensamblaje.obtener(url) }
        }
    }
}
