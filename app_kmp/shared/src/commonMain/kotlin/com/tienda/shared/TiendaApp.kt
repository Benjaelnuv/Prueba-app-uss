package com.tienda.shared

import com.tienda.shared.dominio.Almuerzo
import com.tienda.shared.dominio.DeudaFiado
import com.tienda.shared.dominio.Dinero
import com.tienda.shared.dominio.Milesimas
import com.tienda.shared.dominio.ResumenFinanciero
import com.tienda.shared.dominio.aModelo
import com.tienda.shared.dominio.aResumen
import com.tienda.shared.red.ClienteTienda
import com.tienda.shared.red.EncargoDto
import com.tienda.shared.red.EncargoResumen
import com.tienda.shared.red.EntregaDto
import com.tienda.shared.red.ItemVentaDto
import com.tienda.shared.red.LoginRespuesta
import com.tienda.shared.red.MovimientoDto
import com.tienda.shared.red.PagoFiadoDto
import com.tienda.shared.red.VentaDto
import com.tienda.shared.sync.AlmacenOutbox
import com.tienda.shared.sync.CacheMenu
import com.tienda.shared.sync.ColaSincronizacion
import com.tienda.shared.sync.OperacionOutbox
import com.tienda.shared.sync.ResumenSync
import com.tienda.shared.sync.EstadoSync
import com.tienda.shared.sync.nuevoClientUuid
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Fachada de la lógica de negocio para la UI (commonMain, sin Compose).
 * Las escrituras van SIEMPRE a la cola local con client_uuid fijo; las lecturas son en línea.
 */
class TiendaApp(
    private val cliente: ClienteTienda,
    private val almacen: AlmacenOutbox,
    private val cache: CacheMenu,
    val cola: ColaSincronizacion,
) {
    private val json = Json { explicitNulls = false }

    val estadoSync: StateFlow<EstadoSync> get() = cola.estado

    suspend fun iniciarSesion(email: String, password: String): LoginRespuesta = cliente.login(email, password)

    /** Venta offline-first: se guarda en la cola aunque no haya red. Devuelve el client_uuid. */
    suspend fun registrarVenta(items: Map<Long, Int>, medioPago: String, cliente: String = ""): String {
        val uuid = nuevoClientUuid()
        val cuerpo = json.encodeToString(VentaDto(
            clientUuid = uuid,
            medioPago = medioPago,
            clienteNombre = cliente,
            items = items.map { (almuerzo, cantidad) -> ItemVentaDto(almuerzo, cantidad) },
        ))
        cola.encolar("venta", uuid, "POST", "/api/ventas", cuerpo)
        return uuid
    }

    suspend fun registrarEncargo(cliente: String, horaRetiroIso: String, modalidad: String, items: Map<Long, Int>): String {
        val uuid = nuevoClientUuid()
        val cuerpo = json.encodeToString(EncargoDto(
            clientUuid = uuid,
            clienteNombre = cliente,
            horaRetiro = horaRetiroIso,
            modalidad = modalidad,
            items = items.map { (almuerzo, cantidad) -> ItemVentaDto(almuerzo, cantidad) },
        ))
        cola.encolar("encargo.crear", uuid, "POST", "/api/encargos", cuerpo)
        return uuid
    }

    /** Transición idempotente: reenviarla no cobra dos veces (el servidor responde duplicada). */
    suspend fun entregarEncargo(encargoId: Long, medioPago: String): String {
        val uuid = nuevoClientUuid()
        cola.encolar("encargo.entregar", uuid, "POST", "/api/encargos/$encargoId/entregar",
            json.encodeToString(EntregaDto(medioPago)))
        return uuid
    }

    suspend fun cancelarEncargo(encargoId: Long): String {
        val uuid = nuevoClientUuid()
        cola.encolar("encargo.cancelar", uuid, "POST", "/api/encargos/$encargoId/cancelar", "{}")
        return uuid
    }

    suspend fun pagarFiado(ventaId: Long, monto: Dinero, medioPago: String): String {
        require(monto.centavos > 0) { "El pago debe ser mayor a cero" }
        val uuid = nuevoClientUuid()
        cola.encolar("fiado.pago", uuid, "POST", "/api/fiados/$ventaId/pagos",
            json.encodeToString(PagoFiadoDto(uuid, monto.toString(), medioPago)))
        return uuid
    }

    suspend fun registrarMovimiento(insumoId: Long, tipo: String, cantidad: Milesimas, nota: String = ""): String {
        val uuid = nuevoClientUuid()
        cola.encolar("movimiento", uuid, "POST", "/api/movimientos", json.encodeToString(
            MovimientoDto(uuid, insumoId, tipo, cantidad.aContrato(), nota)))
        return uuid
    }

    suspend fun sincronizar(): ResumenSync = cola.procesarPendientes()

    suspend fun operacionesRecientes(limite: Int = 20): List<OperacionOutbox> = almacen.recientes(limite)

    suspend fun almuerzos(): List<Almuerzo> {
        val lista = cliente.almuerzos().map { it.aModelo() }
        cache.guardarMenu(lista)
        return lista
    }

    /** Menú para vender sin red: última copia descargada. */
    suspend fun menuLocal(): List<Almuerzo> = cache.menu()

    suspend fun encargos(estado: String? = null): List<EncargoResumen> = cliente.encargos(estado)

    suspend fun fiados(): List<DeudaFiado> = cliente.fiados().map { it.aModelo() }

    suspend fun metricas(periodo: String, fecha: String? = null): ResumenFinanciero =
        cliente.metricas(periodo, fecha).aResumen()

    suspend fun textoWhatsapp(): String = cliente.textoWhatsapp()

    fun fijarToken(token: String?) = cliente.fijarToken(token)

    fun cerrar() = cliente.cerrar()

}
