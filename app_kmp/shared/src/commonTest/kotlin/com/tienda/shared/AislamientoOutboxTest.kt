package com.tienda.shared

import com.tienda.shared.dominio.Milesimas
import com.tienda.shared.red.ClienteTienda
import com.tienda.shared.sesion.AlmacenSesion
import com.tienda.shared.sesion.SesionGuardada
import com.tienda.shared.sync.AlmacenOutbox
import com.tienda.shared.sync.ColaSincronizacion
import com.tienda.shared.sync.EstadoOperacion
import com.tienda.shared.sync.Motivo
import com.tienda.shared.sync.MemoriaAlmacen
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Aislamiento del outbox entre sesiones: una operación creada por una sesión solo se envía
 * con el token de esa misma sesión (mismo local y mismo usuario).
 *
 * Usuarios de prueba:
 *   ana@local1  -> usuario U1, local L1   (token tok-ana)
 *   luis@local1 -> usuario U2, local L1   (token tok-luis)
 *   ana@local2  -> usuario U1, local L2   (token tok-ana-2)  mismo usuario_id, otro local
 */
class AislamientoOutboxTest {

    private val cuentas = mapOf(
        "ana@local1" to Triple("tok-ana", "U1", "L1"),
        "luis@local1" to Triple("tok-luis", "U2", "L1"),
        "ana@local2" to Triple("tok-ana-2", "U1", "L2"),
    )

    /** Servidor simulado: acepta solo los tokens conocidos y registra (token, cuerpo) de cada envío. */
    private inner class Servidor {
        val recibidos = mutableListOf<Pair<String, String>>()   // token usado -> cuerpo
        private val tokens = setOf("tok-ana", "tok-luis", "tok-ana-2")

        fun manejar(scope: MockRequestHandleScope, req: HttpRequestData): HttpResponseData = with(scope) {
            val cuerpo = (req.body as? TextContent)?.text.orEmpty()
            if (req.url.encodedPath == "/api/auth/login") {
                val email = Regex("\"email\":\"([^\"]+)\"").find(cuerpo)!!.groupValues[1]
                val (token, usuario, local) = cuentas.getValue(email)
                return respond(
                    """{"access_token":"$token","rol":"vendedor","local_id":"$local","usuario_id":"$usuario","expira_en":null}""",
                    HttpStatusCode.OK, headersOf("Content-Type", "application/json"))
            }
            val token = req.headers[HttpHeaders.Authorization]?.removePrefix("Bearer ").orEmpty()
            if (token !in tokens) return respond("""{"detail":"Token inválido"}""", HttpStatusCode.Unauthorized,
                headersOf("Content-Type", "application/json"))
            recibidos += token to cuerpo
            return respond("""{"id":1,"total":"1000.00","medio_pago":"efectivo","duplicada":false}""",
                HttpStatusCode.Created, headersOf("Content-Type", "application/json"))
        }
    }

    private class Sesiones : AlmacenSesion {
        var guardada: SesionGuardada? = null
        override suspend fun guardar(sesion: SesionGuardada) { guardada = sesion }
        override suspend fun leer() = guardada
        override suspend fun borrar() { guardada = null }
    }

    private suspend fun montar(servidor: Servidor, almacen: AlmacenOutbox): TiendaApp {
        val engine = MockEngine { req -> servidor.manejar(this, req) }
        val cliente = ClienteTienda("http://test.local", engine)
        return TiendaApp(cliente, almacen, almacen as com.tienda.shared.sync.CacheMenu,
            ColaSincronizacion(almacen, cliente), Sesiones())
    }

    private fun identidadDe(cuenta: String) = cuentas.getValue(cuenta).let {
        com.tienda.shared.sync.Identidad(it.third, it.second)
    }

    @Test
    fun sinSesionActivaNoSePuedeRegistrarNada() = runTest {
        val app = montar(Servidor(), MemoriaAlmacen())
        assertFailsWith<IllegalStateException> { app.registrarVenta(mapOf(1L to 1), "efectivo") }
    }

    @Test
    fun laOperacionDeUnUsuarioNuncaSaleConElTokenDeOtro() = runTest {
        val servidor = Servidor()
        val almacen = MemoriaAlmacen()
        val app = montar(servidor, almacen)

        // Ana registra una venta sin red
        app.iniciarSesion("ana@local1", "x")
        servidor.recibidos.clear()
        val uuidAna = app.registrarVenta(mapOf(1L to 1), "efectivo")
        app.cerrarSesion()

        // Luis entra en el mismo equipo y sincroniza: la venta de Ana NO se envía
        app.iniciarSesion("luis@local1", "x")
        val resumenLuis = app.sincronizar()
        assertEquals(0, resumenLuis.sincronizadas)
        assertTrue(servidor.recibidos.none { it.second.contains(uuidAna) }, "la venta de Ana no debe salir con el token de Luis")
        assertEquals(EstadoOperacion.PENDIENTE, almacen.filas.single { it.clientUuid == uuidAna }.estado)
        assertEquals(1L, app.estadoSync.value.ajenas, "la venta de Ana se cuenta como de otra sesión")
    }

