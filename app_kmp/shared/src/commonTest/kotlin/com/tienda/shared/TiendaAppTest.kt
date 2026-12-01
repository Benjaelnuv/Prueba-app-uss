package com.tienda.shared

import com.tienda.shared.dominio.Dinero
import com.tienda.shared.ResultadoAccion
import com.tienda.shared.red.ClienteTienda
import com.tienda.shared.sync.ColaSincronizacion
import com.tienda.shared.sync.EstadoOperacion
import com.tienda.shared.sync.MENSAJE_DUPLICADA
import com.tienda.shared.sync.MemoriaAlmacen
import com.tienda.shared.sync.SESION_PRUEBA
import com.tienda.shared.sync.Identidad
import com.tienda.shared.sesion.AlmacenSesion
import com.tienda.shared.sesion.SesionGuardada
import com.tienda.shared.sync.Motivo
import com.tienda.shared.dominio.Milesimas
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.http.content.TextContent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Pruebas end-to-end de la fachada: UI -> TiendaApp -> cola -> ClienteTienda -> (servidor simulado MockEngine).
 */
class TiendaAppTest {

    private class Servidor {
        var enLinea = true
        val ventas = mutableMapOf<String, String>()     // uuid -> cuerpo
        val encargosEntregados = mutableSetOf<Long>()
        val encargosCancelados = mutableSetOf<Long>()
        val cuerpos = mutableListOf<String>()
        var perderRespuestaUnaVez = false
        var tokenValido: String? = "token-de-prueba"
        var nuevoToken = "token-nuevo"

        fun MockRequestHandleScope.manejar(req: HttpRequestData): HttpResponseData {
            if (!enLinea) throw java.io.IOException("sin red")
            val cuerpo = (req.body as? TextContent)?.text ?: ""
            val ruta = req.url.encodedPath
            if (ruta == "/api/auth/login") {
                tokenValido = nuevoToken
                return respond("""{"access_token":"$nuevoToken","rol":"dueno","local_id":"L1","usuario_id":"U1","expira_en":"2030-01-01T00:00:00+00:00"}""",
                    HttpStatusCode.OK, headersOf("Content-Type", "application/json"))
            }
            val autorizado = req.headers[io.ktor.http.HttpHeaders.Authorization] == "Bearer $tokenValido"
            if (!autorizado) return respond("""{"detail":"Token inválido o ausente"}""",
                HttpStatusCode.Unauthorized, headersOf("Content-Type", "application/json"))
            cuerpos += cuerpo
            val json = { contenido: String -> respond(contenido, HttpStatusCode.fromValue(200), headersOf("Content-Type", "application/json")) }
            return when {
                ruta == "/api/ventas" -> {
                    val uuid = Regex("\"client_uuid\":\"([^\"]+)\"").find(cuerpo)!!.groupValues[1]
                    val previo = ventas[uuid]
                    if (previo == null) {
                        ventas[uuid] = cuerpo
                        if (perderRespuestaUnaVez) {
                            perderRespuestaUnaVez = false
                            throw java.io.IOException("respuesta perdida")
                        }
                        respond("""{"id":${ventas.size},"total":"2000.00","medio_pago":"efectivo","duplicada":false}""",
                            HttpStatusCode.Created, headersOf("Content-Type", "application/json"))
                    } else if (previo == cuerpo) {
                        json("""{"id":1,"total":"2000.00","medio_pago":"efectivo","duplicada":true}""")
                    } else {
                        respond("""{"detail":"Este client_uuid ya se usó con un contenido distinto"}""",
                            HttpStatusCode.Conflict, headersOf("Content-Type", "application/json"))
                    }
                }
                ruta.matches(Regex("/api/encargos/\\d+/entregar")) -> {
                    val id = ruta.split("/")[3].toLong()
                    if (id in encargosCancelados) {
                        respond("""{"detail":"No se puede entregar un encargo cancelado"}""",
                            HttpStatusCode.Conflict, headersOf("Content-Type", "application/json"))
                    } else {
                        val duplicada = !encargosEntregados.add(id)
                        json("""{"encargo_id":$id,"estado":"entregado","venta_id":9,"total":"4000.00","medio_pago":"efectivo","duplicada":$duplicada}""")
                    }
                }
                ruta.matches(Regex("/api/encargos/\\d+/cancelar")) -> {
                    val id = ruta.split("/")[3].toLong()
                    if (id in encargosEntregados) {
                        respond("""{"detail":"No se puede cancelar un encargo ya entregado"}""",
                            HttpStatusCode.Conflict, headersOf("Content-Type", "application/json"))
                    } else {
                        val duplicada = !encargosCancelados.add(id)
                        json("""{"encargo_id":$id,"estado":"cancelado","duplicada":$duplicada}""")
                    }
                }
                else -> json("""{"id":1,"duplicada":false}""")
            }
        }
    }

