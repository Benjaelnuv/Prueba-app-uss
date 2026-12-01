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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tienda.shared.ResultadoAccion
import com.tienda.shared.TiendaApp
import com.tienda.shared.dominio.Almuerzo
import com.tienda.shared.dominio.DeudaFiado
import com.tienda.shared.dominio.Dinero
import com.tienda.shared.dominio.Milesimas
import com.tienda.shared.dominio.ResumenFinanciero
import com.tienda.shared.red.EncargoResumen
import com.tienda.shared.red.StockDto
import com.tienda.shared.sesion.AlmacenSesion
import com.tienda.shared.sync.EstadoOperacion
import com.tienda.shared.sync.EstadoSync
import com.tienda.shared.sync.Motivo
import com.tienda.shared.sync.ahoraEpochMs
import com.tienda.shared.sync.isoUtc
import kotlinx.coroutines.launch

private val Verde = Color(0xFF2E7D5B)
private val Crema = Color(0xFFFFF8EE)
private val Terracota = Color(0xFFB5542D)
private val Ambar = Color(0xFFB7791F)

/** Sesión activa en la UI. */
class Sesion(val app: TiendaApp, val rol: String, val email: String, val url: String)

/** Datos para prellenar el login (servidor y correo de la última sesión). */
class Prefill(val url: String, val email: String)

@Composable
fun TiendaCompose(crear: (String) -> TiendaApp, sesiones: AlmacenSesion) {
    MaterialTheme(colorScheme = lightColorScheme(primary = Verde, secondary = Terracota, background = Crema)) {
        var sesion by remember { mutableStateOf<Sesion?>(null) }
        var inicio by remember { mutableStateOf(true) }
        var prefill by remember { mutableStateOf(Prefill("http://localhost:8000", "")) }

        // Arranque: si hay sesión guardada, entrar directo sin pedir la clave otra vez.
        LaunchedEffect(Unit) {
            sesiones.leer()?.let { guardada ->
                prefill = Prefill(guardada.url, guardada.email)
                val app = crear(guardada.url)
                app.restaurarSesion()
                sesion = Sesion(app, guardada.rol, guardada.email, guardada.url)
            }
            inicio = false
        }

        val actual = sesion
        when {
            inicio -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally) { CircularProgressIndicator() }
            actual == null -> PantallaLogin(crear, prefill) { sesion = it }
            else -> PantallaPrincipal(actual,
                alSalir = { p -> prefill = p; sesion = null })
        }
    }
}

