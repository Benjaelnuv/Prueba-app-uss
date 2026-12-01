package com.tienda.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tienda.shared.ResultadoAccion
import com.tienda.shared.TiendaApp
import com.tienda.shared.dominio.Dinero
import com.tienda.shared.dominio.ResumenFinanciero
import com.tienda.shared.red.CierreResumen
import com.tienda.shared.sync.isoUtc
import com.tienda.shared.sync.ahoraEpochMs
import kotlinx.coroutines.launch

// ------------------------------------------------------------------ MÉTRICAS (dueño)

@Composable
fun PantallaMetricas(app: TiendaApp) {
    var periodo by remember { mutableStateOf("mes") }
    var resumen by remember { mutableStateOf<ResumenFinanciero?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var cargando by remember { mutableStateOf(true) }

    LaunchedEffect(periodo) {
        cargando = true; resumen = null
        try { resumen = app.metricas(periodo); error = null } catch (e: Exception) { error = mensajeAmigable(e) }
        cargando = false
    }

    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("dia" to "Día", "semana" to "Semana", "mes" to "Mes", "trimestre" to "Trimestre").forEach { (clave, nombre) ->
                OutlinedButton(onClick = { periodo = clave }) { Text(if (periodo == clave) "● $nombre" else nombre, fontSize = 12.sp) }
            }
        }
        ErrorLinea(error)
        val r = resumen
        when {
            cargando -> CircularProgressIndicator()
            r == null -> EstadoVacio("Sin datos del período", "Revise la conexión e intente de nuevo.")
            r.nVentas == 0 && r.ingresos.esCero -> EstadoVacio("Sin ventas en este período",
                "Cuando registre ventas, aquí verá ingresos, costos y ganancia.")
            else -> LazyColumn(Modifier.weight(1f)) {
                item { Text("${r.periodo} · ${r.zonaHoraria}${if (r.enCurso) " · en curso" else ""}", fontSize = 12.sp, color = Gris) }
                item { Tarjeta("Ingresos", r.ingresos.formatoClp(), "${r.nVentas} ventas") }
                item { Tarjeta("Cobrado en el período", r.cobrado.formatoClp(), "efectivo, tarjeta, transferencia y fiados pagados") }
                item { Tarjeta("Fiado generado en el período", r.fiadoGenerado.formatoClp(), "ventas a crédito nuevas") }
                item { Tarjeta("Cartera pendiente a la fecha", r.carteraPendiente.formatoClp(), "saldo real de fiados por cobrar") }
                item { Tarjeta("Costos (insumos + mermas)", r.costos.formatoClp(), "") }
                item { Tarjeta("Ganancia neta", r.gananciaNeta.formatoClp(),
                    r.margenPct?.let { "margen $it%" } ?: "") }
                item { Text("Ranking de rentabilidad", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp)) }
                if (r.ranking.isEmpty()) item { Text("Sin ventas de platos en el período.", fontSize = 13.sp, color = Gris) }
                items(r.ranking.take(8)) { item ->
                    Text("${item.nombre}: ganancia ${item.ganancia.formatoClp()} · ${item.porciones} porc.", fontSize = 13.sp)
                }
            }
        }
    }
}

@Composable
private fun Tarjeta(titulo: String, valor: String, detalle: String) {
    Card(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Column(Modifier.padding(10.dp)) {
            Text(titulo, fontSize = 12.sp, color = Gris)
            Text(valor, fontWeight = FontWeight.Bold, fontSize = 18.sp)
            if (detalle.isNotEmpty()) Text(detalle, fontSize = 11.sp, color = Gris)
        }
    }
}

// ------------------------------------------------------------------ CAJA (dueño)

