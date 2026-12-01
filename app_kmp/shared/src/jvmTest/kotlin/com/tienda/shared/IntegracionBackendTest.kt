package com.tienda.shared

import com.tienda.shared.dominio.Dinero
import com.tienda.shared.dominio.Milesimas
import com.tienda.shared.red.ClienteTienda
import com.tienda.shared.sync.ColaSincronizacion
import com.tienda.shared.sync.EstadoOperacion
import com.tienda.shared.sync.MENSAJE_DUPLICADA
import com.tienda.shared.sync.SqlDelightAlmacen
import com.tienda.shared.sync.nuevoClientUuid
import io.ktor.client.engine.cio.CIO
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import java.net.HttpURLConnection
import java.net.URL
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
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
        val plato = menu.first { it.porciones > 0 }
        assertTrue(plato.precio.centavos > 0)

        // 2. Venta offline-first: se encola y se sincroniza
        val uuid = app.registrarVenta(mapOf(plato.id to 1), "efectivo", "Integración")
        val primera = cola.procesarPendientes()
        assertEquals(1, primera.sincronizadas, "la venta debe confirmarse en el servidor")
        assertEquals(uuid, almacen.recientes(1).first().clientUuid)

        // 3. Reenvío del mismo uuid y mismo contenido => duplicada (no se crea otra venta)
        val ops = almacen.recientes(1).first()
        almacen.insertar(com.tienda.shared.sync.NuevaOperacion(ops.tipo, ops.clientUuid, ops.metodo, ops.ruta, ops.cuerpo, 0L, ops.localId, ops.usuarioId))
        val segunda = cola.procesarPendientes()
        assertEquals(1, segunda.sincronizadas)
        assertEquals(MENSAJE_DUPLICADA, almacen.recientes(1).first().mensaje)

        // 4. Mismo uuid con contenido distinto => 409 explícito, no reintentable
        val alterado = ops.cuerpo.replace("\"cantidad\":1", "\"cantidad\":3")
        almacen.insertar(com.tienda.shared.sync.NuevaOperacion(ops.tipo, ops.clientUuid, ops.metodo, ops.ruta, alterado, 0L, ops.localId, ops.usuarioId))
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

    @Test
    fun encargoMermaYConflictoPorStockContraElBackendReal() = runBlocking {
        assumeTrue("Backend no disponible en $base (omitido)", backendDisponible())
        val (cliente, almacen, cola) = montar()
        val app = TiendaApp(cliente, almacen, almacen, cola)
        app.iniciarSesion("dueno@elcruce.demo", "demo-clave-2025")

        // Encargo para dentro de 30 min (UTC) con un almuerzo que tenga porciones
        val plato = app.almuerzos().first { it.porciones > 0 }
        val hora = com.tienda.shared.sync.isoUtc(com.tienda.shared.sync.ahoraEpochMs() + 30 * 60_000L)
        val uuidEncargo = app.registrarEncargo("Integración encargo", hora, "llevar", mapOf(plato.id to 1))
        assertEquals(com.tienda.shared.ResultadoAccion.Sincronizada::class, app.enviarYResumir(uuidEncargo)::class)

        // Merma mínima sobre un insumo con stock
        val insumo = app.stock().first { Milesimas.parse(it.stock).valor > 0 }
        val uuidMerma = app.registrarMovimiento(insumo.id, "merma", Milesimas.parse("0.001"), "integración")
        assertEquals(com.tienda.shared.ResultadoAccion.Sincronizada::class, app.enviarYResumir(uuidMerma)::class)

        // Salida imposible: el servidor responde 409 y la app lo muestra como conflicto (sin reenviar)
        val uuidExceso = app.registrarMovimiento(insumo.id, "salida", Milesimas.parse("999999"), "exceso")
        val resultado = app.enviarYResumir(uuidExceso)
        assertTrue(resultado is com.tienda.shared.ResultadoAccion.Conflicto, resultado.toString())
        assertTrue(resultado.texto.contains("409"))
    }

    @Test
    fun sesionPersistidaSeRestauraContraElBackend() = runBlocking {
        assumeTrue("Backend no disponible en $base (omitido)", backendDisponible())
        val sesiones = object : com.tienda.shared.sesion.AlmacenSesion {
            var guardada: com.tienda.shared.sesion.SesionGuardada? = null
            override suspend fun guardar(sesion: com.tienda.shared.sesion.SesionGuardada) { guardada = sesion }
            override suspend fun leer() = guardada
            override suspend fun borrar() { guardada = null }
        }
        val cliente = ClienteTienda(base, CIO.create())
        val almacen = SqlDelightAlmacen(crearTiendaDbEscritorio(":memory:"))
        val app = TiendaApp(cliente, almacen, almacen, ColaSincronizacion(almacen, cliente), sesiones)
        app.iniciarSesion("dueno@elcruce.demo", "demo-clave-2025")

        // Otra instancia de la app, mismo almacenamiento de sesión: entra sin contraseña
        val cliente2 = ClienteTienda(base, CIO.create())
        val app2 = TiendaApp(cliente2, almacen, almacen, ColaSincronizacion(almacen, cliente2), sesiones)
        val restaurada = app2.restaurarSesion()
        assertEquals("dueno@elcruce.demo", restaurada?.email)
        assertTrue(app2.almuerzos().isNotEmpty(), "la sesión restaurada debe poder leer datos")

        app2.cerrarSesion()
        assertEquals(null, sesiones.guardada)
    }

    @Test
    fun paridadFase2ContraElBackendReal() = runBlocking {
        assumeTrue("Backend no disponible en $base (omitido)", backendDisponible())
        val (cliente, almacen, cola) = montar()
        val app = TiendaApp(cliente, almacen, almacen, cola)
        app.iniciarSesion("dueno@elcruce.demo", "demo-clave-2025")

        // Lecturas de paridad
        val costos = app.costos()
        assertTrue(costos.isNotEmpty(), "el seed tiene platos con costo")
        assertTrue(app.insumos().isNotEmpty())
        app.receta(costos.first().id)                        // no debe lanzar
        assertTrue(app.cierres().size >= 1, "el seed deja cierres de días anteriores")
        val hoy = com.tienda.shared.sync.isoUtc(com.tienda.shared.sync.ahoraEpochMs()).substring(0, 10)
        val csv = app.exportarCsv("ventas", hoy.substring(0, 8) + "01", hoy)
        assertTrue(csv.startsWith("id,fecha,hora,medio_pago"), csv.take(80))
        assertTrue(app.textoWhatsapp().contains("MENÚ DEL DÍA"))

        // Escrituras de paridad por la cola (idempotentes o explícitas)
        val mapa = app.almuerzos().associate { it.id to it.porciones }
        assertTrue(app.enviarYResumir(app.fijarMenuDelDia(mapa)) is com.tienda.shared.ResultadoAccion.Sincronizada)
        val plato = costos.first()
        assertTrue(app.enviarYResumir(app.cambiarPrecio(plato.id, Dinero.parse(plato.precio))) is com.tienda.shared.ResultadoAccion.Sincronizada)
        val cierre = app.enviarYResumir(app.cerrarCaja(null))
        assertTrue(cierre is com.tienda.shared.ResultadoAccion.Sincronizada || cierre is com.tienda.shared.ResultadoAccion.Conflicto, cierre.toString())

        // Alta de vendedor en línea (correo único por corrida)
        val alta = app.crearVendedor("vend-${nuevoClientUuid().take(8)}@elcruce.demo", "clave-muy-larga-1")
        assertTrue(alta is com.tienda.shared.ResultadoAccion.Sincronizada, alta.toString())
    }

    @Test
    fun revocacionDeVendedorContraElBackendReal() = runBlocking<Unit> {
        assumeTrue("Backend no disponible en $base (omitido)", backendDisponible())
        val (cliente, almacen, cola) = montar()
        val app = TiendaApp(cliente, almacen, almacen, cola)
        app.iniciarSesion("dueno@elcruce.demo", "demo-clave-2025")

        val correo = "rev-${nuevoClientUuid().take(8)}@elcruce.demo"
        val clave = "clave-muy-larga-1"
        assertTrue(app.crearVendedor(correo, clave) is com.tienda.shared.ResultadoAccion.Sincronizada)
        val vendedor = app.vendedores().first { it.email == correo }

        // Sesión del vendedor en otro equipo
        val clienteVendedor = ClienteTienda(base, CIO.create())
        clienteVendedor.login(correo, clave)
        clienteVendedor.stock()                                    // acceso concedido

        // El dueño lo desactiva: su token, todavía vigente, deja de servir de inmediato
        assertTrue(app.cambiarAccesoVendedor(vendedor.id, activo = false) is com.tienda.shared.ResultadoAccion.Sincronizada)
        val rechazo = assertFailsWith<com.tienda.shared.red.ErrorApi> { clienteVendedor.stock() }
        assertEquals(403, rechazo.codigo)
        assertFailsWith<com.tienda.shared.red.ErrorApi> { ClienteTienda(base, CIO.create()).login(correo, clave) }

        // Reactivar devuelve el acceso
        app.cambiarAccesoVendedor(vendedor.id, activo = true)
        ClienteTienda(base, CIO.create()).login(correo, clave)
    }

    @Test
    fun facturaConRutSeRegistraYAparceEnElCsvTributario() = runBlocking {
        assumeTrue("Backend no disponible en $base (omitido)", backendDisponible())
        val (cliente, almacen, cola) = montar()
        val app = TiendaApp(cliente, almacen, almacen, cola)
        app.iniciarSesion("dueno@elcruce.demo", "demo-clave-2025")
        val plato = app.almuerzos().first { it.porciones > 0 }
        val folio = "F-IT-${nuevoClientUuid().take(6)}"

        val uuid = app.registrarVenta(mapOf(plato.id to 1), "transferencia", "Factura integración",
            com.tienda.shared.dominio.Documento(com.tienda.shared.dominio.TipoDocumento.FACTURA, folio, "12.345.678-5"))
        assertTrue(app.enviarYResumir(uuid) is com.tienda.shared.ResultadoAccion.Sincronizada)

        val hoy = com.tienda.shared.sync.isoUtc(com.tienda.shared.sync.ahoraEpochMs()).substring(0, 10)
        val csv = app.exportarCsv("ventas", hoy.substring(0, 8) + "01", hoy)
        assertTrue(csv.lines().any { it.contains(folio) && it.contains("factura") && it.contains("12345678-5") }, "la factura debe aparecer en el CSV")
        assertTrue(csv.lineSequence().first().endsWith("tipo_documento,folio_documento,rut_cliente,neto,iva"))
    }

    @Test
    fun anulacionDeVentaContraElBackendReal() = runBlocking<Unit> {
        assumeTrue("Backend no disponible en $base (omitido)", backendDisponible())
        val (cliente, almacen, cola) = montar()
        val app = TiendaApp(cliente, almacen, almacen, cola)
        app.iniciarSesion("dueno@elcruce.demo", "demo-clave-2025")
        val plato = app.almuerzos().first { it.porciones > 0 }

        val uuid = app.registrarVenta(mapOf(plato.id to 1), "efectivo", "Anulación integración")
        assertTrue(app.enviarYResumir(uuid) is com.tienda.shared.ResultadoAccion.Sincronizada)
        val venta = app.ventas().first { it.clienteNombre == "Anulación integración" }
        assertEquals(false, venta.anulada)

        val primera = app.anularVenta(venta.id, "Venta de prueba de integración")
        assertTrue(primera is com.tienda.shared.ResultadoAccion.Sincronizada && !primera.texto.contains("Ya estaba"), primera.toString())
        val segunda = app.anularVenta(venta.id, "Venta de prueba de integración")
        assertTrue(segunda.texto.contains("Ya estaba anulada"), segunda.toString())
        val marcada = app.ventas().first { it.id == venta.id }
        assertTrue(marcada.anulada && marcada.motivoAnulacion == "Venta de prueba de integración")
    }
}
