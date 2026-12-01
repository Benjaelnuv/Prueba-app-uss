package com.tienda.shared.sync

import com.tienda.shared.red.EnvioRed
import com.tienda.shared.red.RespuestaCruda
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Almacén en memoria para probar la lógica de la cola sin SQLite. */
class MemoriaAlmacen : AlmacenOutbox, CacheMenu {
    val filas = mutableListOf<OperacionOutbox>()
    private var secuencia = 0L
    private var menuGuardado: List<com.tienda.shared.dominio.Almuerzo> = emptyList()

    override suspend fun guardarMenu(almuerzos: List<com.tienda.shared.dominio.Almuerzo>) { menuGuardado = almuerzos }
    override suspend fun menu() = menuGuardado

    override suspend fun insertar(op: NuevaOperacion): Long {
        val id = ++secuencia
        filas += OperacionOutbox(id, op.tipo, op.clientUuid, op.metodo, op.ruta, op.cuerpo,
            EstadoOperacion.PENDIENTE, 0, null, op.creadoEn, op.localId, op.usuarioId)
        return id
    }

    override suspend fun pendientesDe(identidad: Identidad) = filas.filter {
        it.estado == EstadoOperacion.PENDIENTE && it.localId == identidad.localId && it.usuarioId == identidad.usuarioId
    }
    override suspend fun contarPendientesDe(identidad: Identidad) = pendientesDe(identidad).size.toLong()
    override suspend fun contarPendientesTotal() = filas.count { it.estado == EstadoOperacion.PENDIENTE }.toLong()
    override suspend fun recientes(limite: Int) = filas.takeLast(limite).reversed()
    override suspend fun contar(estado: EstadoOperacion) = filas.count { it.estado == estado }.toLong()

    override suspend fun cambiarEstado(id: Long, estado: EstadoOperacion, mensaje: String?) {
        val i = filas.indexOfFirst { it.id == id }
        filas[i] = filas[i].copy(estado = estado, mensaje = mensaje)
    }

    override suspend fun registrarIntento(id: Long, mensaje: String?) {
        val i = filas.indexOfFirst { it.id == id }
        filas[i] = filas[i].copy(intentos = filas[i].intentos + 1, mensaje = mensaje)
    }

    fun estado(id: Long) = filas.first { it.id == id }.estado
}

val SESION_PRUEBA = Identidad("L1", "U1")

/** Servidor simulado con la misma semántica de idempotencia que el backend. */
class ServidorFalso : EnvioRed {
    val ventasAplicadas = mutableMapOf<String, String>()   // client_uuid -> cuerpo original
    val envios = mutableListOf<String>()                   // cuerpos recibidos, en orden
    var respuestaForzada: (() -> RespuestaCruda?)? = null  // para simular caídas, 5xx, 401...

    override suspend fun enviar(metodo: String, ruta: String, cuerpoJson: String?): RespuestaCruda {
        envios += cuerpoJson ?: ""
        respuestaForzada?.invoke()?.let { return it }
        val uuid = Regex("\"client_uuid\"\\s*:\\s*\"([^\"]+)\"").find(cuerpoJson ?: "")?.groupValues?.get(1)
            ?: return RespuestaCruda.Recibida(422, """{"detail":"sin client_uuid"}""")
        val original = ventasAplicadas[uuid]
        return when {
            original == null -> {
                ventasAplicadas[uuid] = cuerpoJson!!
                RespuestaCruda.Recibida(201, """{"id":${ventasAplicadas.size},"total":"1000.00","medio_pago":"efectivo","duplicada":false}""")
            }
            original == cuerpoJson -> RespuestaCruda.Recibida(200, """{"id":1,"total":"1000.00","medio_pago":"efectivo","duplicada":true}""")
            else -> RespuestaCruda.Recibida(409, """{"detail":"Este client_uuid ya se usó con un contenido distinto"}""")
        }
    }
}

class ColaSincronizacionTest {

    private fun cuerpo(uuid: String, cantidad: Int = 1) =
        """{"client_uuid":"$uuid","medio_pago":"efectivo","items":[{"almuerzo_id":1,"cantidad":$cantidad}]}"""

    @Test
    fun respuesta200ConfirmaYNoSeReenvia() = runTest {
        val almacen = MemoriaAlmacen()
        val servidor = ServidorFalso()
        val cola = ColaSincronizacion(almacen, servidor)
        cola.fijarIdentidad(SESION_PRUEBA)
        val id = cola.encolar("venta", "u1", "POST", "/api/ventas", cuerpo("u1"))

        val r = cola.procesarPendientes()
        assertEquals(1, r.sincronizadas)
        assertEquals(EstadoOperacion.SINCRONIZADA, almacen.estado(id))

        cola.procesarPendientes()                 // segunda pasada: nada que enviar
        assertEquals(1, servidor.envios.size)
    }

