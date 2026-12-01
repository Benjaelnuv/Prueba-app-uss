package com.tienda.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.tienda.shared.AlmacenSesionAndroid
import com.tienda.shared.crearTiendaDbAndroid
import io.ktor.client.engine.cio.CIO
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class MainActivity : ComponentActivity() {
    private lateinit var ensamblaje: Ensamblaje
    private lateinit var monitor: MonitorRed

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val db = crearTiendaDbAndroid(applicationContext)
        val sesiones = AlmacenSesionAndroid(applicationContext)
        ensamblaje = Ensamblaje(db, sesiones, { CIO.create() }, CoroutineScope(SupervisorJob() + Dispatchers.IO))
        monitor = MonitorRed(applicationContext) { ensamblaje.despertarSincronizacion() }
        setContent {
            TiendaCompose(
                crear = { url -> ensamblaje.obtener(url) },
                sesiones = sesiones,
            )
        }
    }

    override fun onStart() {
        super.onStart()
        monitor.iniciar()
    }

    override fun onStop() {
        monitor.detener()
        super.onStop()
    }
}
