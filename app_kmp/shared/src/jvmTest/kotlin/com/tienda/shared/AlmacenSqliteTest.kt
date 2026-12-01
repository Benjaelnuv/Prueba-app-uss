package com.tienda.shared

import com.tienda.shared.dominio.Almuerzo
import com.tienda.shared.dominio.Dinero
import com.tienda.shared.sync.EstadoOperacion
import com.tienda.shared.sync.Identidad
import com.tienda.shared.sync.NuevaOperacion
import com.tienda.shared.sync.SqlDelightAlmacen
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** La cola sobrevive a reinicios de la app: se reabre el archivo SQLite y todo sigue ahí. */
class AlmacenSqliteTest {

    private fun archivoTemporal(): File =
        File.createTempFile("tienda-test", ".db").apply { delete(); deleteOnExit() }

    @Test
    fun operacionesPendientesSobrevivenAlReinicio() = runBlocking {
        val archivo = archivoTemporal()
        val primera = SqlDelightAlmacen(crearTiendaDbEscritorio(archivo.path))
        primera.insertar(NuevaOperacion("venta", "uuid-1", "POST", "/api/ventas", "{\"a\":1}", 1L, "L1", "U1"))
        primera.insertar(NuevaOperacion("venta", "uuid-2", "POST", "/api/ventas", "{\"a\":2}", 2L, "L1", "U1"))

        // "Reinicio": nueva conexión al mismo archivo
        val despues = SqlDelightAlmacen(crearTiendaDbEscritorio(archivo.path))
        val pendientes = despues.pendientesDe(Identidad("L1", "U1"))
        assertEquals(listOf("uuid-1", "uuid-2"), pendientes.map { it.clientUuid }, "orden y contenido intactos")
        assertEquals("{\"a\":1}", pendientes.first().cuerpo)
    }

    @Test
    fun estadosYMensajesSeGuardan() = runBlocking {
        val almacen = SqlDelightAlmacen(crearTiendaDbEscritorio(":memory:"))
        val id = almacen.insertar(NuevaOperacion("encargo.entregar", "u", "POST", "/api/encargos/1/entregar", "{}", 1L, "L1", "U1"))
        almacen.cambiarEstado(id, EstadoOperacion.CONFLICTO, "detalle del servidor")
        val op = almacen.recientes(10).single()
        assertEquals(EstadoOperacion.CONFLICTO, op.estado)
        assertEquals("detalle del servidor", op.mensaje)
        assertEquals(0, almacen.pendientesDe(Identidad("L1", "U1")).size)
        assertEquals(1L, almacen.contar(EstadoOperacion.CONFLICTO))
    }

    @Test
    fun elMenuSeCacheaParaVenderSinRed() = runBlocking {
        val almacen = SqlDelightAlmacen(crearTiendaDbEscritorio(":memory:"))
        almacen.guardarMenu(listOf(
            Almuerzo(2, "Porotos", Dinero.parse("3800.00"), 10),
            Almuerzo(1, "Cazuela", Dinero.parse("5000.00"), 4),
        ))
        val menu = almacen.menu()
        assertEquals(listOf("Cazuela", "Porotos"), menu.map { it.nombre })
        assertEquals(Dinero.parse("5000"), menu.first().precio)
        assertTrue(menu.all { it.precio.centavos > 0 })
    }
}
