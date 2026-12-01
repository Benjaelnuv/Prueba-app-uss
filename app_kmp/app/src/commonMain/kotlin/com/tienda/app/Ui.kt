package com.tienda.app

import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tienda.shared.TiendaApp
import com.tienda.shared.dominio.Almuerzo
import com.tienda.shared.dominio.DeudaFiado
import com.tienda.shared.dominio.Dinero
import com.tienda.shared.dominio.ResumenFinanciero
import com.tienda.shared.red.EncargoResumen
import com.tienda.shared.sync.EstadoSync
import com.tienda.shared.sync.OperacionOutbox
import com.tienda.shared.sync.EstadoOperacion
import kotlinx.coroutines.launch

private val Verde = Color(0xFF2E7D5B)
private val Crema = Color(0xFFFFF8EE)
private val Terracota = Color(0xFFB5542D)

/** Punto de entrada compartido por Android y escritorio. `crear` construye la fachada para una URL. */
@Composable
fun TiendaCompose(crear: (String) -> TiendaApp) {
    MaterialTheme(colorScheme = lightColorScheme(primary = Verde, secondary = Terracota, background = Crema)) {
        var sesion by remember { mutableStateOf<Sesion?>(null) }
        val actual = sesion
        if (actual == null) {
            PantallaLogin(crear) { sesion = it }
        } else {
            PantallaPrincipal(actual) { sesion = null }
        }
    }
}

class Sesion(val app: TiendaApp, val rol: String, val local: String)

@Composable
fun LogoTienda(tamano: Int = 36) {
    Canvas(Modifier.size(tamano.dp)) {
        drawCircle(Verde)
        // plato con tapa: el símbolo del almuerzo
        drawArc(Crema, startAngle = 180f, sweepAngle = 180f, useCenter = true,
            topLeft = Offset(size.width * 0.2f, size.height * 0.35f),
            size = Size(size.width * 0.6f, size.height * 0.5f))
        drawCircle(Terracota, radius = size.width * 0.07f, center = Offset(size.width * 0.5f, size.height * 0.25f))
    }
}