@Composable
fun LogoTienda(tamano: Int = 36) {
    Canvas(Modifier.size(tamano.dp)) {
        drawCircle(Verde)
        drawArc(Crema, startAngle = 180f, sweepAngle = 180f, useCenter = true,
            topLeft = Offset(size.width * 0.2f, size.height * 0.35f),
            size = Size(size.width * 0.6f, size.height * 0.5f))
        drawCircle(Terracota, radius = size.width * 0.07f, center = Offset(size.width * 0.5f, size.height * 0.25f))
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

private fun mensajeAmigable(e: Exception): String = when {
    e.message?.contains("HTTP 401") == true || e.message?.contains("HTTP 403") == true ->
        "Correo o contraseña incorrectos, o el local está suspendido"
    e.message?.contains("Sin conexión") == true -> "No hay conexión con el servidor. Revise la dirección."
    else -> e.message ?: "Error inesperado"
}

@Composable
private fun PantallaPrincipal(sesion: Sesion, alSalir: (Prefill) -> Unit) {
    val app = sesion.app
    var pestana by remember { mutableStateOf(0) }
    val estado by app.estadoSync.collectAsState()
    var confirmarSalida by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val pestanas = if (sesion.rol == "dueno") listOf("Venta", "Encargos", "Inventario", "Fiados", "Métricas")
                   else listOf("Venta", "Encargos", "Inventario", "Fiados")

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().background(Verde).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            LogoTienda(28)
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text("Mi Tienda", color = Color.White, fontWeight = FontWeight.Bold)
                Text(estado.etiqueta, color = Color.White, fontSize = 12.sp)
            }
            TextButton(onClick = { confirmarSalida = true }) { Text("Salir", color = Color.White) }
        }
        Row(Modifier.fillMaxWidth()) {
            pestanas.forEachIndexed { i, nombre ->
                TextButton(onClick = { pestana = i }, modifier = Modifier.weight(1f)) {
                    Text(nombre, fontSize = 12.sp, fontWeight = if (i == pestana) FontWeight.Bold else FontWeight.Normal)
                }
            }
        }
        when (pestanas[pestana]) {
            "Venta" -> PantallaVenta(app)
            "Encargos" -> PantallaEncargos(app)
            "Inventario" -> PantallaInventario(app, sesion.rol == "dueno")
            "Fiados" -> PantallaFiados(app)
            else -> PantallaMetricas(app)
        }
    }

    if (estado.motivo == Motivo.SESION_EXPIRADA) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Sesión expirada") },
            text = { Text("Sus operaciones pendientes (${estado.pendientes}) siguen guardadas en este equipo. Ingrese de nuevo para enviarlas.") },
            confirmButton = { Button(onClick = { alSalir(Prefill(sesion.url, sesion.email)) }) { Text("Reingresar") } },
        )
    }
    if (confirmarSalida) {
        AlertDialog(
            onDismissRequest = { confirmarSalida = false },
            title = { Text("Cerrar sesión") },
            text = {
                Text(if (estado.pendientes > 0)
                    "Hay ${estado.pendientes} operaciones sin enviar. Quedan guardadas en este equipo y se enviarán al volver a ingresar."
                else "¿Desea cerrar la sesión de este equipo?")
            },
            confirmButton = {
                Button(onClick = {
                    confirmarSalida = false
                    val prefill = Prefill(sesion.url, sesion.email)
                    scope.launch { app.cerrarSesion(); alSalir(prefill) }
                }) { Text("Cerrar sesión") }
            },
            dismissButton = { TextButton(onClick = { confirmarSalida = false }) { Text("Cancelar") } },
        )
    }
}

/** Aviso claro tras cada acción: éxito, guardado en el equipo, conflicto 409 o rechazo. */
@Composable
private fun AvisoAccion(resultado: ResultadoAccion?) {
    if (resultado == null) return
    val color = when (resultado) {
        is ResultadoAccion.Sincronizada -> Verde
        is ResultadoAccion.Pendiente -> Ambar
        is ResultadoAccion.Conflicto, is ResultadoAccion.Rechazada -> Terracota
    }
    Text(resultado.texto, color = color, fontWeight = FontWeight.SemiBold, fontSize = 13.sp,
        modifier = Modifier.padding(vertical = 4.dp))
}

