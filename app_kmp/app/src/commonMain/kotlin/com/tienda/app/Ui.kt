package com.tienda.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import com.tienda.shared.ResultadoAccion
import com.tienda.shared.TiendaApp
import com.tienda.shared.sesion.AlmacenSesion
import com.tienda.shared.sync.Motivo
import kotlinx.coroutines.launch

/** Guarda un archivo generado (CSV) y devuelve dónde quedó. Lo provee cada plataforma. */
typealias GuardarArchivo = (nombre: String, contenido: String) -> String

/** Sesión activa en la UI. */
class Sesion(val app: TiendaApp, val rol: String, val email: String, val url: String)

/** Datos para prellenar el login (servidor y correo de la última sesión). */
class Prefill(val url: String, val email: String)

private data class Pestana(val nombre: String, val solo: String? = null)

@Composable
fun TiendaCompose(crear: (String) -> TiendaApp, sesiones: AlmacenSesion, guardar: GuardarArchivo) {
    TemaTienda {
        var sesion by remember { mutableStateOf<Sesion?>(null) }
        var inicio by remember { mutableStateOf(true) }
        var prefill by remember { mutableStateOf(Prefill("http://localhost:8000", "")) }

        // Arranque: sesión guardada => entrar sin pedir la clave otra vez.
        LaunchedEffect(Unit) {
            sesiones.leer()?.let { guardada ->
                prefill = Prefill(guardada.url, guardada.email)
                val app = crear(guardada.url)
                if (app.restaurarSesion() != null) {
                    sesion = Sesion(app, guardada.rol, guardada.email, guardada.url)
                }
            }
            inicio = false
        }

        val actual = sesion
        when {
            inicio -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally) { CircularProgressIndicator() }
            actual == null -> PantallaLogin(crear, prefill) { sesion = it }
            else -> PantallaPrincipal(actual, guardar, alSalir = { p -> prefill = p; sesion = null })
        }
    }
}

@Composable
private fun PantallaLogin(crear: (String) -> TiendaApp, prefill: Prefill, alEntrar: (Sesion) -> Unit) {
    val scope = rememberCoroutineScope()
    var url by remember(prefill) { mutableStateOf(prefill.url) }
    var email by remember(prefill) { mutableStateOf(prefill.email) }
    var clave by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var cargando by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally) {
        LogoTienda(96)
        Text("Mi Tienda", fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Text("Ventas rurales, incluso sin internet", color = Gris)
        Spacer(Modifier.size(16.dp))
        OutlinedTextField(url, { url = it }, label = { Text("Servidor") }, modifier = Modifier.fillMaxWidth(),
            supportingText = { Text("En el celular use la IP de su PC, ej. http://192.168.1.20:8000") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), singleLine = true)
        OutlinedTextField(email, { email = it }, label = { Text("Correo") }, modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), singleLine = true)
        OutlinedTextField(clave, { clave = it }, label = { Text("Contraseña") }, modifier = Modifier.fillMaxWidth(),
            visualTransformation = PasswordVisualTransformation(), singleLine = true)
        ErrorLinea(error)
        Spacer(Modifier.size(12.dp))
        Button(
            onClick = {
                cargando = true; error = null
                scope.launch {
                    val app = crear(url.trim())
                    try {
                        val r = app.iniciarSesion(email.trim(), clave)
                        alEntrar(Sesion(app, r.rol, email.trim(), url.trim()))
                    } catch (e: Exception) {
                        error = mensajeAmigable(e)
                    } finally {
                        cargando = false
                    }
                }
            },
            enabled = !cargando && email.isNotBlank() && clave.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (cargando) CircularProgressIndicator(Modifier.size(18.dp)) else Text("Entrar")
        }
    }
}

/** Mensajes legibles para el usuario (sin códigos técnicos). */
fun mensajeAmigable(e: Exception): String = when {
    e.message?.contains("HTTP 429") == true ->
        "Demasiados intentos fallidos. Espere unos minutos antes de volver a intentar."
    e.message?.contains("Usuario desactivado") == true ->
        "Su acceso está desactivado. Contacte al dueño de su local."
    e.message?.contains("HTTP 401") == true || e.message?.contains("HTTP 403") == true ->
        "Correo o contraseña incorrectos, o el local está suspendido"
    e.message?.contains("Sin conexión") == true -> "No hay conexión con el servidor. Revise la dirección."
    else -> e.message ?: "Error inesperado"
}