    private suspend fun montar(servidor: Servidor, sesiones: MemoriaSesion? = null): Pair<TiendaApp, MemoriaAlmacen> {
        val engine = MockEngine { req -> servidor.run { manejar(req) } }
        val almacen = MemoriaAlmacen()
        val cliente = ClienteTienda("http://test.local", engine)
        cliente.fijarToken("token-de-prueba")
        val cola = ColaSincronizacion(almacen, cliente)
        cola.fijarIdentidad(SESION_PRUEBA)
        return TiendaApp(cliente, almacen, almacen, cola, sesiones) to almacen
    }

    @Test
    fun ventaSinRedSePersisteYLlegaUnaSolaVezConElMismoUuid() = runTest {
        val servidor = Servidor().apply { enLinea = false }
        val (app, almacen) = montar(servidor)

        val uuid = app.registrarVenta(mapOf(1L to 2), "efectivo", "Ana")
        assertEquals(1, almacen.filas.size)
        assertEquals(uuid, almacen.filas.single().clientUuid, "el uuid se guarda antes de enviar")

        assertTrue(app.sincronizar().motivo != null)
        assertEquals("Sin conexión · pendientes: 1", app.estadoSync.value.etiqueta)

        servidor.enLinea = true
        assertEquals(1, app.sincronizar().sincronizadas)
        assertEquals(1, servidor.ventas.size)
        assertEquals(EstadoOperacion.SINCRONIZADA, almacen.filas.single().estado)
        assertEquals("Sincronizado", app.estadoSync.value.etiqueta)
    }

    @Test
    fun respuestaPerdidaNoDuplicaLaVentaEnElServidor() = runTest {
        val servidor = Servidor().apply { perderRespuestaUnaVez = true }
        val (app, almacen) = montar(servidor)
        app.registrarVenta(mapOf(1L to 1), "efectivo")

        app.sincronizar()                                   // el servidor aplicó, el cliente no recibió nada
        assertEquals(EstadoOperacion.PENDIENTE, almacen.filas.single().estado)

        val reintento = app.sincronizar()
        assertEquals(1, reintento.sincronizadas)
        assertEquals(MENSAJE_DUPLICADA, almacen.filas.single().mensaje)
        assertEquals(1, servidor.ventas.size, "una sola venta en el servidor")
    }

    @Test
    fun entregarEncargoDosVecesNoCobraDosVeces() = runTest {
        val servidor = Servidor()
        val (app, almacen) = montar(servidor)
        app.entregarEncargo(5, "efectivo")
        app.entregarEncargo(5, "tarjeta")
        val r = app.sincronizar()
        assertEquals(2, r.sincronizadas)
        assertEquals(1, servidor.encargosEntregados.size)
        assertEquals(MENSAJE_DUPLICADA, almacen.filas[1].mensaje)
    }

    @Test
    fun cancelarUnEncargoEntregadoQuedaEnConflictoConElMotivo() = runTest {
        val servidor = Servidor()
        val (app, almacen) = montar(servidor)
        app.entregarEncargo(8, "efectivo")
        app.sincronizar()
        app.cancelarEncargo(8)
        val r = app.sincronizar()
        assertEquals(1, r.conflictos)
        assertEquals(EstadoOperacion.CONFLICTO, almacen.filas.last().estado)
        assertEquals("No se puede cancelar un encargo ya entregado", almacen.filas.last().mensaje)
        assertEquals("Sincronizado · 1 con conflicto", app.estadoSync.value.etiqueta)
    }

    @Test
    fun montosYCantidadesSeEnvianComoTextoExacto() = runTest {
        val servidor = Servidor()
        val (app, _) = montar(servidor)
        app.pagarFiado(3, Dinero.parse("2000"), "efectivo")
        app.registrarMovimiento(4, "merma", Milesimas.parse("12.5"), "pan")
        app.sincronizar()
        assertTrue(servidor.cuerpos.any { it.contains("\"monto\":\"2000.00\"") }, servidor.cuerpos.toString())
        assertTrue(servidor.cuerpos.any { it.contains("\"cantidad\":\"12.500\"") }, servidor.cuerpos.toString())
    }

    // ---------------------------------------------------------------- resultados por acción

