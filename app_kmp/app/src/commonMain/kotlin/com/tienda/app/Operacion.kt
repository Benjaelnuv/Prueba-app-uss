package com.tienda.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tienda.shared.ResultadoAccion
import com.tienda.shared.TiendaApp
import com.tienda.shared.dominio.Almuerzo
import com.tienda.shared.dominio.DeudaFiado
import com.tienda.shared.dominio.Dinero
import com.tienda.shared.dominio.Milesimas
import com.tienda.shared.dominio.Documento
import com.tienda.shared.dominio.LineaComprobante
import com.tienda.shared.dominio.TipoDocumento
import com.tienda.shared.dominio.generarComprobante
import com.tienda.shared.sync.ahoraEpochMs
import com.tienda.shared.sync.desplazamientoLocalMinutos
import com.tienda.shared.sync.fechaHoraLocal
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import com.tienda.shared.red.EncargoResumen
import com.tienda.shared.red.StockDto
import com.tienda.shared.sync.OperacionOutbox
import com.tienda.shared.sync.isoUtc
import com.tienda.shared.sync.ahoraEpochMs
import kotlinx.coroutines.launch

// ------------------------------------------------------------------ VENTA RÁPIDA (hora punta)

private val MEDIOS = listOf("efectivo", "tarjeta", "transferencia", "fiado")
private val TIPOS = TipoDocumento.entries

/**
 * Venta rápida: toque el plato para sumarlo, "Cobrar" en un toque (efectivo por defecto).
 * Sin confirmaciones intermedias: el aviso de estado aparece arriba del botón.
 */
