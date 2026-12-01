package com.tienda.app

import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import com.tienda.shared.crearTiendaDbEscritorio
import io.ktor.client.engine.cio.CIO
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File

fun main() = application {
    val archivo = File(System.getProperty("user.home"), "tienda-local.db").path
    val db = crearTiendaDbEscritorio(archivo)
    val ensamblaje = Ensamblaje(db, { CIO.create() }, CoroutineScope(SupervisorJob() + Dispatchers.IO))
    Window(onCloseRequest = ::exitApplication, title = "Mi Tienda") {
        TiendaCompose { url -> ensamblaje.obtener(url) }
    }
}
