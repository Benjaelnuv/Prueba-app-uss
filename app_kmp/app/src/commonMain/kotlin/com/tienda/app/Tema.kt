package com.tienda.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// Paleta única de la app (coincide con branding/logo.svg).
val Verde = Color(0xFF2E7D5B)
val Crema = Color(0xFFFFF8EE)
val Terracota = Color(0xFFB5542D)
val Ambar = Color(0xFFB7791F)
val Grafito = Color(0xFF3C4541)
val Gris = Color(0xFF6B7570)

private val esquema = lightColorScheme(
    primary = Verde,
    onPrimary = Color.White,
    secondary = Terracota,
    background = Crema,
    surface = Color.White,
    onBackground = Grafito,
    onSurface = Grafito,
    error = Terracota,
)

@Composable
fun TemaTienda(contenido: @Composable () -> Unit) {
    MaterialTheme(colorScheme = esquema, content = contenido)
}

/** Logo de Mi Tienda dibujado con el mismo diseño de branding/logo.svg. */
@Composable
fun LogoTienda(tamano: Int = 36) {
    Canvas(Modifier.size(tamano.dp)) {
        drawCircle(Verde)
        drawArc(Crema, startAngle = 180f, sweepAngle = 180f, useCenter = true,
            topLeft = Offset(size.width * 0.25f, size.height * 0.37f),
            size = Size(size.width * 0.5f, size.height * 0.5f))
        drawCircle(Terracota, radius = size.width * 0.06f, center = Offset(size.width * 0.5f, size.height * 0.36f))
    }
}

/** Estado vacío claro: explica qué pasa y qué hacer. Se usa en todas las listas. */
@Composable
fun EstadoVacio(titulo: String, detalle: String) {
    Column(
        Modifier.fillMaxWidth().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(titulo, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
        Text(detalle, fontSize = 13.sp, color = Gris)
    }
}

/** Bloque de error con mensaje legible (sin códigos técnicos). */
@Composable
fun ErrorLinea(texto: String?) {
    if (texto == null) return
    Text(texto, color = Terracota, fontSize = 13.sp, modifier = Modifier.padding(vertical = 4.dp))
}

/** Franja de estado de la app, con color por tipo de mensaje. */
@Composable
fun Franja(texto: String, color: Color) {
    Row(
        Modifier.fillMaxWidth().background(color.copy(alpha = 0.12f)).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(texto, color = color, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
    }
}