    @Test
    fun resultadoPendienteCuandoNoHayRed() = runTest {
        val servidor = Servidor().apply { enLinea = false }
        val (app, _) = montar(servidor)
        val uuid = app.registrarVenta(mapOf(1L to 1), "efectivo")
        val r = app.enviarYResumir(uuid)
        assertTrue(r is ResultadoAccion.Pendiente, r.toString())
        assertTrue(r.texto.contains("se enviará al recuperar señal"))
    }

    @Test
    fun resultadoSincronizadaCuandoHayRed() = runTest {
        val (app, _) = montar(Servidor())
        val r = app.enviarYResumir(app.registrarVenta(mapOf(1L to 1), "efectivo"))
        assertTrue(r is ResultadoAccion.Sincronizada, r.toString())
    }

    @Test
    fun resultadoConflictoMuestraEl409SinReenviar() = runTest {
        val servidor = Servidor()
        val (app, almacen) = montar(servidor)
        val uuid = "uuid-conflicto"
        // Dos operaciones con el MISMO client_uuid y contenido distinto (un bug del cliente, o un reintento alterado)
        app.cola.encolar("venta", uuid, "POST", "/api/ventas",
            """{"client_uuid":"$uuid","medio_pago":"efectivo","cliente_nombre":"","items":[{"almuerzo_id":1,"cantidad":1}]}""")
        app.cola.encolar("venta", uuid, "POST", "/api/ventas",
            """{"client_uuid":"$uuid","medio_pago":"efectivo","cliente_nombre":"","items":[{"almuerzo_id":1,"cantidad":7}]}""")

        val r = app.enviarYResumir(uuid)
        assertTrue(r is ResultadoAccion.Conflicto, r.toString())
        assertTrue(r.texto.contains("409"), r.texto)
        assertEquals(EstadoOperacion.CONFLICTO, almacen.filas.last().estado)

        val envios = servidor.cuerpos.size
        app.sincronizar()
        assertEquals(envios, servidor.cuerpos.size, "el conflicto 409 no se reenvía")
    }

    // ---------------------------------------------------------------- sesión y expiración

    @Test
    fun laSesionSobreviveAlReinicioYSeRestauraSinPedirClave() = runTest {
        val sesiones = MemoriaSesion()
        val servidor = Servidor()
        val (app, _) = montar(servidor, sesiones)
        app.iniciarSesion("dueno@x.cl", "clave")
        assertEquals("dueno@x.cl", sesiones.guardada?.email)

        // "Reinicio": app nueva, mismo almacenamiento seguro
        val (nueva, _) = montar(servidor, sesiones)
        val restaurada = nueva.restaurarSesion()
        assertEquals("token-nuevo", restaurada?.token)
        assertEquals(Identidad("L1", "U1"), nueva.cola.identidadActiva)
    }

    @Test
    fun cerrarSesionBorraElTokenPeroNoElOutbox() = runTest {
        val sesiones = MemoriaSesion()
        val servidor = Servidor()
        val (app, almacen) = montar(servidor, sesiones)
        app.iniciarSesion("dueno@x.cl", "clave")
        servidor.enLinea = false
        app.registrarVenta(mapOf(1L to 1), "efectivo")
        val pendientes = app.cerrarSesion()
        assertEquals(1L, pendientes)
        assertEquals(null, sesiones.guardada)
        assertEquals(1, almacen.filas.size, "las operaciones pendientes se conservan")
    }

    @Test
    fun expiracionPausaLaColaYAlReingresarSeEnviaCadaOperacionUnaVez() = runTest {
        val sesiones = MemoriaSesion()
        val servidor = Servidor()
        val (app, almacen) = montar(servidor, sesiones)
        val uuid = app.registrarVenta(mapOf(1L to 1), "efectivo")
        servidor.tokenValido = "token-caducado"          // el token del equipo ya no vale

        val r = app.sincronizar()
        assertEquals(Motivo.SESION_EXPIRADA, r.motivo)
        assertEquals(EstadoOperacion.PENDIENTE, almacen.filas.single().estado, "el outbox no se borra")
        assertEquals(0, servidor.ventas.size)

        app.iniciarSesion("dueno@x.cl", "clave")          // reingreso: token nuevo
        val enviadas = app.sincronizar()
        assertEquals(1, enviadas.sincronizadas)
        assertEquals(1, servidor.ventas.size)
        assertEquals(uuid, almacen.filas.single().clientUuid)
    }
}

/** Almacenamiento de sesión en memoria para pruebas. */
class MemoriaSesion : AlmacenSesion {
    var guardada: SesionGuardada? = null
    override suspend fun guardar(sesion: SesionGuardada) { guardada = sesion }
    override suspend fun leer(): SesionGuardada? = guardada
    override suspend fun borrar() { guardada = null }
}