    @Test
    fun alVolverElUsuarioSeEnviaUnaSolaVezConSuPropioToken() = runTest {
        val servidor = Servidor()
        val almacen = MemoriaAlmacen()
        val app = montar(servidor, almacen)
        app.iniciarSesion("ana@local1", "x")
        val uuid = app.registrarVenta(mapOf(1L to 1), "efectivo")
        app.cerrarSesion()
        app.iniciarSesion("luis@local1", "x")
        app.sincronizar()
        app.cerrarSesion()

        servidor.recibidos.clear()
        app.iniciarSesion("ana@local1", "x")
        assertEquals(1, app.sincronizar().sincronizadas)
        app.sincronizar()                                   // segunda pasada: ya no hay nada
        val envios = servidor.recibidos.filter { it.second.contains(uuid) }
        assertEquals(1, envios.size, "una sola vez")
        assertEquals("tok-ana", envios.single().first, "con el token de su dueña")
        assertEquals(EstadoOperacion.SINCRONIZADA, almacen.filas.single { it.clientUuid == uuid }.estado)
    }

    @Test
    fun otroLocalConElMismoIdDeUsuarioTampocoRecibeLaOperacion() = runTest {
        val servidor = Servidor()
        val almacen = MemoriaAlmacen()
        val app = montar(servidor, almacen)
        app.iniciarSesion("ana@local1", "x")
        val uuid = app.registrarVenta(mapOf(1L to 1), "efectivo")
        app.cerrarSesion()

        // Misma persona (U1) pero en el local L2: no es la misma sesión
        app.iniciarSesion("ana@local2", "x")
        servidor.recibidos.clear()
        app.sincronizar()
        assertTrue(servidor.recibidos.none { it.second.contains(uuid) }, "no cruza de local")
    }

    @Test
    fun cerrarSesionInformaSoloLosPendientesDeESaSesion() = runTest {
        val servidor = Servidor()
        val almacen = MemoriaAlmacen()
        val app = montar(servidor, almacen)
        app.iniciarSesion("luis@local1", "x")
        app.registrarVenta(mapOf(1L to 1), "efectivo")
        app.registrarVenta(mapOf(1L to 2), "tarjeta")
        app.cerrarSesion()
        app.iniciarSesion("ana@local1", "x")
        app.registrarVenta(mapOf(1L to 3), "efectivo")
        assertEquals(1L, app.cerrarSesion(), "solo la de Ana")
        assertEquals(3, almacen.filas.count { it.estado == EstadoOperacion.PENDIENTE }, "nada se borró")
    }

    @Test
    fun laColaSinIdentidadNoEnviaNiSeMarcaComoSinConexion() = runTest {
        val servidor = Servidor()
        val almacen = MemoriaAlmacen()
        val cola = ColaSincronizacion(almacen, ClienteTienda("http://test.local",
            MockEngine { req -> servidor.manejar(this, req) }))
        almacen.insertar(com.tienda.shared.sync.NuevaOperacion("venta", "x", "POST", "/api/ventas", "{}", 0L, "L1", "U1"))
        val r = cola.procesarPendientes()
        assertEquals(Motivo.SIN_SESION, r.motivo)
        assertEquals(0, servidor.recibidos.size)
    }

    @Test
    fun laColaNoGuardaContrasenasDeVendedores() = runTest {
        val servidor = Servidor()
        val almacen = MemoriaAlmacen()
        val app = montar(servidor, almacen)
        app.iniciarSesion("ana@local1", "x")
        app.registrarVenta(mapOf(1L to 1), "efectivo")
        app.cambiarCostoInsumo(1L, com.tienda.shared.dominio.Dinero.parse("100"))
        // Alta de vendedor: en línea, nunca en la cola (la contraseña no queda en disco)
        app.crearVendedor("nuevo@local1", "clave-muy-larga-1")
        assertTrue(almacen.filas.none { it.cuerpo.contains("clave-muy-larga-1") })
        assertEquals(0, almacen.filas.count { it.ruta == "/api/usuarios" })
    }
}