    @Test
    fun reintentoDuplicadoSeTrataComoExitoSinMensajeDeError() = runTest {
        val almacen = MemoriaAlmacen()
        val servidor = ServidorFalso()
        val cola = ColaSincronizacion(almacen, servidor)
        cola.fijarIdentidad(SESION_PRUEBA)
        servidor.ventasAplicadas["u1"] = cuerpo("u1")     // el servidor ya lo tenía (respuesta perdida)
        val id = cola.encolar("venta", "u1", "POST", "/api/ventas", cuerpo("u1"))

        cola.procesarPendientes()
        assertEquals(EstadoOperacion.SINCRONIZADA, almacen.estado(id))
        assertEquals(MENSAJE_DUPLICADA, almacen.filas.first().mensaje)
    }

    @Test
    fun conflicto409NoSeReintentaYNoBloqueaLasDemas() = runTest {
        val almacen = MemoriaAlmacen()
        val servidor = ServidorFalso()
        val cola = ColaSincronizacion(almacen, servidor)
        cola.fijarIdentidad(SESION_PRUEBA)
        servidor.ventasAplicadas["u1"] = cuerpo("u1", cantidad = 1)
        val conflicto = cola.encolar("venta", "u1", "POST", "/api/ventas", cuerpo("u1", cantidad = 9))
        val otra = cola.encolar("venta", "u2", "POST", "/api/ventas", cuerpo("u2"))

        val r = cola.procesarPendientes()
        assertEquals(1, r.conflictos)
        assertEquals(EstadoOperacion.CONFLICTO, almacen.estado(conflicto))
        assertEquals(EstadoOperacion.SINCRONIZADA, almacen.estado(otra))
        assertTrue(almacen.filas.first { it.id == conflicto }.mensaje!!.contains("contenido distinto"))

        cola.procesarPendientes()
        assertEquals(2, servidor.envios.size, "el conflicto no debe reenviarse")
        assertEquals(EstadoOperacion.CONFLICTO, almacen.estado(conflicto))
    }

    @Test
    fun cuandoNoHayRedQuedaPendienteYLuegoSeEnviaUnaSolaVez() = runTest {
        val almacen = MemoriaAlmacen()
        val servidor = ServidorFalso()
        val cola = ColaSincronizacion(almacen, servidor)
        cola.fijarIdentidad(SESION_PRUEBA)
        val a = cola.encolar("venta", "a", "POST", "/api/ventas", cuerpo("a"))
        val b = cola.encolar("venta", "b", "POST", "/api/ventas", cuerpo("b"))

        servidor.respuestaForzada = { RespuestaCruda.SinConexion }
        val sinRed = cola.procesarPendientes()
        assertEquals(Motivo.SIN_CONEXION, sinRed.motivo)
        assertEquals(2, sinRed.pendientesRestantes)
        assertEquals(EstadoOperacion.PENDIENTE, almacen.estado(a))
        assertEquals("Sin conexión · pendientes: 2", cola.estado.value.etiqueta)

        servidor.respuestaForzada = null               // se recupera la conexión
        val recuperado = cola.procesarPendientes()
        assertEquals(2, recuperado.sincronizadas)
        assertEquals(EstadoOperacion.SINCRONIZADA, almacen.estado(b))
        assertEquals(listOf("a", "b"), servidor.ventasAplicadas.keys.toList(), "orden de creación")
        assertEquals(3, servidor.envios.size, "1 intento sin red + 2 envíos reales; ninguno duplicado")
        assertEquals(2, servidor.ventasAplicadas.size)
    }

    @Test
    fun respuestaPerdidaTrasAplicarLaVentaNoDuplicaNada() = runTest {
        val almacen = MemoriaAlmacen()
        val servidor = ServidorFalso()
        val cola = ColaSincronizacion(almacen, servidor)
        cola.fijarIdentidad(SESION_PRUEBA)
        cola.encolar("venta", "x", "POST", "/api/ventas", cuerpo("x"))

        // El servidor aplica la venta pero la respuesta se pierde en el camino:
        var primera = true
        servidor.respuestaForzada = {
            if (primera) {
                primera = false
                servidor.ventasAplicadas["x"] = cuerpo("x")   // aplicada en el servidor
                RespuestaCruda.SinConexion                   // …pero el cliente no lo sabe
            } else null
        }
        cola.procesarPendientes()
        assertEquals(1, cola.procesarPendientes().sincronizadas)
        assertEquals(1, servidor.ventasAplicadas.size, "una sola venta en el servidor")
    }

