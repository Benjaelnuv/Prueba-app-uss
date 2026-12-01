package com.tienda.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tienda.shared.ResultadoAccion
import com.tienda.shared.TiendaApp
import com.tienda.shared.dominio.Almuerzo
import com.tienda.shared.dominio.Dinero
import com.tienda.shared.dominio.Milesimas
import com.tienda.shared.red.CostoAlmuerzo
import com.tienda.shared.red.InsumoDetalle
import com.tienda.shared.red.RecetaLinea
import kotlinx.coroutines.launch

// ------------------------------------------------------------------ MENÚ DEL DÍA

/** Menú del día: cupos por plato y texto listo para WhatsApp. El editor es solo del dueño. */
@Composable
fun PantallaMenu(app: TiendaApp, esDueno: Boolean) {
    val scope = rememberCoroutineScope()
    var platos by remember { mutableStateOf<List<Almuerzo>>(emptyList()) }
    var cargando by remember { mutableStateOf(true) }
    var porciones by remember { mutableStateOf(mapOf<Long, String>()) }
    var aviso by remember { mutableStateOf<ResultadoAccion?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var whatsapp by remember { mutableStateOf<String?>(null) }
    val portapapeles = LocalClipboardManager.current

    LaunchedEffect(Unit) {
        try {
            platos = app.almuerzos()
            porciones = platos.associate { it.id to it.porciones.toString() }
            error = null
        } catch (e: Exception) {
            platos = app.menuLocal()
            error = if (platos.isEmpty()) mensajeAmigable(e) else "Sin conexión: se muestra el último menú descargado."
        }
        cargando = false
    }

    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Text("Menú del día", fontWeight = FontWeight.Bold, fontSize = 18.sp)
        ErrorLinea(error)
        when {
            cargando -> CircularProgressIndicator()
            platos.isEmpty() -> EstadoVacio("No hay platos en la carta",
                "El dueño puede crear los almuerzos desde el escritorio o la API.")
            else -> LazyColumn(Modifier.weight(1f)) {
                items(platos) { p ->
                    Card(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(p.nombre, fontWeight = FontWeight.SemiBold)
                                Text(p.precio.formatoClp(), fontSize = 12.sp, color = Gris)
                            }
                            if (esDueno) {
                                OutlinedTextField(porciones[p.id] ?: "0", { v ->
                                    porciones = porciones + (p.id to v.filter { it.isDigit() })
                                }, label = { Text("Porciones") }, singleLine = true, modifier = Modifier.width(120.dp),
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                            } else {
                                Text("Quedan ${p.porciones}", fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        }
        AvisoAccion(aviso)
        if (esDueno && platos.isNotEmpty()) {
            Button(
                onClick = {
                    val mapa = platos.associate { it.id to (porciones[it.id]?.toIntOrNull() ?: 0) }
                    scope.launch { aviso = app.enviarYResumir(app.fijarMenuDelDia(mapa)) }
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Guardar menú de hoy") }
        }
        OutlinedButton(
            onClick = {
                scope.launch {
                    whatsapp = try { app.textoWhatsapp() } catch (e: Exception) { mensajeAmigable(e) }
                }
            },
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        ) { Text("Texto para WhatsApp") }
    }

    whatsapp?.let { texto ->
        AlertDialog(
            onDismissRequest = { whatsapp = null },
            title = { Text("Menú para WhatsApp") },
            text = { Text(texto) },
            confirmButton = {
                TextButton(onClick = { portapapeles.setText(AnnotatedString(texto)); whatsapp = null }) { Text("Copiar") }
            },
            dismissButton = { TextButton(onClick = { whatsapp = null }) { Text("Cerrar") } },
        )
    }
}

// ------------------------------------------------------------------ RECETAS Y PRECIOS (dueño)

@Composable
fun PantallaRecetas(app: TiendaApp) {
    val scope = rememberCoroutineScope()
    var costos by remember { mutableStateOf<List<CostoAlmuerzo>>(emptyList()) }
    var insumos by remember { mutableStateOf<List<InsumoDetalle>>(emptyList()) }
    var cargando by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var aviso by remember { mutableStateOf<ResultadoAccion?>(null) }
    var elegido by remember { mutableStateOf<CostoAlmuerzo?>(null) }
    var receta by remember { mutableStateOf<List<RecetaLinea>>(emptyList()) }
    var cantidadesReceta by remember { mutableStateOf(mapOf<Long, String>()) }
    var precio by remember { mutableStateOf("") }
    var costosInsumo by remember { mutableStateOf(mapOf<Long, String>()) }
    var recarga by remember { mutableStateOf(0) }

    LaunchedEffect(recarga) {
        try {
            costos = app.costos()
            insumos = app.insumos()
            costosInsumo = insumos.associate { it.id to Dinero.parse(it.costoUnitario).toString() }
            error = null
        } catch (e: Exception) { error = mensajeAmigable(e) }
        cargando = false
    }

    LaunchedEffect(elegido?.id, recarga) {
        val plato = elegido ?: return@LaunchedEffect
        try {
            receta = app.receta(plato.id)
            cantidadesReceta = receta.associate { it.insumoId to Milesimas.parse(it.cantidad).aTexto().replace(',', '.') }
            precio = Dinero.parse(plato.precio).toString()
        } catch (e: Exception) { error = mensajeAmigable(e) }
    }

    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Text("Recetas y precios", fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Text("El costo de cada plato sale de su receta y del costo de los insumos. Cambiar un precio o costo no altera ventas pasadas.",
            fontSize = 12.sp, color = Gris)
        AvisoAccion(aviso)
        ErrorLinea(error)
        when {
            cargando -> CircularProgressIndicator()
            costos.isEmpty() -> EstadoVacio("No hay platos", "Cree los almuerzos desde el escritorio o la API.")
            else -> LazyColumn(Modifier.weight(1f)) {
                items(costos) { c ->
                    val marcado = elegido?.id == c.id
                    Card(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(c.nombre, fontWeight = FontWeight.SemiBold)
                                Text("Precio ${Dinero.parse(c.precio).formatoClp()} · costo ${Dinero.parse(c.costoPorcion).formatoClp()} · margen ${c.margenPct ?: 0.0}%",
                                    fontSize = 12.sp, color = Gris)
                            }
                            OutlinedButton(onClick = { elegido = if (marcado) null else c }) { Text(if (marcado) "Cerrar" else "Editar") }
                        }
                        if (marcado) {
                            Column(Modifier.padding(horizontal = 10.dp, vertical = 4.dp)) {
                                OutlinedTextField(precio, { precio = it }, label = { Text("Precio (CLP)") },
                                    singleLine = true, modifier = Modifier.fillMaxWidth(),
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                                Button(onClick = {
                                    val nuevo = Dinero.parseOrNull(precio.replace(',', '.'))
                                    if (nuevo == null) error = "Precio inválido" else scope.launch {
                                        aviso = app.enviarYResumir(app.cambiarPrecio(c.id, nuevo)); recarga++
                                    }
                                }, modifier = Modifier.fillMaxWidth()) { Text("Guardar precio") }
                                Text("Receta (cantidad por porción)", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp))
                                if (receta.isEmpty()) Text("Sin ingredientes: agregue insumos abajo.", fontSize = 12.sp, color = Gris)
                                insumos.forEach { ins ->
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(ins.nombre, modifier = Modifier.weight(1f), fontSize = 13.sp)
                                        OutlinedTextField(cantidadesReceta[ins.id] ?: "", { v ->
                                            cantidadesReceta = if (v.isBlank()) cantidadesReceta - ins.id
                                                               else cantidadesReceta + (ins.id to v)
                                        }, label = { Text(ins.unidad) }, singleLine = true, modifier = Modifier.width(120.dp),
                                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                                    }
                                }
                                Button(onClick = {
                                    val mapa = cantidadesReceta.mapNotNull { (id, txt) ->
                                        runCatching { Milesimas.parse(txt.replace(',', '.').trim()) }.getOrNull()?.let { id to it }
                                    }.toMap()
                                    scope.launch { aviso = app.enviarYResumir(app.guardarReceta(c.id, mapa)); recarga++ }
                                }, modifier = Modifier.fillMaxWidth()) { Text("Guardar receta") }
                            }
                        }
                    }
                }
                item { Text("Costo de insumos", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 10.dp)) }
                items(insumos) { ins ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                        Text(ins.nombre, modifier = Modifier.weight(1f))
                        OutlinedTextField(costosInsumo[ins.id] ?: "", { v -> costosInsumo = costosInsumo + (ins.id to v) },
                            label = { Text("Costo/${ins.unidad}") }, singleLine = true, modifier = Modifier.width(150.dp),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                        Spacer(Modifier.width(6.dp))
                        Button(onClick = {
                            val costo = Dinero.parseOrNull((costosInsumo[ins.id] ?: "").replace(',', '.'))
                            if (costo == null) error = "Costo inválido para ${ins.nombre}" else scope.launch {
                                aviso = app.enviarYResumir(app.cambiarCostoInsumo(ins.id, costo)); recarga++
                            }
                        }) { Text("Ok") }
                    }
                }
            }
        }
    }
}
