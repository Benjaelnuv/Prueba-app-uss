package com.tienda.shared

import com.tienda.shared.dominio.Almuerzo
import com.tienda.shared.dominio.DeudaFiado
import com.tienda.shared.dominio.Dinero
import com.tienda.shared.dominio.Documento
import com.tienda.shared.dominio.TipoDocumento
import com.tienda.shared.red.VendedorResumen
import com.tienda.shared.red.VentaResumen
import com.tienda.shared.red.AnulacionDto
import com.tienda.shared.dominio.Milesimas
import com.tienda.shared.dominio.ResumenFinanciero
import com.tienda.shared.dominio.aModelo
import com.tienda.shared.dominio.aResumen
import com.tienda.shared.red.ClienteTienda
import com.tienda.shared.red.CierreDto
import com.tienda.shared.red.CierreResumen
import com.tienda.shared.red.CostoAlmuerzo
import com.tienda.shared.red.CostoInsumoPatch
import com.tienda.shared.red.EncargoDto
import com.tienda.shared.red.EncargoResumen
import com.tienda.shared.red.EntregaDto
import com.tienda.shared.red.IngredienteDto
import com.tienda.shared.red.InsumoDetalle
import com.tienda.shared.red.ItemVentaDto
import com.tienda.shared.red.LoginRespuesta
import com.tienda.shared.red.MenuDto
import com.tienda.shared.red.MovimientoDto
import com.tienda.shared.red.PagoFiadoDto
import com.tienda.shared.red.PorcionDto
import com.tienda.shared.red.PrecioPatch
import com.tienda.shared.red.RecetaDto
import com.tienda.shared.red.RecetaLinea
import com.tienda.shared.red.RespuestaCruda
import com.tienda.shared.red.StockDto
import com.tienda.shared.red.VendedorDto
import com.tienda.shared.red.VentaDto
import com.tienda.shared.sesion.AlmacenSesion
import com.tienda.shared.sesion.SesionGuardada
import com.tienda.shared.sync.AlmacenOutbox
import com.tienda.shared.sync.CacheMenu
import com.tienda.shared.sync.ColaSincronizacion
import com.tienda.shared.sync.EstadoOperacion
import com.tienda.shared.sync.EstadoSync
import com.tienda.shared.sync.Identidad
import com.tienda.shared.sync.MENSAJE_DUPLICADA
import com.tienda.shared.sync.Motivo
import com.tienda.shared.sync.OperacionOutbox
import com.tienda.shared.sync.ResumenSync
import com.tienda.shared.sync.nuevoClientUuid
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Fachada de la lógica de negocio para la UI (commonMain, sin Compose).
 * - Escrituras: siempre a la cola local, ligadas a la sesión activa (local_id + usuario_id).
 * - Lecturas: en línea.
 * - Datos sensibles (contraseñas de vendedores) NUNCA se guardan en la cola: se envían en línea.
 */
