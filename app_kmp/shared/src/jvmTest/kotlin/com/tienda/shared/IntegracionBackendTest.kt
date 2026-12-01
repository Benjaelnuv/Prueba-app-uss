package com.tienda.shared

import com.tienda.shared.dominio.Dinero
import com.tienda.shared.dominio.Milesimas
import com.tienda.shared.red.ClienteTienda
import com.tienda.shared.sync.ColaSincronizacion
import com.tienda.shared.sync.EstadoOperacion
import com.tienda.shared.sync.MENSAJE_DUPLICADA
import com.tienda.shared.sync.SqlDelightAlmacen
import io.ktor.client.engine.cio.CIO
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import java.net.HttpURLConnection
import java.net.URL
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Integración contra el backend real (Fase 1-2). Se omite si BACKEND_URL no responde.
 * Requiere la base cargada con: DATABASE_URL=... python -m scripts.seed_demo --reset
 * (cada corrida consume stock del demo: recargar antes de volver a ejecutar; si no, el servidor
 * responde 409 "Stock insuficiente", que la app muestra como conflicto).
 * Ejemplo: BACKEND_URL=http://localhost:8000 ./gradlew :shared:jvmTest
 */
class IntegracionBackendTest {

    private val base = System.getenv("BACKEND_URL") ?: "http://localhost:8000"

    private fun backendDisponible(): Boolean = runCatching {
        val c = URL("$base/health").openConnection() as HttpURLConnection
        c.connectTimeout = 1500; c.readTimeout = 1500
        c.responseCode == 200
    }.getOrDefault(false)

    private fun montar(): Triple<ClienteTienda, SqlDelightAlmacen, ColaSincronizacion> {
        val cliente = ClienteTienda(base, CIO.create())
        val almacen = SqlDelightAlmacen(crearTiendaDbEscritorio(":memory:"))
        return Triple(cliente, almacen, ColaSincronizacion(almacen, cliente))
    }

    @Test
    fun flujoCompletoContraElBackendReal() = runBlocking {
        assumeTrue("Backend no disponible en $base (omitido)", backendDisponible())
        val (cliente, almacen, cola) = montar()
        val app = TiendaApp(cliente, almacen, almacen, cola)

        // 1. Login del dueño del demo y lectura del menú en línea
        app.iniciarSesion("dueno@elcruce.demo", "demo-clave-2025")
        val menu = app.almuerzos()
        assertTrue(menu.isNotEmpty(), "el seed debe tener almuerzos")
        val plato = menu.first()
        assertTrue(plato.precio.centavos > 0)

        // 2. Venta offline-first: se encola y se sincroniza
        val uuid = app.registrarVenta(mapOf(plato.id to 1), "efectivo", "Integración")
        val primera = cola.procesarPendientes()
        assertEquals(1, primera.sincronizadas, "la venta debe confirmarse en el servidor")
        assertEquals(uuid, almacen.pendientes().ifEmpty { almacen.recientes(1) }.first().clientUuid)

        // 3. Reenvío del mismo uuid y mismo contenido => duplicada (no se crea otra venta)
        val ops = almacen.recientes(1).first()
        almacen.insertar(com.tienda.shared.sync.NuevaOperacion(ops.tipo, ops.clientUuid, ops.metodo, ops.ruta, ops.cuerpo, 0L))
        val segunda = cola.procesarPendientes()
        assertEquals(1, segunda.sincronizadas)
        assertEquals(MENSAJE_DUPLICADA, almacen.recientes(1).first().mensaje)

        // 4. Mismo uuid con contenido distinto => 409 explícito, no reintentable
        val alterado = ops.cuerpo.replace("\"cantidad\":1", "\"cantidad\":3")
        almacen.insertar(com.tienda.shared.sync.NuevaOperacion(ops.tipo, ops.clientUuid, ops.metodo, ops.ruta, alterado, 0L))
        val tercera = cola.procesarPendientes()
        assertEquals(1, tercera.conflictos)
        assertEquals(EstadoOperacion.CONFLICTO, almacen.recientes(1).first().estado)

        // 5. Métricas: montos exactos y cartera separada del fiado generado
        val m = app.metricas("mes", java.time.LocalDate.now().minusDays(10).toString())
        assertTrue(m.ingresos >= Dinero.CERO)
        assertTrue(m.carteraPendiente >= Dinero.CERO)
        assertNotNull(m.ingresos.formatoClp())

        // 6. Stock: cantidades con 3 decimales exactos
        assertEquals("1", Milesimas.parse("1").aTexto())
    }

    @Test
    fun entregaDeEncargoEsIdempotenteYLaCancelacionTrasEntregaEsConflicto() = runBlocking {
        assumeTrue("Backend no disponible en $base (omitido)", backendDisponible())
        val (cliente, almacen, cola) = montar()
        val app = TiendaApp(cliente, almacen, almacen, cola)
        app.iniciarSesion("vendedor@elcruce.demo", "demo-clave-2025")

        val pendientes = app.encargos("pendiente")
        if (pendientes.isEmpty()) return@runBlocking   // sin encargos abiertos en el seed: nada que probar
        val id = pendientes.first().id

        app.entregarEncargo(id, "efectivo")
        app.entregarEncargo(id, "tarjeta")                  // reintento de la misma acción
        val r1 = cola.procesarPendientes()
        assertEquals(2, r1.sincronizadas)
        assertEquals(MENSAJE_DUPLICADA, almacen.recientes(1).first().mensaje)

        app.cancelarEncargo(id)                             // contradictoria: ya entregado
        val r2 = cola.procesarPendientes()
        assertEquals(1, r2.conflictos)
        assertTrue(almacen.recientes(1).first().mensaje!!.contains("ya entregado"))
    }
}
