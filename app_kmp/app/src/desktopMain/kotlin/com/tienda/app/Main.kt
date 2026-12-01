package com.tienda.app

import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import com.tienda.shared.AlmacenSesionEscritorio
import com.tienda.shared.crearTiendaDbEscritorio
import io.ktor.client.engine.cio.CIO
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File

fun main() = application {
    val carpeta = File(System.getProperty("user.home"), ".tienda").apply { mkdirs() }
    val db = crearTiendaDbEscritorio(File(carpeta, "tienda-local.db").path)
    val sesiones = AlmacenSesionEscritorio(File(carpeta, "sesion.dat"))
    val ensamblaje = Ensamblaje(db, sesiones, { CIO.create() }, CoroutineScope(SupervisorJob() + Dispatchers.IO))
    Window(onCloseRequest = ::exitApplication, title = "Mi Tienda") {
        TiendaCompose(
            crear = { url -> ensamblaje.obtener(url) },
            sesiones = sesiones,
            guardar = { nombre, contenido ->
                val descargas = File(System.getProperty("user.home"), "Downloads").apply { mkdirs() }
                File(descargas, nombre).apply { writeText(contenido, Charsets.UTF_8) }.absolutePath
            },
        )
    }
}