class TiendaApp(
    private val cliente: ClienteTienda,
    private val almacen: AlmacenOutbox,
    private val cache: CacheMenu,
    val cola: ColaSincronizacion,
    private val sesiones: AlmacenSesion? = null,
) {
    private val json = Json { explicitNulls = false }

    val estadoSync: StateFlow<EstadoSync> get() = cola.estado

    // ------------------------------------------------------------------ sesión

    /** Inicia sesión: fija token, identidad (local + usuario) y guarda la sesión. */
    suspend fun iniciarSesion(email: String, password: String): LoginRespuesta {
        val r = cliente.login(email, password)
        val local = r.localId ?: throw IllegalStateException("Este usuario no tiene local asignado")
        val usuario = r.usuarioId ?: throw IllegalStateException("El servidor no informó el usuario")
        cola.fijarIdentidad(Identidad(local, usuario))
        sesiones?.guardar(SesionGuardada(cliente.url, email, r.accessToken, r.rol, local, usuario, r.expiraEn))
        return r
    }

    /** Restaura la sesión guardada en un arranque anterior. Null si no hay una utilizable. */
    suspend fun restaurarSesion(): SesionGuardada? {
        val guardada = sesiones?.leer() ?: return null
        val local = guardada.localId ?: return null
        val usuario = guardada.usuarioId ?: return null
        cliente.fijarToken(guardada.token)
        cola.fijarIdentidad(Identidad(local, usuario))
        return guardada
    }

    /**
     * Cierra sesión: borra token e identidad, NO el outbox. Devuelve cuántas operaciones
     * de ESTA sesión quedan pendientes, para que la UI avise antes de confirmar.
     */
    suspend fun cerrarSesion(): Long {
        val pendientes = cola.identidadActiva?.let { almacen.contarPendientesDe(it) } ?: 0L
        cliente.fijarToken(null)
        cola.fijarIdentidad(null)
        sesiones?.borrar()
        return pendientes
    }


    // ------------------------------------------------------------------ escrituras (cola)

    /** Venta offline-first: se guarda en la cola aunque no haya red. Devuelve el client_uuid. */
    suspend fun registrarVenta(
        items: Map<Long, Int>,
        medioPago: String,
        cliente: String = "",
        documento: Documento = Documento(),
    ): String {
        val doc = documento.validado()
        val uuid = nuevoClientUuid()
        val cuerpo = json.encodeToString(VentaDto(
            clientUuid = uuid,
            medioPago = medioPago,
            clienteNombre = cliente,
            items = items.map { (almuerzo, cantidad) -> ItemVentaDto(almuerzo, cantidad) },
            tipoDocumento = doc.tipo.codigo,
            folioDocumento = doc.folio,
            rutCliente = doc.rut,
        ))
        cola.encolar("venta", uuid, "POST", "/api/ventas", cuerpo)
        return uuid
    }

    suspend fun registrarEncargo(cliente: String, horaRetiroIso: String, modalidad: String, items: Map<Long, Int>): String {
        val uuid = nuevoClientUuid()
        val cuerpo = json.encodeToString(EncargoDto(uuid, cliente, horaRetiroIso, modalidad,
            items.map { (almuerzo, cantidad) -> ItemVentaDto(almuerzo, cantidad) }))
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
        cola.encolar("movimiento", uuid, "POST", "/api/movimientos",
            json.encodeToString(MovimientoDto(uuid, insumoId, tipo, cantidad.aContrato(), nota)))
        return uuid
    }

    /** Cierre de caja del día (fecha null = hoy en la zona del local). */
    suspend fun cerrarCaja(fecha: String? = null): String {
        val uuid = nuevoClientUuid()
        cola.encolar("caja.cierre", uuid, "POST", "/api/cierres", json.encodeToString(CierreDto(fecha)))
        return uuid
    }

    /** Menú del día: porciones de cada almuerzo (los no listados quedan sin cupo). */
    suspend fun fijarMenuDelDia(porciones: Map<Long, Int>): String {
        val uuid = nuevoClientUuid()
        val cuerpo = MenuDto(porciones.map { (id, n) -> PorcionDto(id, n) })
        cola.encolar("menu.fijar", uuid, "PUT", "/api/menu-del-dia", json.encodeToString(cuerpo))
        return uuid
    }

    suspend fun cambiarPrecio(almuerzoId: Long, precio: Dinero): String {
        val uuid = nuevoClientUuid()
        cola.encolar("almuerzo.precio", uuid, "PATCH", "/api/almuerzos/$almuerzoId",
            json.encodeToString(PrecioPatch(precio.toString())))
        return uuid
    }

    /** Reemplaza la receta completa. Afecta costos futuros; las ventas pasadas conservan su costo. */
    suspend fun guardarReceta(almuerzoId: Long, ingredientes: Map<Long, Milesimas>): String {
        val uuid = nuevoClientUuid()
        val cuerpo = RecetaDto(ingredientes.map { (insumo, cant) -> IngredienteDto(insumo, cant.aContrato()) })
        cola.encolar("receta.guardar", uuid, "PUT", "/api/almuerzos/$almuerzoId/receta", json.encodeToString(cuerpo))
        return uuid
    }

    suspend fun cambiarCostoInsumo(insumoId: Long, costo: Dinero): String {
        val uuid = nuevoClientUuid()
        cola.encolar("insumo.costo", uuid, "PATCH", "/api/insumos/$insumoId",
            json.encodeToString(CostoInsumoPatch(costo.toString())))
        return uuid
    }

    // ------------------------------------------------------------------ en línea (no se encolan)

    /**
     * Alta de vendedor. No se encola: la contraseña no debe quedar guardada en el equipo.
     * Devuelve el resultado en línea con mensaje claro.
     */
    suspend fun crearVendedor(email: String, password: String): ResultadoAccion {
        val cuerpo = json.encodeToString(VendedorDto(email, password))
        return when (val r = cliente.enviar("POST", "/api/usuarios", cuerpo)) {
            RespuestaCruda.SinConexion -> ResultadoAccion.Rechazada("Sin conexión: el vendedor no se creó. Intente con señal.")
            is RespuestaCruda.Recibida -> when (r.codigo) {
                201 -> ResultadoAccion.Sincronizada("Vendedor creado: $email")
                409 -> ResultadoAccion.Conflicto("Ese correo ya está registrado")
                403 -> ResultadoAccion.Rechazada("Solo el dueño puede crear vendedores")
                422 -> ResultadoAccion.Rechazada("Revise el correo y una contraseña de al menos 10 caracteres")
                else -> ResultadoAccion.Rechazada("No se pudo crear el vendedor (HTTP ${r.codigo})")
            }
        }
    }

    suspend fun sincronizar(): ResumenSync = cola.procesarPendientes()

    /**
     * Sincroniza y traduce el resultado de UNA operación a un mensaje claro:
     * enviada, guardada en el equipo, conflicto 409 (no se reenvía) o rechazada.
     */
    suspend fun enviarYResumir(clientUuid: String): ResultadoAccion {
        val resumen = cola.procesarPendientes()
        val op = estadoOperacion(clientUuid)
        return when {
            op == null -> ResultadoAccion.Rechazada("La operación no está en la cola local")
            op.estado == EstadoOperacion.SINCRONIZADA && op.mensaje == MENSAJE_DUPLICADA ->
                ResultadoAccion.Sincronizada("Ya estaba registrada en el servidor: no se duplicó")
            op.estado == EstadoOperacion.SINCRONIZADA -> ResultadoAccion.Sincronizada("Registrado y sincronizado")
            op.estado == EstadoOperacion.CONFLICTO ->
                ResultadoAccion.Conflicto("Conflicto 409: ${op.mensaje ?: "el servidor rechazó la operación"}. No se reenvió.")
            op.estado == EstadoOperacion.RECHAZADA -> ResultadoAccion.Rechazada("Rechazada: ${op.mensaje ?: "datos inválidos"}")
            resumen.motivo == Motivo.SESION_EXPIRADA ->
                ResultadoAccion.Pendiente("Sesión expirada: queda guardado en el equipo. Reingrese para enviarlo.")
            resumen.motivo == Motivo.ACCESO_REVOCADO ->
                ResultadoAccion.Pendiente("Acceso revocado: queda guardado en el equipo. Contacte al dueño.")
            else -> ResultadoAccion.Pendiente("Guardado en el equipo: se enviará al recuperar señal.")
        }
    }

    suspend fun operacionesRecientes(limite: Int = 20): List<OperacionOutbox> = almacen.recientes(limite)

    suspend fun estadoOperacion(clientUuid: String): OperacionOutbox? =
        almacen.recientes(200).firstOrNull { it.clientUuid == clientUuid }

    // ------------------------------------------------------------------ lecturas

    suspend fun almuerzos(): List<Almuerzo> {
        val lista = cliente.almuerzos().map { it.aModelo() }
        cache.guardarMenu(lista)
        return lista
    }

    /** Menú para vender sin red: última copia descargada. */
    suspend fun menuLocal(): List<Almuerzo> = cache.menu()

    suspend fun encargos(estado: String? = null): List<EncargoResumen> = cliente.encargos(estado)
    suspend fun fiados(): List<DeudaFiado> = cliente.fiados().map { it.aModelo() }
    suspend fun metricas(periodo: String, fecha: String? = null): ResumenFinanciero = cliente.metricas(periodo, fecha).aResumen()
    suspend fun textoWhatsapp(): String = cliente.textoWhatsapp()
    suspend fun stock(): List<StockDto> = cliente.stock()
    suspend fun cierres(): List<CierreResumen> = cliente.cierres()
    suspend fun insumos(): List<InsumoDetalle> = cliente.insumos()
    suspend fun receta(almuerzoId: Long): List<RecetaLinea> = cliente.receta(almuerzoId)
    suspend fun costos(): List<CostoAlmuerzo> = cliente.costos()

    suspend fun ventas(): List<VentaResumen> = cliente.ventas()

    /**
     * Anula una venta por error (solo dueño). En línea: validar fiados y cajas cerradas exige el servidor.
     * Repetirla es seguro: el servidor no vuelve a restaurar stock.
     */
    suspend fun anularVenta(ventaId: Long, motivo: String): ResultadoAccion {
        val texto = motivo.trim()
        require(texto.length >= 5) { "El motivo debe tener al menos 5 caracteres" }
        val cuerpo = json.encodeToString(AnulacionDto(texto))
        return when (val r = cliente.enviar("POST", "/api/ventas/$ventaId/anular", cuerpo)) {
            RespuestaCruda.SinConexion -> ResultadoAccion.Rechazada("Sin conexión: la venta no se anuló. Intente con señal.")
            is RespuestaCruda.Recibida -> when (r.codigo) {
                200 -> if (r.cuerpo.contains("\"duplicada\":true"))
                           ResultadoAccion.Sincronizada("Ya estaba anulada: el stock no se restauró otra vez")
                       else ResultadoAccion.Sincronizada("Venta anulada: el stock volvió al inventario")
                409 -> ResultadoAccion.Conflicto(cliente.detalleDe(r.cuerpo))
                403 -> ResultadoAccion.Rechazada("Solo el dueño puede anular ventas")
                404 -> ResultadoAccion.Rechazada("La venta no existe en su local")
                else -> ResultadoAccion.Rechazada("No se pudo anular (HTTP ${r.codigo})")
            }
        }
    }

    /** Vendedores del local (solo dueño). En línea: el estado de acceso no se encola. */
    suspend fun vendedores(): List<VendedorResumen> = cliente.vendedores()

    /**
     * Desactiva o reactiva un vendedor. En línea y sin cola: la revocación debe ser inmediata.
     * Desactivar corta el acceso en el servidor al instante (su próxima llamada recibe 403).
     */
    suspend fun cambiarAccesoVendedor(usuarioId: String, activo: Boolean): ResultadoAccion {
        val cuerpo = json.encodeToString(com.tienda.shared.red.EstadoVendedorDto(activo))
        return when (val r = cliente.enviar("PATCH", "/api/usuarios/$usuarioId", cuerpo)) {
            RespuestaCruda.SinConexion -> ResultadoAccion.Rechazada("Sin conexión: no se cambió el acceso. Intente con señal.")
            is RespuestaCruda.Recibida -> when (r.codigo) {
                200 -> if (activo) ResultadoAccion.Sincronizada("Vendedor reactivado: ahora puede ingresar")
                       else ResultadoAccion.Sincronizada("Vendedor desactivado: su acceso quedó cortado")
                404 -> ResultadoAccion.Rechazada("El vendedor ya no existe en su local")
                403 -> ResultadoAccion.Rechazada("Solo el dueño puede cambiar accesos")
                else -> ResultadoAccion.Rechazada("No se pudo cambiar el acceso (HTTP ${r.codigo})")
            }
        }
    }

    /** Exporta ventas o movimientos del rango (fechas YYYY-MM-DD en el calendario del local). */
    suspend fun exportarCsv(tipo: String, desde: String, hasta: String): String = cliente.exportarCsv(tipo, desde, hasta)

    fun cerrar() = cliente.cerrar()
}