@Composable
fun PantallaVenta(app: TiendaApp) {
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf<List<Almuerzo>>(emptyList()) }
    var cargando by remember { mutableStateOf(true) }
    var cantidades by remember { mutableStateOf(mapOf<Long, Int>()) }
    var medio by remember { mutableStateOf("efectivo") }
    var aviso by remember { mutableStateOf<ResultadoAccion?>(null) }
    var enviando by remember { mutableStateOf(false) }
    // Documento: "interno" por defecto (cero toques extra). Boleta o factura son opcionales.
    var tipoDoc by remember { mutableStateOf(TipoDocumento.INTERNO) }
    var folio by remember { mutableStateOf("") }
    var rut by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var comprobante by remember { mutableStateOf<String?>(null) }
    val portapapeles = LocalClipboardManager.current

    LaunchedEffect(Unit) {
        menu = try { app.almuerzos() } catch (_: Exception) { app.menuLocal() }
        cargando = false
    }

    val total = menu.fold(Dinero.CERO) { acc, a -> acc + a.precio * (cantidades[a.id] ?: 0) }
    val unidades = cantidades.values.sum()

    Column(Modifier.fillMaxSize()) {
        when {
            cargando -> Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center) { CircularProgressIndicator() }
            menu.isEmpty() -> EstadoVacio(
                "Aún no hay menú cargado",
                "Conéctese a internet una vez para descargar los platos del día. Después podrá vender sin señal.")
            else -> LazyVerticalGrid(
                columns = GridCells.Adaptive(150.dp),
                modifier = Modifier.weight(1f).padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(menu) { plato ->
                    val pedidos = cantidades[plato.id] ?: 0
                    val agotado = plato.porciones <= 0
                    Card(
                        modifier = Modifier.fillMaxWidth().height(120.dp)
                            .clickable(enabled = !agotado) {
                                cantidades = cantidades + (plato.id to pedidos + 1)
                            },
                        colors = CardDefaults.cardColors(
                            containerColor = if (pedidos > 0) Verde.copy(alpha = 0.15f) else androidx.compose.ui.graphics.Color.White),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Column(Modifier.padding(10.dp).fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
                            Text(plato.nombre, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 2)
                            Text(plato.precio.formatoClp(), fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = Verde)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(if (agotado) "Agotado" else "Quedan ${plato.porciones}",
                                    fontSize = 12.sp, color = if (agotado) Terracota else Gris, modifier = Modifier.weight(1f))
                                if (pedidos > 0) {
                                    OutlinedButton(
                                        onClick = {
                                            cantidades = if (pedidos <= 1) cantidades - plato.id
                                                         else cantidades + (plato.id to pedidos - 1)
                                        },
                                        modifier = Modifier.size(40.dp),
                                    ) { Text("−") }
                                    Text("  $pedidos", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                                }
                            }
                        }
                    }
                }
            }
        }

        // Barra de cobro: siempre visible, con botones grandes para usar con una mano.
        Column(Modifier.fillMaxWidth().background(Crema).padding(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(if (unidades == 0) "Sin pedido" else "$unidades platos",
                        fontSize = 13.sp, color = Gris)
                    Text(total.formatoClp(), fontWeight = FontWeight.Bold, fontSize = 28.sp)
                }
                if (unidades > 0) TextButton(onClick = { cantidades = emptyMap() }) { Text("Vaciar") }
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                MEDIOS.forEach { m ->
                    val elegido = m == medio
                    if (elegido) Button(onClick = { medio = m }, modifier = Modifier.weight(1f).height(48.dp)) {
                        Text(m, fontSize = 12.sp)
                    } else OutlinedButton(onClick = { medio = m }, modifier = Modifier.weight(1f).height(48.dp)) {
                        Text(m, fontSize = 12.sp)
                    }
                }
            }
            // Documento discreto: una fila de chips y, solo si hace falta, folio y RUT.
            Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("Doc:", fontSize = 12.sp, color = Gris)
                TIPOS.forEach { t ->
                    if (t == tipoDoc) Button(onClick = { tipoDoc = t; error = null }, modifier = Modifier.height(36.dp)) {
                        Text(t.etiqueta, fontSize = 12.sp)
                    } else OutlinedButton(onClick = { tipoDoc = t; error = null }, modifier = Modifier.height(36.dp)) {
                        Text(t.etiqueta, fontSize = 12.sp)
                    }
                }
            }
            if (tipoDoc != TipoDocumento.INTERNO) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(folio, { folio = it }, label = { Text("Folio (opcional)") },
                        singleLine = true, modifier = Modifier.weight(1f))
                    if (tipoDoc == TipoDocumento.FACTURA) {
                        OutlinedTextField(rut, { rut = it }, label = { Text("RUT del cliente") }, singleLine = true,
                            modifier = Modifier.weight(1f),
                            supportingText = {
                                if (rut.isNotBlank()) Text(if (com.tienda.shared.dominio.Rut.esValido(rut)) "RUT válido ✔" else "RUT inválido")
                            })
                    }
                }
            }
            ErrorLinea(error)
            AvisoAccion(aviso)
            comprobante?.let { texto ->
                Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Column(Modifier.padding(8.dp)) {
                        Text("Comprobante", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        Text(texto, fontSize = 11.sp, maxLines = 4)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { portapapeles.setText(AnnotatedString(texto)) }) { Text("Copiar comprobante") }
                            TextButton(onClick = { comprobante = null }) { Text("Cerrar") }
                        }
                    }
                }
            }
            Button(
                onClick = {
                    val items = cantidades.filterValues { it > 0 }
                    val documento = Documento(tipoDoc, folio.ifBlank { null }, rut.ifBlank { null })
                    val lineas = menu.filter { (cantidades[it.id] ?: 0) > 0 }.map {
                        LineaComprobante(it.nombre, cantidades[it.id] ?: 0, it.precio)
                    }
                    enviando = true
                    error = null
                    scope.launch {
                        try {
                            val uuid = app.registrarVenta(items, medio, "", documento)
                            val r = app.enviarYResumir(uuid)
                            aviso = r
                            if (!r.esReintentable()) {
                                comprobante = generarComprobante("Mi Tienda",
                                    fechaHoraLocal(ahoraEpochMs(), desplazamientoLocalMinutos()), lineas, medio, documento.validado())
                                cantidades = emptyMap()
                                folio = ""; rut = ""; tipoDoc = TipoDocumento.INTERNO
                                menu = try { app.almuerzos() } catch (_: Exception) { menu }
                            }
                        } catch (e: IllegalArgumentException) {
                            error = e.message
                        } finally {
                            enviando = false
                        }
                    }
                },
                enabled = unidades > 0 && !enviando,
                modifier = Modifier.fillMaxWidth().height(64.dp),
            ) {
                Text(if (enviando) "Guardando…" else "COBRAR ${total.formatoClp()}", fontSize = 18.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

// ------------------------------------------------------------------ ENCARGOS

@Composable
fun PantallaEncargos(app: TiendaApp) {
    val scope = rememberCoroutineScope()
    var encargos by remember { mutableStateOf<List<EncargoResumen>>(emptyList()) }
    var menu by remember { mutableStateOf<List<Almuerzo>>(emptyList()) }
    var creando by remember { mutableStateOf(false) }
    var recarga by remember { mutableStateOf(0) }
    var aviso by remember { mutableStateOf<ResultadoAccion?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var cargando by remember { mutableStateOf(true) }

    LaunchedEffect(recarga) {
        try {
            encargos = app.encargos("pendiente"); error = null
            menu = try { app.almuerzos() } catch (_: Exception) { app.menuLocal() }
        } catch (e: Exception) { error = mensajeAmigable(e) }
        cargando = false
    }

    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Encargos pendientes", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Button(onClick = { creando = !creando }) { Text(if (creando) "Cerrar" else "Nuevo encargo") }
        }
        AvisoAccion(aviso)
        ErrorLinea(error)
        if (creando) NuevoEncargo(app, menu) { r ->
            aviso = r
            if (!r.esReintentable()) creando = false
            recarga++
        }
        when {
            cargando -> CircularProgressIndicator()
            encargos.isEmpty() -> EstadoVacio("Sin encargos pendientes",
                "Cuando un cliente reserve un almuerzo, aparecerá aquí con su hora de retiro.")
            else -> LazyColumn(Modifier.weight(1f)) {
                items(encargos) { e ->
                    Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Column(Modifier.padding(12.dp)) {
                            Text("${e.clienteNombre} · ${e.modalidad}", fontWeight = FontWeight.SemiBold)
                            Text("Retiro: ${e.horaRetiro.take(16).replace('T', ' ')} UTC", fontSize = 12.sp, color = Gris)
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
        OutlinedTextField(cliente, { cliente = it }, label = { Text("Nombre del cliente") },
            modifier = Modifier.fillMaxWidth(), singleLine = true)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(minutos, { minutos = it }, label = { Text("Retiro en (min)") },
                modifier = Modifier.weight(1f), singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            listOf("servir", "llevar").forEach { m ->
                OutlinedButton(onClick = { modalidad = m }) { Text(if (m == modalidad) "✔ $m" else m, fontSize = 12.sp) }
            }
        }
        menu.forEach { plato ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(plato.nombre, modifier = Modifier.weight(1f), fontSize = 13.sp)
                OutlinedButton(onClick = { cantidades = restar(cantidades, plato.id) }) { Text("−") }
                Text("  ${cantidades[plato.id] ?: 0}  ")
                Button(onClick = { cantidades = sumar(cantidades, plato.id) }) { Text("+") }
            }
        }
        ErrorLinea(error)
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

// ------------------------------------------------------------------ INVENTARIO

@Composable
fun PantallaInventario(app: TiendaApp, esDueno: Boolean) {
    val scope = rememberCoroutineScope()
    var stock by remember { mutableStateOf<List<StockDto>>(emptyList()) }
    var cargando by remember { mutableStateOf(true) }
    var seleccionado by remember { mutableStateOf<StockDto?>(null) }
    var tipo by remember { mutableStateOf("merma") }
    var cantidad by remember { mutableStateOf("") }
    var nota by remember { mutableStateOf("") }
    var aviso by remember { mutableStateOf<ResultadoAccion?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var recarga by remember { mutableStateOf(0) }

    LaunchedEffect(recarga) {
        try { stock = app.stock(); error = null } catch (e: Exception) { error = mensajeAmigable(e) }
        cargando = false
    }

    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Text("Inventario", fontWeight = FontWeight.Bold)
        ErrorLinea(error)
        when {
            cargando -> CircularProgressIndicator()
            stock.isEmpty() -> EstadoVacio("Sin insumos registrados",
                "El dueño puede cargar los insumos desde la versión de escritorio o la API.")
            else -> LazyColumn(Modifier.weight(1f)) {
                items(stock) { s ->
                    val marcado = seleccionado?.id == s.id
                    Card(Modifier.fillMaxWidth().padding(vertical = 3.dp).clickable { seleccionado = s }) {
                        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(s.nombre, fontWeight = FontWeight.SemiBold)
                                Text("${Milesimas.parse(s.stock).aTexto()} ${s.unidad} · mínimo ${Milesimas.parse(s.stockMinimo).aTexto()}",
                                    fontSize = 12.sp, color = if (s.bajoMinimo) Terracota else Gris)
                            }
                            if (s.bajoMinimo) Text("Bajo mínimo", color = Terracota, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.width(8.dp))
                            Text(if (marcado) "✔" else "›", fontSize = 18.sp)
                        }
                    }
                }
            }
        }
        val elegido = seleccionado
        if (elegido == null) {
            if (stock.isNotEmpty()) Text("Toque un insumo para registrar un movimiento.", fontSize = 13.sp, color = Gris)
        } else {
            Text("Movimiento: ${elegido.nombre}", fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOfNotNull("merma", "salida", if (esDueno) "entrada" else null).forEach { t ->
                    OutlinedButton(onClick = { tipo = t }) { Text(if (t == tipo) "✔ $t" else t, fontSize = 12.sp) }
                }
            }
            OutlinedTextField(cantidad, { cantidad = it }, label = { Text("Cantidad (ej. 2,5)") },
                modifier = Modifier.fillMaxWidth(), singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            OutlinedTextField(nota, { nota = it }, label = { Text("Nota (opcional)") },
                modifier = Modifier.fillMaxWidth(), singleLine = true)
            AvisoAccion(aviso)
            Button(onClick = {
                val cant = runCatching { Milesimas.parse(cantidad.replace(',', '.').trim()) }.getOrNull()
                if (cant == null || cant.aTexto() == "0") {
                    error = "Cantidad inválida (use hasta 3 decimales, mayor a cero)"
                } else {
                    error = null
                    scope.launch {
                        val uuid = app.registrarMovimiento(elegido.id, tipo, cant, nota.trim())
                        aviso = app.enviarYResumir(uuid)
                        if (!aviso!!.esReintentable()) { cantidad = ""; nota = "" }
                        recarga++
                    }
                }
            }, modifier = Modifier.fillMaxWidth()) { Text("Registrar $tipo") }
        }
    }
}

// ------------------------------------------------------------------ FIADOS

@Composable
fun PantallaFiados(app: TiendaApp) {
    val scope = rememberCoroutineScope()
    var deudas by remember { mutableStateOf<List<DeudaFiado>>(emptyList()) }
    var cargando by remember { mutableStateOf(true) }
    var montoPorVenta by remember { mutableStateOf(mapOf<Long, String>()) }
    var aviso by remember { mutableStateOf<ResultadoAccion?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var recarga by remember { mutableStateOf(0) }
    LaunchedEffect(recarga) {
        try { deudas = app.fiados(); error = null } catch (e: Exception) { error = mensajeAmigable(e) }
        cargando = false
    }

    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Text("Fiados por cobrar", fontWeight = FontWeight.Bold)
        AvisoAccion(aviso)
        ErrorLinea(error)
        when {
            cargando -> CircularProgressIndicator()
            deudas.isEmpty() -> EstadoVacio("Sin fiados pendientes", "Todos los fiados están pagados.")
            else -> LazyColumn(Modifier.weight(1f)) {
                items(deudas) { d ->
                    Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Column(Modifier.padding(12.dp)) {
                            Text("${d.cliente} · saldo ${d.saldo.formatoClp()}", fontWeight = FontWeight.SemiBold)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(montoPorVenta[d.ventaId] ?: "", { v ->
                                    montoPorVenta = montoPorVenta + (d.ventaId to v)
                                }, label = { Text("Monto") }, modifier = Modifier.weight(1f), singleLine = true,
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
}

// ------------------------------------------------------------------ helpers

private fun sumar(m: Map<Long, Int>, id: Long): Map<Long, Int> = m + (id to ((m[id] ?: 0) + 1))
private fun restar(m: Map<Long, Int>, id: Long): Map<Long, Int> {
    val nuevo = (m[id] ?: 0) - 1
    return if (nuevo <= 0) m - id else m + (id to nuevo)
}