@Composable
private fun PantallaPrincipal(sesion: Sesion, guardar: GuardarArchivo, alSalir: (Prefill) -> Unit) {
    val app = sesion.app
    val scope = rememberCoroutineScope()
    var pestana by remember { mutableStateOf(0) }
    val estado by app.estadoSync.collectAsState()
    var confirmarSalida by remember { mutableStateOf(false) }
    val esDueno = sesion.rol == "dueno"

    val pestanas = buildList {
        add(Pestana("Venta"))
        add(Pestana("Encargos"))
        add(Pestana("Inventario"))
        add(Pestana("Fiados"))
        if (esDueno) {
            add(Pestana("Ventas"))
            add(Pestana("Métricas"))
            add(Pestana("Caja"))
            add(Pestana("Recetas"))
            add(Pestana("Exportar"))
            add(Pestana("Equipo"))
        }
        add(Pestana("Menú"))
    }
    val indice = pestana.coerceIn(0, pestanas.lastIndex)

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().background(Verde).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            LogoTienda(32)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("Mi Tienda · ${sesion.email}", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                Text(estado.etiqueta, color = Color.White, fontSize = 12.sp)
            }
            TextButton(onClick = { confirmarSalida = true }) { Text("Salir", color = Color.White) }
        }
        ScrollableTabRow(selectedTabIndex = indice, edgePadding = 4.dp) {
            pestanas.forEachIndexed { i, p ->
                Tab(selected = i == indice, onClick = { pestana = i }, text = { Text(p.nombre, fontSize = 13.sp) })
            }
        }
        when (pestanas[indice].nombre) {
            "Venta" -> PantallaVenta(app)
            "Encargos" -> PantallaEncargos(app)
            "Inventario" -> PantallaInventario(app, esDueno)
            "Fiados" -> PantallaFiados(app)
            "Ventas" -> PantallaVentas(app)
            "Métricas" -> PantallaMetricas(app)
            "Caja" -> PantallaCaja(app)
            "Recetas" -> PantallaRecetas(app)
            "Exportar" -> PantallaExportar(app, guardar)
            "Equipo" -> PantallaEquipo(app)
            else -> PantallaMenu(app, esDueno)
        }
    }

    if (estado.motivo == Motivo.SESION_EXPIRADA) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Sesión expirada") },
            text = { Text("Sus ${estado.pendientes} operaciones pendientes siguen guardadas en este equipo. Ingrese de nuevo para enviarlas.") },
            confirmButton = { Button(onClick = { alSalir(Prefill(sesion.url, sesion.email)) }) { Text("Reingresar") } },
        )
    }
    if (confirmarSalida) {
        AlertDialog(
            onDismissRequest = { confirmarSalida = false },
            title = { Text("Cerrar sesión") },
            text = {
                Text(if (estado.pendientes > 0)
                    "Tiene ${estado.pendientes} operaciones sin enviar. Quedan guardadas en este equipo y se enviarán al volver a ingresar con esta cuenta."
                else "¿Desea cerrar la sesión de este equipo?")
            },
            confirmButton = {
                Button(onClick = {
                    confirmarSalida = false
                    val prefill = Prefill(sesion.url, sesion.email)
                    scope.launch { app.cerrarSesion(); alSalir(prefill) }
                }) { Text("Cerrar sesión") }
            },
            dismissButton = { OutlinedButton(onClick = { confirmarSalida = false }) { Text("Cancelar") } },
        )
    }
}

/** Aviso claro tras cada acción: éxito, guardado en el equipo, conflicto 409 o rechazo. */
@Composable
fun AvisoAccion(resultado: ResultadoAccion?) {
    if (resultado == null) return
    val color = when (resultado) {
        is ResultadoAccion.Sincronizada -> Verde
        is ResultadoAccion.Pendiente -> Ambar
        is ResultadoAccion.Conflicto, is ResultadoAccion.Rechazada -> Terracota
    }
    Franja(resultado.texto, color)
}

/** Resultado que no debe limpiar el formulario (se corrige y se reintenta). */
fun ResultadoAccion.esReintentable(): Boolean = this is ResultadoAccion.Conflicto || this is ResultadoAccion.Rechazada