    @Test
    fun error401DetieneLaColaYAvisaSesionExpirada() = runTest {
        val almacen = MemoriaAlmacen()
        val servidor = ServidorFalso()
        val cola = ColaSincronizacion(almacen, servidor)
        cola.fijarIdentidad(SESION_PRUEBA)
        cola.encolar("venta", "k", "POST", "/api/ventas", cuerpo("k"))
        servidor.respuestaForzada = { RespuestaCruda.Recibida(401, """{"detail":"Token inválido"}""") }

        val r = cola.procesarPendientes()
        assertEquals(Motivo.SESION_EXPIRADA, r.motivo)
        assertEquals(1, r.pendientesRestantes)
        assertEquals("Sesión expirada · inicie sesión", cola.estado.value.etiqueta)
    }

    @Test
    fun error500SeReintentaMasTardeYErrorDefinitivoSeRechaza() = runTest {
        val almacen = MemoriaAlmacen()
        val servidor = ServidorFalso()
        val cola = ColaSincronizacion(almacen, servidor)
        cola.fijarIdentidad(SESION_PRUEBA)
        val id = cola.encolar("venta", "s", "POST", "/api/ventas", cuerpo("s"))
        servidor.respuestaForzada = { RespuestaCruda.Recibida(503, "caído") }
        assertEquals(Motivo.SERVIDOR_NO_DISPONIBLE, cola.procesarPendientes().motivo)
        assertEquals(EstadoOperacion.PENDIENTE, almacen.estado(id))

        servidor.respuestaForzada = { RespuestaCruda.Recibida(422, """{"detail":"Datos inválidos"}""") }
        cola.procesarPendientes()
        assertEquals(EstadoOperacion.RECHAZADA, almacen.estado(id))
        assertEquals("Datos inválidos", almacen.filas.first().mensaje)
    }

    @Test
    fun laEsperaCreceConLosFallosYTieneTope() {
        assertEquals(10_000L, esperaTrasFallos(0))
        assertEquals(5_000L, esperaTrasFallos(1))
        assertEquals(10_000L, esperaTrasFallos(2))
        assertEquals(40_000L, esperaTrasFallos(4))
        assertEquals(60_000L, esperaTrasFallos(9))
    }

    @Test
    fun esDuplicadaLeeElFlagDelServidor() {
        assertTrue(esDuplicada("""{"id":1,"duplicada":true}"""))
        assertTrue(esDuplicada("""{"duplicado": true}"""))
        assertEquals(false, esDuplicada("""{"id":1,"duplicada":false}"""))
    }

    @Test
    fun elUuidSeGeneraUnaSolaVezPorOperacion() {
        val a = nuevoClientUuid()
        val b = nuevoClientUuid()
        assertTrue(a != b)
        assertEquals(36, a.length)
    }
}

class DespertarColaTest {
    @Test
    fun despertarEnviaAlInstanteSinEsperarElCicloDeDiez() = kotlinx.coroutines.test.runTest {
        val almacen = MemoriaAlmacen()
        val servidor = ServidorFalso()
        val cola = ColaSincronizacion(almacen, servidor)
        cola.fijarIdentidad(SESION_PRUEBA)
        backgroundScope.launch { cola.bucleDeReintentos() }
        runCurrent()                                        // primera pasada: cola vacía, duerme 10 s

        val id = cola.encolar("venta", "d1", "POST", "/api/ventas",
            """{"client_uuid":"d1","medio_pago":"efectivo","items":[{"almuerzo_id":1,"cantidad":1}]}""")
        assertEquals(EstadoOperacion.PENDIENTE, almacen.estado(id))

        cola.despertar()                                    // llega la señal del sistema
        runCurrent()                                        // sin avanzar el reloj virtual
        assertEquals(EstadoOperacion.SINCRONIZADA, almacen.estado(id))
        assertEquals(1, servidor.envios.size)
    }

    @Test
    fun variosDespertaresSeguidosNoDuplicanEnvios() = kotlinx.coroutines.test.runTest {
        val almacen = MemoriaAlmacen()
        val servidor = ServidorFalso()
        val cola = ColaSincronizacion(almacen, servidor)
        cola.fijarIdentidad(SESION_PRUEBA)
        backgroundScope.launch { cola.bucleDeReintentos() }
        runCurrent()
        cola.encolar("venta", "e1", "POST", "/api/ventas",
            """{"client_uuid":"e1","medio_pago":"efectivo","items":[{"almuerzo_id":1,"cantidad":1}]}""")
        repeat(5) { cola.despertar() }
        runCurrent()
        assertEquals(1, servidor.envios.size)
    }
}