@Composable
private fun PantallaLogin(crear: (String) -> TiendaApp, alEntrar: (Sesion) -> Unit) {
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf("http://localhost:8000") }
    var email by remember { mutableStateOf("") }
    var clave by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var cargando by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally) {
        LogoTienda(72)
        Text("Mi Tienda", fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Text("Ventas rurales, incluso sin internet", color = Terracota)
        Spacer(Modifier.size(16.dp))
        OutlinedTextField(url, { url = it }, label = { Text("Servidor") }, modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
        OutlinedTextField(email, { email = it }, label = { Text("Correo") }, modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
        OutlinedTextField(clave, { clave = it }, label = { Text("Contraseña") }, modifier = Modifier.fillMaxWidth(),
            visualTransformation = PasswordVisualTransformation())
        error?.let { Text(it, color = Terracota) }
        Spacer(Modifier.size(12.dp))
        Button(
            onClick = {
                cargando = true; error = null
                scope.launch {
                    val app = crear(url.trim())
                    try {
                        val r = app.iniciarSesion(email.trim(), clave)
                        alEntrar(Sesion(app, r.rol, r.localId ?: "-"))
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

private fun mensajeAmigable(e: Exception): String = when {
    e.message?.contains("HTTP 401") == true || e.message?.contains("HTTP 403") == true ->
        "Correo o contraseña incorrectos, o el local está suspendido"
    e.message?.contains("Sin conexión") == true -> "No hay conexión con el servidor. Revise la dirección."
    else -> e.message ?: "Error inesperado"
}

@Composable
private fun PantallaPrincipal(sesion: Sesion, cerrarSesion: () -> Unit) {
    var pestana by remember { mutableStateOf(0) }
    val estado by sesion.app.estadoSync.collectAsState()
    val pestanas = if (sesion.rol == "dueno") listOf("Venta", "Encargos", "Fiados", "Métricas")
                   else listOf("Venta", "Encargos", "Fiados")

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().background(Verde).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            LogoTienda(28)
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text("Mi Tienda", color = Color.White, fontWeight = FontWeight.Bold)
                Text(etiquetaSync(estado), color = Color.White, fontSize = 12.sp)
            }
            TextButton(onClick = cerrarSesion) { Text("Salir", color = Color.White) }
        }
        Row(Modifier.fillMaxWidth()) {
            pestanas.forEachIndexed { i, nombre ->
                TextButton(onClick = { pestana = i }, modifier = Modifier.weight(1f)) {
                    Text(nombre, fontWeight = if (i == pestana) FontWeight.Bold else FontWeight.Normal)
                }
            }
        }
        when (pestanas[pestana]) {
            "Venta" -> PantallaVenta(sesion.app)
            "Encargos" -> PantallaEncargos(sesion.app)
            "Fiados" -> PantallaFiados(sesion.app)
            else -> PantallaMetricas(sesion.app)
        }
    }
}

/** Etiqueta visible: "Sincronizado", "Pendiente (N)" o "Sin conexión". */
fun etiquetaSync(e: EstadoSync): String = e.etiqueta

@Composable
private fun PantallaVenta(app: TiendaApp) {
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf<List<Almuerzo>>(emptyList()) }
    var cantidades by remember { mutableStateOf(mapOf<Long, Int>()) }
    var medio by remember { mutableStateOf("efectivo") }
    var cliente by remember { mutableStateOf("") }
    var aviso by remember { mutableStateOf<String?>(null) }

    LaunchedRefresh {
        menu = try { app.almuerzos() } catch (_: Exception) { app.menuLocal() }
    }
    val total = menu.filter { (cantidades[it.id] ?: 0) > 0 }
        .fold(Dinero.CERO) { acc, a -> acc + a.precio * (cantidades[a.id] ?: 0) }

    Column(Modifier.fillMaxSize().padding(12.dp)) {
        LazyColumn(Modifier.weight(1f)) {
            items(menu) { plato ->
                Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(plato.nombre, fontWeight = FontWeight.SemiBold)
                            Text("${plato.precio.formatoClp()} · quedan ${plato.porciones}")
                        }
                        OutlinedButton(onClick = { cantidades = cantidades.restar(plato.id) }) { Text("−") }
                        Text("  ${cantidades[plato.id] ?: 0}  ")
                        Button(onClick = { cantidades = cantidades.sumar(plato.id) }) { Text("+") }
                    }
                }
            }
        }
        OutlinedTextField(cliente, { cliente = it }, label = { Text("Cliente (opcional)") }, modifier = Modifier.fillMaxWidth())
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            listOf("efectivo", "transferencia", "tarjeta", "fiado").forEach { m ->
                OutlinedButton(onClick = { medio = m }) { Text(if (m == medio) "✔ $m" else m, fontSize = 12.sp) }
            }
        }
        aviso?.let { Text(it, color = Verde) }
        Button(
            onClick = {
                val items = cantidades.filterValues { it > 0 }
                scope.launch {
                    app.registrarVenta(items, medio, cliente)
                    val r = app.sincronizar()
                    aviso = when {
                        r.motivo != null -> "Venta guardada en el celular. Se enviará al recuperar conexión."
                        else -> "Venta registrada: ${total.formatoClp()}"
                    }
                    cantidades = emptyMap(); cliente = ""
                }
            },
            enabled = cantidades.values.any { it > 0 },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Registrar venta · ${total.formatoClp()}") }
    }
}

@Composable
private fun PantallaEncargos(app: TiendaApp) {
    val scope = rememberCoroutineScope()
    var encargos by remember { mutableStateOf<List<EncargoResumen>>(emptyList()) }
    var recientes by remember { mutableStateOf<List<OperacionOutbox>>(emptyList()) }
    var recarga by remember { mutableStateOf(0) }

    LaunchedRefresh(recarga) {
        encargos = try { app.encargos("pendiente") } catch (_: Exception) { emptyList() }
        recientes = app.operacionesRecientes(5)
    }

    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Text("Encargos pendientes", fontWeight = FontWeight.Bold)
        LazyColumn(Modifier.weight(1f)) {
            items(encargos) { e ->
                Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Column(Modifier.padding(12.dp)) {
                        Text("${e.clienteNombre} · ${e.modalidad}", fontWeight = FontWeight.SemiBold)
                        Text("Retiro: ${e.horaRetiro.take(16).replace('T', ' ')}")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                scope.launch { app.entregarEncargo(e.id, "efectivo"); app.sincronizar(); recarga++ }
                            }) { Text("Entregar") }
                            OutlinedButton(onClick = {
                                scope.launch { app.cancelarEncargo(e.id); app.sincronizar(); recarga++ }
                            }) { Text("Cancelar") }
                        }
                    }
                }
            }
        }
        Text("Últimas operaciones", fontWeight = FontWeight.Bold)
        recientes.forEach { op -> Text(textoOperacion(op), fontSize = 13.sp) }
        TextButton(onClick = { scope.launch { app.sincronizar(); recarga++ } }) { Text("Sincronizar ahora") }
    }
}

/** Mensajes explícitos para cada estado de la cola (idempotencia y conflictos). */
fun textoOperacion(op: OperacionOutbox): String = when (op.estado) {
    EstadoOperacion.PENDIENTE -> "⏳ ${op.tipo}: pendiente de envío"
    EstadoOperacion.SINCRONIZADA ->
        if (op.mensaje != null) "✔ ${op.tipo}: ${op.mensaje}" else "✔ ${op.tipo}: sincronizada"
    EstadoOperacion.CONFLICTO -> "⚠ ${op.tipo}: conflicto, no se reenvió. ${op.mensaje ?: ""}"
    EstadoOperacion.RECHAZADA -> "✖ ${op.tipo}: rechazada. ${op.mensaje ?: ""}"
}