@Composable
fun PantallaCaja(app: TiendaApp) {
    val scope = rememberCoroutineScope()
    var cierres by remember { mutableStateOf<List<CierreResumen>>(emptyList()) }
    var cargando by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var aviso by remember { mutableStateOf<ResultadoAccion?>(null) }
    var confirmar by remember { mutableStateOf(false) }
    var recarga by remember { mutableStateOf(0) }

    LaunchedEffect(recarga) {
        try { cierres = app.cierres(); error = null } catch (e: Exception) { error = mensajeAmigable(e) }
        cargando = false
    }

    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Text("Cierre de caja", fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Text("Cuadre del día por medio de pago. Se cierra en el calendario del local.", fontSize = 13.sp, color = Gris)
        Button(onClick = { confirmar = true }, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            Text("Cerrar caja de hoy")
        }
        AvisoAccion(aviso)
        ErrorLinea(error)
        when {
            cargando -> CircularProgressIndicator()
            cierres.isEmpty() -> EstadoVacio("Ninguna caja cerrada todavía",
                "Al cerrar la caja del día, aquí verá el cuadre de efectivo, transferencia, tarjeta y fiado pendiente.")
            else -> LazyColumn(Modifier.weight(1f)) {
                items(cierres) { c ->
                    Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Column(Modifier.padding(12.dp)) {
                            Text(c.fecha, fontWeight = FontWeight.Bold)
                            Text("Efectivo ${Dinero.parse(c.efectivo).formatoClp()} · Transferencia ${Dinero.parse(c.transferencia).formatoClp()}", fontSize = 13.sp)
                            Text("Tarjeta ${Dinero.parse(c.tarjeta).formatoClp()} · Total ${Dinero.parse(c.totalCobrado).formatoClp()}", fontSize = 13.sp)
                            Text("Fiado pendiente al cierre: ${Dinero.parse(c.fiadoPendiente).formatoClp()}", fontSize = 12.sp, color = Gris)
                        }
                    }
                }
            }
        }
    }

    if (confirmar) {
        AlertDialog(
            onDismissRequest = { confirmar = false },
            title = { Text("Cerrar la caja de hoy") },
            text = { Text("Una vez cerrada, el día queda cuadrado. Si ya estaba cerrado, se le avisará.") },
            confirmButton = {
                Button(onClick = {
                    confirmar = false
                    scope.launch {
                        aviso = app.enviarYResumir(app.cerrarCaja(null))
                        recarga++
                    }
                }) { Text("Cerrar caja") }
            },
            dismissButton = { TextButton(onClick = { confirmar = false }) { Text("Cancelar") } },
        )
    }
}

// ------------------------------------------------------------------ EXPORTAR CSV (dueño)

@Composable
fun PantallaExportar(app: TiendaApp, guardar: GuardarArchivo) {
    val scope = rememberCoroutineScope()
    val hoy = isoUtc(ahoraEpochMs()).substring(0, 10)
    var desde by remember { mutableStateOf(hoy.substring(0, 8) + "01") }
    var hasta by remember { mutableStateOf(hoy) }
    var aviso by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var ocupado by remember { mutableStateOf(false) }

    fun exportar(tipo: String) {
        ocupado = true; error = null; aviso = null
        scope.launch {
            try {
                val csv = app.exportarCsv(tipo, desde.trim(), hasta.trim())
                val lineas = csv.lines().count { it.isNotBlank() } - 1
                val ruta = guardar("${tipo}_${desde}_${hasta}.csv", csv)
                aviso = "Guardado ($lineas registros) en: $ruta"
            } catch (e: Exception) {
                error = mensajeAmigable(e)
            } finally {
                ocupado = false
            }
        }
    }

    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Exportar para Excel", fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Text("Fechas en formato AAAA-MM-DD, según el calendario del local (máximo 366 días).", fontSize = 13.sp, color = Gris)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(desde, { desde = it }, label = { Text("Desde") }, modifier = Modifier.weight(1f), singleLine = true)
            OutlinedTextField(hasta, { hasta = it }, label = { Text("Hasta") }, modifier = Modifier.weight(1f), singleLine = true)
        }
        Button(onClick = { exportar("ventas") }, enabled = !ocupado, modifier = Modifier.fillMaxWidth()) { Text("Descargar ventas (CSV)") }
        OutlinedButton(onClick = { exportar("movimientos") }, enabled = !ocupado, modifier = Modifier.fillMaxWidth()) {
            Text("Descargar movimientos de inventario (CSV)")
        }
        if (ocupado) CircularProgressIndicator()
        aviso?.let { Franja(it, Verde) }
        ErrorLinea(error)
    }
}

// ------------------------------------------------------------------ EQUIPO (dueño): alta de vendedores

