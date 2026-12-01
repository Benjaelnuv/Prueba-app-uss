package com.tienda.shared

import com.tienda.shared.red.ClienteTienda
import com.tienda.shared.sync.ColaSincronizacion
import com.tienda.shared.sync.Identidad
import com.tienda.shared.sync.MemoriaAlmacen
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Anulación desde la app: resultado claro para cada respuesta del servidor. */
class AnulacionVentaTest {

    private suspend fun app(codigo: HttpStatusCode, cuerpo: String): TiendaApp {
        val engine = MockEngine { _ -> respond(cuerpo, codigo, headersOf("Content-Type", "application/json")) }
        val almacen = MemoriaAlmacen()
        val cliente = ClienteTienda("http://test.local", engine)
        cliente.fijarToken("tok")
        val cola = ColaSincronizacion(almacen, cliente)
        cola.fijarIdentidad(Identidad("L1", "U1"))
        return TiendaApp(cliente, almacen, almacen, cola)
    }

    @Test
    fun anulacionExitosaMuestraStockRestaurado() = runTest {
        val r = app(HttpStatusCode.OK, """{"venta_id":5,"anulada":true,"duplicada":false}""").anularVenta(5, "Plato de más")
        assertTrue(r is ResultadoAccion.Sincronizada && r.texto.contains("stock"), r.toString())
    }

    @Test
    fun repetirLaAnulacionAvisaSinVolverARestaurar() = runTest {
        val r = app(HttpStatusCode.OK, """{"venta_id":5,"anulada":true,"duplicada":true}""").anularVenta(5, "Plato de más")
        assertTrue(r.texto.contains("Ya estaba anulada"), r.texto)
    }

    @Test
    fun conflicto409TraeElMotivoDelServidor() = runTest {
        val r = app(HttpStatusCode.Conflict, """{"detail":"El fiado ya tiene 1 abono(s) registrado(s)"}""")
            .anularVenta(5, "Plato de más")
        assertTrue(r is ResultadoAccion.Conflicto && r.texto.contains("abono"), r.toString())
    }

    @Test
    fun motivoCortoSeRechazaAntesDeLaRed() = runTest {
        assertFailsWith<IllegalArgumentException> { app(HttpStatusCode.OK, "{}").anularVenta(5, "ab") }
    }

    @Test
    fun vendedorNoPuedeAnular() = runTest {
        val r = app(HttpStatusCode.Forbidden, """{"detail":"Permiso insuficiente"}""").anularVenta(5, "Motivo valido")
        assertTrue(r is ResultadoAccion.Rechazada && r.texto.contains("dueño"), r.toString())
    }
}