@Composable
private fun PantallaVenta(app: TiendaApp) {
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf<List<Almuerzo>>(emptyList()) }
    var cantidades by remember { mutableStateOf(mapOf<Long, Int>()) }
    var medio by remember { mutableStateOf("efectivo") }
    var cliente by remember { mutableStateOf("") }
    var aviso by remember { mutableStateOf<ResultadoAccion?>(null) }

    LaunchedEffect(Unit) {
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
        if (menu.isEmpty()) Text("Sin menú cargado. Conéctese una vez para descargarlo.", fontSize = 13.sp)
        OutlinedTextField(cliente, { cliente = it }, label = { Text("Cliente (opcional)") }, modifier = Modifier.fillMaxWidth())
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            listOf("efectivo", "transferencia", "tarjeta", "fiado").forEach { m ->
                OutlinedButton(onClick = { medio = m }) { Text(if (m == medio) "✔ $m" else m, fontSize = 12.sp) }
            }
        }
        AvisoAccion(aviso)
        Button(
            onClick = {
                val items = cantidades.filterValues { it > 0 }
                scope.launch {
                    val uuid = app.registrarVenta(items, medio, cliente)
                    val r = app.enviarYResumir(uuid)
                    aviso = r
                    if (r !is ResultadoAccion.Conflicto && r !is ResultadoAccion.Rechazada) {
                        cantidades = emptyMap(); cliente = ""
                    }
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
    var menu by remember { mutableStateOf<List<Almuerzo>>(emptyList()) }
    var creando by remember { mutableStateOf(false) }
    var recarga by remember { mutableStateOf(0) }
    var aviso by remember { mutableStateOf<ResultadoAccion?>(null) }

    LaunchedEffect(recarga) {
        encargos = try { app.encargos("pendiente") } catch (_: Exception) { emptyList() }
        menu = try { app.almuerzos() } catch (_: Exception) { app.menuLocal() }
    }

    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Encargos pendientes", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Button(onClick = { creando = !creando }) { Text(if (creando) "Cerrar" else "Nuevo encargo") }
        }
        AvisoAccion(aviso)
        if (creando) {
            NuevoEncargo(app, menu) { resultado ->
                aviso = resultado
                if (resultado !is ResultadoAccion.Conflicto && resultado !is ResultadoAccion.Rechazada) creando = false
                recarga++
            }
        }
        LazyColumn(Modifier.weight(1f)) {
            items(encargos) { e ->
                Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Column(Modifier.padding(12.dp)) {
                        Text("${e.clienteNombre} · ${e.modalidad}", fontWeight = FontWeight.SemiBold)
                        Text("Retiro: ${e.horaRetiro.take(16).replace('T', ' ')} UTC")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                scope.launch {
                                    aviso = app.enviarYResumir(app.entregarEncargo(e.id, "efectivo"))
                                    recarga++
                                }
                            }) { Text("Entregar") }
                            OutlinedButton(onClick = {
                                scope.launch {
                                    aviso = app.enviarYResumir(app.cancelarEncargo(e.id))
                                    recarga++
                                }
                            }) { Text("Cancelar") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NuevoEncargo(app: TiendaApp, menu: List<Almuerzo>, alTerminar: (ResultadoAccion) -> Unit) {
    val scope = rememberCoroutineScope()
    var cliente by remember { mutableStateOf("") }
    var minutos by remember { mutableStateOf("30") }
    var modalidad by remember { mutableStateOf("llevar") }
    var cantidades by remember { mutableStateOf(mapOf<Long, Int>()) }
    var error by remember { mutableStateOf<String?>(null) }

    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        OutlinedTextField(cliente, { cliente = it }, label = { Text("Nombre del cliente") }, modifier = Modifier.fillMaxWidth())
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(minutos, { minutos = it }, label = { Text("Retiro en (min)") },
                modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            Spacer(Modifier.width(8.dp))
            listOf("servir", "llevar").forEach { m ->
                OutlinedButton(onClick = { modalidad = m }) { Text(if (m == modalidad) "✔ $m" else m, fontSize = 12.sp) }
            }
        }
        menu.forEach { plato ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(plato.nombre, modifier = Modifier.weight(1f), fontSize = 13.sp)
                OutlinedButton(onClick = { cantidades = cantidades.restar(plato.id) }) { Text("−") }
                Text("  ${cantidades[plato.id] ?: 0}  ")
                Button(onClick = { cantidades = cantidades.sumar(plato.id) }) { Text("+") }
            }
        }
        error?.let { Text(it, color = Terracota) }
        Button(
            onClick = {
                val min = minutos.toIntOrNull()
                when {
                    cliente.trim().length < 2 -> error = "Ingrese el nombre del cliente"
                    min == null || min !in 5..720 -> error = "El retiro debe ser entre 5 y 720 minutos"
                    cantidades.values.none { it > 0 } -> error = "Agregue al menos un almuerzo"
                    else -> {
                        error = null
                        val hora = isoUtc(ahoraEpochMs() + min * 60_000L)
                        val items = cantidades.filterValues { it > 0 }
                        scope.launch {
                            val uuid = app.registrarEncargo(cliente.trim(), hora, modalidad, items)
                            alTerminar(app.enviarYResumir(uuid))
                        }
                    }
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Guardar encargo") }
    }
}

@Composable
private fun PantallaInventario(app: TiendaApp, esDueno: Boolean) {
    val scope = rememberCoroutineScope()
    var stock by remember { mutableStateOf<List<StockDto>>(emptyList()) }
    var seleccionado by remember { mutableStateOf<StockDto?>(null) }
    var tipo by remember { mutableStateOf("merma") }
    var cantidad by remember { mutableStateOf("") }
    var nota by remember { mutableStateOf("") }
    var aviso by remember { mutableStateOf<ResultadoAccion?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var recarga by remember { mutableStateOf(0) }

    LaunchedEffect(recarga) {
        stock = try { app.stock() } catch (_: Exception) { emptyList() }
    }

    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Text("Inventario", fontWeight = FontWeight.Bold)
        LazyColumn(Modifier.weight(1f)) {
            items(stock) { s ->
                val marcado = seleccionado?.id == s.id
                Card(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                    Row(Modifier.padding(10.dp).background(if (marcado) Crema else Color.Transparent),
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(s.nombre, fontWeight = FontWeight.SemiBold)
                            Text("${Milesimas.parse(s.stock).aTexto()} ${s.unidad} · mínimo ${Milesimas.parse(s.stockMinimo).aTexto()}",
                                fontSize = 12.sp, color = if (s.bajoMinimo) Terracota else Color.Unspecified)
                        }
                        if (s.bajoMinimo) Text("Bajo mínimo", color = Terracota, fontSize = 12.sp)
                        OutlinedButton(onClick = { seleccionado = s }) { Text(if (marcado) "✔" else "Elegir") }
                    }
                }
            }
        }
        val elegido = seleccionado
        if (elegido == null) {
            Text("Elija un insumo para registrar movimientos.", fontSize = 13.sp)
        } else {
            Text("Movimiento: ${elegido.nombre}", fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOfNotNull("merma", "salida", if (esDueno) "entrada" else null).forEach { t ->
                    OutlinedButton(onClick = { tipo = t }) { Text(if (t == tipo) "✔ $t" else t, fontSize = 12.sp) }
                }
            }
            OutlinedTextField(cantidad, { cantidad = it }, label = { Text("Cantidad (ej. 2,5)") },
                modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            OutlinedTextField(nota, { nota = it }, label = { Text("Nota (opcional)") }, modifier = Modifier.fillMaxWidth())
            error?.let { Text(it, color = Terracota) }
            AvisoAccion(aviso)
            Button(onClick = {
                val cant = runCatching { Milesimas.parse(cantidad.replace(',', '.').trim()) }.getOrNull()
                when {
                    cant == null || cant.aTexto() == "0" -> error = "Cantidad inválida (use hasta 3 decimales)"
                    else -> {
                        error = null
                        scope.launch {
                            val uuid = app.registrarMovimiento(elegido.id, tipo, cant, nota.trim())
                            aviso = app.enviarYResumir(uuid)
                            if (aviso !is ResultadoAccion.Conflicto && aviso !is ResultadoAccion.Rechazada) {
                                cantidad = ""; nota = ""
                            }
                            recarga++
                        }
                    }
                }
            }, modifier = Modifier.fillMaxWidth()) { Text("Registrar $tipo") }
        }
    }
}

@Composable
private fun PantallaFiados(app: TiendaApp) {
    val scope = rememberCoroutineScope()
    var deudas by remember { mutableStateOf<List<DeudaFiado>>(emptyList()) }
    var montoPorVenta by remember { mutableStateOf(mapOf<Long, String>()) }
    var aviso by remember { mutableStateOf<ResultadoAccion?>(null) }
    var recarga by remember { mutableStateOf(0) }
    LaunchedEffect(recarga) { deudas = try { app.fiados() } catch (_: Exception) { emptyList() } }

    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Text("Fiados por cobrar", fontWeight = FontWeight.Bold)
        AvisoAccion(aviso)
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
                                    aviso = app.enviarYResumir(app.pagarFiado(d.ventaId, monto, "efectivo"))
                                    recarga++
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

    LaunchedEffect(periodo) {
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
            r.ranking.take(5).forEach { item -> Text("${item.nombre}: ganancia ${item.ganancia.formatoClp()}", fontSize = 13.sp) }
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

private fun Map<Long, Int>.sumar(id: Long): Map<Long, Int> = this + (id to ((this[id] ?: 0) + 1))
private fun Map<Long, Int>.restar(id: Long): Map<Long, Int> {
    val nuevo = (this[id] ?: 0) - 1
    return if (nuevo <= 0) this - id else this + (id to nuevo)
}