@Composable
fun PantallaEquipo(app: TiendaApp) {
    val scope = rememberCoroutineScope()
    var email by remember { mutableStateOf("") }
    var clave by remember { mutableStateOf("") }
    var aviso by remember { mutableStateOf<ResultadoAccion?>(null) }
    var ocupado by remember { mutableStateOf(false) }
    var vendedores by remember { mutableStateOf<List<com.tienda.shared.red.VendedorResumen>>(emptyList()) }
    var cargando by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var recarga by remember { mutableStateOf(0) }
    LaunchedEffect(recarga) {
        try { vendedores = app.vendedores(); error = null } catch (e: Exception) { error = mensajeAmigable(e) }
        cargando = false
    }

    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Equipo", fontWeight = FontWeight.Bold, fontSize = 18.sp)
        ErrorLinea(error)
        AvisoAccion(aviso)
        when {
            cargando -> CircularProgressIndicator()
            vendedores.isEmpty() -> Text("Aún no tiene vendedores. Cree el primero abajo.", fontSize = 13.sp, color = Gris)
            else -> LazyColumn(Modifier.weight(1f, fill = false).heightIn(max = 260.dp)) {
                items(vendedores) { v ->
                    Card(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(v.email, fontWeight = FontWeight.SemiBold)
                                Text(if (v.activo) "Activo" else "Desactivado · sin acceso",
                                    fontSize = 12.sp, color = if (v.activo) Verde else Terracota)
                            }
                            OutlinedButton(onClick = {
                                scope.launch {
                                    aviso = app.cambiarAccesoVendedor(v.id, activo = !v.activo)
                                    recarga++
                                }
                            }) { Text(if (v.activo) "Desactivar" else "Reactivar") }
                        }
                    }
                }
            }
        }
        Text("Nuevo vendedor", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp))
        Text("Requiere conexión: la contraseña no se guarda en el equipo. Desactivar corta el acceso al instante.",
            fontSize = 12.sp, color = Gris)
        OutlinedTextField(email, { email = it }, label = { Text("Correo del vendedor") },
            modifier = Modifier.fillMaxWidth(), singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
        OutlinedTextField(clave, { clave = it }, label = { Text("Contraseña inicial (mín. 10 caracteres)") },
            modifier = Modifier.fillMaxWidth(), singleLine = true, visualTransformation = PasswordVisualTransformation())
        Button(
            onClick = {
                ocupado = true
                scope.launch {
                    aviso = app.crearVendedor(email.trim(), clave)
                    if (aviso is ResultadoAccion.Sincronizada) { email = ""; clave = ""; recarga++ }
                    ocupado = false
                }
            },
            enabled = !ocupado && email.isNotBlank() && clave.length >= 10,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Crear vendedor") }
        AvisoAccion(aviso)
        if (ocupado) CircularProgressIndicator()
    }
}

// ------------------------------------------------------------------ VENTAS (dueño): historial y anulación

@Composable
fun PantallaVentas(app: TiendaApp) {
    val scope = rememberCoroutineScope()
    var ventas by remember { mutableStateOf<List<com.tienda.shared.red.VentaResumen>>(emptyList()) }
    var cargando by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var aviso by remember { mutableStateOf<ResultadoAccion?>(null) }
    var aAnular by remember { mutableStateOf<com.tienda.shared.red.VentaResumen?>(null) }
    var motivo by remember { mutableStateOf("") }
    var recarga by remember { mutableStateOf(0) }

    LaunchedEffect(recarga) {
        try { ventas = app.ventas(); error = null } catch (e: Exception) { error = mensajeAmigable(e) }
        cargando = false
    }

    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Text("Ventas", fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Text("Anule una venta equivocada. No se borra: queda registrada como anulada.", fontSize = 13.sp, color = Gris)
        AvisoAccion(aviso)
        ErrorLinea(error)
        when {
            cargando -> CircularProgressIndicator()
            ventas.isEmpty() -> EstadoVacio("Aún no hay ventas", "Las ventas registradas aparecerán aquí.")
            else -> LazyColumn(Modifier.weight(1f)) {
                items(ventas) { v ->
                    Card(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("#${v.id} · ${Dinero.parse(v.total).formatoClp()} · ${v.medioPago}",
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (v.anulada) Gris else Grafito)
                                Text(v.creadoEn.take(16).replace('T', ' ') + (if (v.clienteNombre.isNotBlank()) " · ${v.clienteNombre}" else ""),
                                    fontSize = 12.sp, color = Gris)
                                if (v.anulada) Text("ANULADA · ${v.motivoAnulacion ?: ""}", fontSize = 12.sp,
                                    color = Terracota, fontWeight = FontWeight.SemiBold)
                            }
                            if (!v.anulada) OutlinedButton(onClick = { aAnular = v; motivo = "" }) { Text("Anular") }
                        }
                    }
                }
            }
        }
    }

    aAnular?.let { venta ->
        AlertDialog(
            onDismissRequest = { aAnular = null },
            title = { Text("Anular la venta #${venta.id}") },
            text = {
                Column {
                    Text("Se devuelven los insumos al inventario y, si la venta es de hoy, los platos al menú. " +
                        "No se puede anular si la caja del día ya está cerrada, si es un fiado con abonos, o si viene de un encargo.",
                        fontSize = 13.sp)
                    OutlinedTextField(motivo, { motivo = it }, label = { Text("Motivo (obligatorio)") },
                        singleLine = true, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                Button(
                    enabled = motivo.trim().length >= 5,
                    onClick = {
                        val v = venta
                        aAnular = null
                        scope.launch {
                            aviso = app.anularVenta(v.id, motivo)
                            recarga++
                        }
                    },
                ) { Text("Anular venta") }
            },
            dismissButton = { TextButton(onClick = { aAnular = null }) { Text("Cancelar") } },
        )
    }
}
