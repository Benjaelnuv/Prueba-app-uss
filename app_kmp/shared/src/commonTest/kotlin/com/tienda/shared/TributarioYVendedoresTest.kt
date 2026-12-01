package com.tienda.shared

import com.tienda.shared.dominio.Documento
import com.tienda.shared.dominio.TipoDocumento
import com.tienda.shared.red.ClienteTienda
import com.tienda.shared.red.ErrorApi
import com.tienda.shared.sync.AlmacenOutbox
import com.tienda.shared.sync.ColaSincronizacion
import com.tienda.shared.sync.EstadoOperacion
import com.tienda.shared.sync.Identidad
import com.tienda.shared.sync.MemoriaAlmacen
import com.tienda.shared.sync.Motivo
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val JSON = "application/json"

/** Servidor simulado con respuestas configurables por ruta. */
private class Api {
    val cuerpos = mutableListOf<String>()
    var accesoRevocado = false
    var loginCodigo = 200
    val vendedores = mutableListOf("""{"id":"V1","email":"ana@x.cl","activo":true}""")

    fun MockRequestHandleScope.manejar(req: HttpRequestData): HttpResponseData {
        val cuerpo = (req.body as? TextContent)?.text.orEmpty()
        val ruta = req.url.encodedPath
        return when {
            ruta == "/api/auth/login" && loginCodigo == 429 ->
                respond("""{"detail":"Demasiados intentos fallidos. Espere antes de volver a intentar."}""",
                    HttpStatusCode.TooManyRequests, headersOf("Content-Type", JSON))
            ruta == "/api/auth/login" ->
                respond("""{"access_token":"tok","rol":"dueno","local_id":"L1","usuario_id":"U1","expira_en":null}""",
                    HttpStatusCode.OK, headersOf("Content-Type", JSON))
            ruta == "/api/usuarios" && req.method.value == "GET" ->
                respond("[${vendedores.joinToString(",")}]", HttpStatusCode.OK, headersOf("Content-Type", JSON))
            ruta.startsWith("/api/usuarios/") && req.method.value == "PATCH" ->
                respond("""{"id":"V1","email":"ana@x.cl","activo":${cuerpo.contains("true")}}""",
                    HttpStatusCode.OK, headersOf("Content-Type", JSON))
            ruta == "/api/ventas" -> {
                cuerpos += cuerpo
                if (accesoRevocado) respond("""{"detail":"Usuario desactivado"}""",
                    HttpStatusCode.Forbidden, headersOf("Content-Type", JSON))
                else respond("""{"id":1,"total":"1190.00","medio_pago":"efectivo","duplicada":false}""",
                    HttpStatusCode.Created, headersOf("Content-Type", JSON))
            }
            else -> respond("{}", HttpStatusCode.OK, headersOf("Content-Type", JSON))
        }
    }
}

class TributarioYVendedoresTest {

    private suspend fun montar(api: Api): Triple<TiendaApp, AlmacenOutbox, ClienteTienda> {
        val engine = MockEngine { req -> api.run { manejar(req) } }
        val almacen = MemoriaAlmacen()
        val cliente = ClienteTienda("http://test.local", engine)
        cliente.fijarToken("tok")
        val cola = ColaSincronizacion(almacen, cliente)
        cola.fijarIdentidad(Identidad("L1", "U1"))
        return Triple(TiendaApp(cliente, almacen, almacen, cola), almacen, cliente)
    }

    @Test
    fun ventaInternaNoAgregaCamposTributariosAlJson() = runTest {
        val api = Api()
        val (app, _, _) = montar(api)
        app.registrarVenta(mapOf(1L to 1), "efectivo")
        app.sincronizar()
        assertFalse(api.cuerpos.single().contains("tipo_documento"), api.cuerpos.single())
        assertFalse(api.cuerpos.single().contains("rut_cliente"))
    }

    @Test
    fun facturaEnviaRutNormalizadoYFolio() = runTest {
        val api = Api()
        val (app, _, _) = montar(api)
        app.registrarVenta(mapOf(1L to 1), "transferencia", "",
            Documento(TipoDocumento.FACTURA, folio = "F-77", rut = "12.345.678-5"))
        app.sincronizar()
        val cuerpo = api.cuerpos.single()
        assertTrue(cuerpo.contains("\"tipo_documento\":\"factura\""), cuerpo)
        assertTrue(cuerpo.contains("\"rut_cliente\":\"12345678-5\""), cuerpo)
        assertTrue(cuerpo.contains("\"folio_documento\":\"F-77\""), cuerpo)
    }

    @Test
    fun facturaSinRutValidoNoSeEncolaNada() = runTest {
        val api = Api()
        val (app, almacen, _) = montar(api)
        assertFailsWith<IllegalArgumentException> {
            app.registrarVenta(mapOf(1L to 1), "efectivo", "", Documento(TipoDocumento.FACTURA, rut = "12.345.678-4"))
        }
        assertEquals(0, almacen.recientes(10).size)
    }

    @Test
    fun accesoRevocadoPausaLaColaSinMarcarNadaComoRechazado() = runTest {
        val api = Api()
        val (app, almacen, _) = montar(api)
        val uuid = app.registrarVenta(mapOf(1L to 1), "efectivo")
        api.accesoRevocado = true
        val resumen = app.sincronizar()
        assertEquals(Motivo.ACCESO_REVOCADO, resumen.motivo)
        assertEquals(EstadoOperacion.PENDIENTE, almacen.recientes(1).single().estado, "queda guardada, no rechazada")
        assertTrue(app.estadoSync.value.etiqueta.contains("Acceso revocado"))
        assertEquals(uuid, almacen.recientes(1).single().clientUuid)
    }

    @Test
    fun loginConRateLimitDaErrorApi429ConTiempoDeEspera() = runTest {
        val api = Api().apply { loginCodigo = 429 }
        val (_, _, cliente) = montar(api)
        val error = assertFailsWith<ErrorApi> { cliente.login("ana@x.cl", "clave") }
        assertEquals(429, error.codigo)
    }

    @Test
    fun vendedoresSeListanYSeDesactivanEnLinea() = runTest {
        val api = Api()
        val (app, almacen, _) = montar(api)
        val lista = app.vendedores()
        assertEquals("ana@x.cl", lista.single().email)
        val r = app.cambiarAccesoVendedor("V1", activo = false)
        assertTrue(r is com.tienda.shared.ResultadoAccion.Sincronizada, r.toString())
        assertTrue(r.texto.contains("desactivado"))
        assertEquals(0, almacen.recientes(10).size, "la revocación no pasa por la cola")
    }
}