@Composable
private fun PantallaFiados(app: TiendaApp) {
    val scope = rememberCoroutineScope()
    var deudas by remember { mutableStateOf<List<DeudaFiado>>(emptyList()) }
    var montoPorVenta by remember { mutableStateOf(mapOf<Long, String>()) }
    var recarga by remember { mutableStateOf(0) }
    LaunchedRefresh(recarga) { deudas = try { app.fiados() } catch (_: Exception) { emptyList() } }

    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Text("Fiados por cobrar", fontWeight = FontWeight.Bold)
        LazyColumn(Modifier.weight(1f)) {
            items(deudas) { d ->
                Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Column(Modifier.padding(12.dp)) {
                        Text("${d.cliente} · saldo ${d.saldo.formatoClp()}", fontWeight = FontWeight.SemiBold)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(montoPorVenta[d.ventaId] ?: "", { v ->
                                montoPorVenta = montoPorVenta + (d.ventaId to v)
                            }, label = { Text("Monto") }, modifier = Modifier.weight(1f),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                            Spacer(Modifier.width(8.dp))
                            Button(onClick = {
                                val monto = Dinero.parseOrNull(montoPorVenta[d.ventaId])
                                if (monto != null && monto.centavos > 0) scope.launch {
                                    app.pagarFiado(d.ventaId, monto, "efectivo")
                                    app.sincronizar(); recarga++
                                }
                            }) { Text("Cobrar") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PantallaMetricas(app: TiendaApp) {
    val scope = rememberCoroutineScope()
    var periodo by remember { mutableStateOf("mes") }
    var resumen by remember { mutableStateOf<ResumenFinanciero?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var texto by remember { mutableStateOf<String?>(null) }
    val portapapeles = LocalClipboardManager.current

    LaunchedRefresh(periodo) {
        resumen = null
        try { resumen = app.metricas(periodo); error = null } catch (e: Exception) { error = mensajeAmigable(e) }
    }

    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("dia" to "Día", "semana" to "Semana", "mes" to "Mes", "trimestre" to "Trimestre").forEach { (clave, nombre) ->
                OutlinedButton(onClick = { periodo = clave }) { Text(if (periodo == clave) "● $nombre" else nombre, fontSize = 12.sp) }
            }
        }
        error?.let { Text(it, color = Terracota) }
        val r = resumen
        if (r == null && error == null) CircularProgressIndicator()
        if (r != null) {
            Text("${r.periodo} · ${r.zonaHoraria}${if (r.enCurso) " · en curso" else ""}", fontSize = 12.sp)
            Tarjeta("Ingresos", r.ingresos.formatoClp())
            Tarjeta("Cobrado en el período", r.cobrado.formatoClp())
            Tarjeta("Fiado generado en el período", r.fiadoGenerado.formatoClp())
            Tarjeta("Cartera pendiente a la fecha", r.carteraPendiente.formatoClp())
            Tarjeta("Costos (insumos + mermas)", r.costos.formatoClp())
            Tarjeta("Ganancia neta", r.gananciaNeta.formatoClp() + (r.margenPct?.let { " · margen $it%" } ?: ""))
            Text("Ranking de rentabilidad", fontWeight = FontWeight.Bold)
            r.ranking.take(5).forEach { item ->
                Text("${item.nombre}: ganancia ${item.ganancia.formatoClp()}", fontSize = 13.sp)
            }
        }
        Spacer(Modifier.size(8.dp))
        Button(onClick = {
            scope.launch { texto = try { app.textoWhatsapp() } catch (e: Exception) { mensajeAmigable(e) } }
        }, modifier = Modifier.fillMaxWidth()) { Text("Menú del día para WhatsApp") }
        texto?.let { contenido ->
            AlertDialog(
                onDismissRequest = { texto = null },
                title = { Text("Menú del día") },
                text = { Text(contenido) },
                confirmButton = {
                    TextButton(onClick = { portapapeles.setText(AnnotatedString(contenido)); texto = null }) { Text("Copiar") }
                },
                dismissButton = { TextButton(onClick = { texto = null }) { Text("Cerrar") } },
            )
        }
    }
}

@Composable
private fun Tarjeta(titulo: String, valor: String) {
    Card(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Column(Modifier.padding(10.dp)) {
            Text(titulo, fontSize = 12.sp)
            Text(valor, fontWeight = FontWeight.Bold, fontSize = 18.sp)
        }
    }
}

// --- utilidades de UI ---

private fun Map<Long, Int>.sumar(id: Long): Map<Long, Int> = this + (id to ((this[id] ?: 0) + 1))
private fun Map<Long, Int>.restar(id: Long): Map<Long, Int> {
    val nuevo = (this[id] ?: 0) - 1
    return if (nuevo <= 0) this - id else this + (id to nuevo)
}

/** Ejecuta `bloque` al entrar a la pantalla y cada vez que cambie `clave`. */
@Composable
private fun LaunchedRefresh(clave: Any? = Unit, bloque: suspend () -> Unit) {
    LaunchedEffect(clave) { bloque() }
}
