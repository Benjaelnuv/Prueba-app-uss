package com.tienda.shared.red

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// DTOs del contrato del backend FastAPI (Fase 1-2). Los montos viajan como texto decimal.

@Serializable
data class LoginRespuesta(
    @SerialName("access_token") val accessToken: String,
    val rol: String,
    @SerialName("local_id") val localId: String? = null,
    @SerialName("expira_en") val expiraEn: String? = null,
    @SerialName("usuario_id") val usuarioId: String? = null,
)

@Serializable
data class StockDto(
    val id: Long,
    val nombre: String,
    val unidad: String,
    val stock: String,
    @SerialName("stock_minimo") val stockMinimo: String,
    @SerialName("bajo_minimo") val bajoMinimo: Boolean,
)

@Serializable
data class ItemVentaDto(@SerialName("almuerzo_id") val almuerzoId: Long, val cantidad: Int)

@Serializable
data class VentaDto(
    @SerialName("client_uuid") val clientUuid: String,
    @SerialName("medio_pago") val medioPago: String,
    @SerialName("cliente_nombre") val clienteNombre: String = "",
    val items: List<ItemVentaDto>,
    // Valores por defecto: no se serializan (compatibilidad con ventas de la Fase 4)
    @SerialName("tipo_documento") val tipoDocumento: String = "interno",
    @SerialName("folio_documento") val folioDocumento: String? = null,
    @SerialName("rut_cliente") val rutCliente: String? = null,
)

@Serializable
data class VentaRespuesta(
    val id: Long,
    val total: String,
    @SerialName("medio_pago") val medioPago: String,
    val duplicada: Boolean = false,
)

@Serializable
data class EncargoDto(
    @SerialName("client_uuid") val clientUuid: String,
    @SerialName("cliente_nombre") val clienteNombre: String,
    @SerialName("hora_retiro") val horaRetiro: String,
    val modalidad: String,
    val items: List<ItemVentaDto>,
)

@Serializable
data class EncargoRespuesta(
    val id: Long,
    val duplicada: Boolean = false,
)

@Serializable
data class EncargoResumen(
    val id: Long,
    @SerialName("cliente_nombre") val clienteNombre: String,
    @SerialName("hora_retiro") val horaRetiro: String,
    val modalidad: String,
    val estado: String,
    @SerialName("venta_id") val ventaId: Long? = null,
)

@Serializable
data class EntregaDto(@SerialName("medio_pago") val medioPago: String)

@Serializable
data class EntregaRespuesta(
    @SerialName("encargo_id") val encargoId: Long,
    val estado: String,
    @SerialName("venta_id") val ventaId: Long,
    val total: String,
    @SerialName("medio_pago") val medioPago: String,
    val duplicada: Boolean = false,
)

@Serializable
data class CancelacionRespuesta(
    @SerialName("encargo_id") val encargoId: Long,
    val estado: String,
    val duplicada: Boolean = false,
)

@Serializable
data class PagoFiadoDto(
    @SerialName("client_uuid") val clientUuid: String,
    val monto: String,
    @SerialName("medio_pago") val medioPago: String,
)

@Serializable
data class PagoFiadoRespuesta(
    @SerialName("pago_id") val pagoId: Long,
    @SerialName("venta_id") val ventaId: Long,
    val monto: String,
    @SerialName("saldo_restante") val saldoRestante: String? = null,
    val duplicado: Boolean = false,
)

@Serializable
data class FiadoPendiente(
    @SerialName("venta_id") val ventaId: Long,
    @SerialName("cliente_nombre") val clienteNombre: String,
    val total: String,
    val pagado: String,
    val saldo: String,
)

@Serializable
data class MovimientoDto(
    @SerialName("client_uuid") val clientUuid: String,
    @SerialName("insumo_id") val insumoId: Long,
    val tipo: String,
    val cantidad: String,
    val nota: String = "",
)

@Serializable
data class MovimientoRespuesta(
    @SerialName("movimiento_id") val movimientoId: Long,
    val duplicado: Boolean = false,
)

@Serializable
data class AlmuerzoResumen(
    val id: Long,
    val nombre: String,
    val descripcion: String = "",
    val precio: String,
    @SerialName("porciones_disponibles") val porcionesDisponibles: Int,
    val activo: Boolean = true,
)

@Serializable
data class MetricasDto(
    @SerialName("n_ventas") val nVentas: Int,
    val ingresos: String,
    val cobrado: String,
    @SerialName("fiado_generado") val fiadoGenerado: String,
    @SerialName("cartera_pendiente") val carteraPendiente: String,
    @SerialName("costo_insumos") val costoInsumos: String,
    @SerialName("costo_mermas") val costoMermas: String,
    val costos: String,
    @SerialName("ganancia_neta") val gananciaNeta: String,
    @SerialName("margen_pct") val margenPct: Double? = null,
    @SerialName("ticket_promedio") val ticketPromedio: String? = null,
)

@Serializable
data class RankingDto(
    @SerialName("almuerzo_id") val almuerzoId: Long,
    val nombre: String,
    val porciones: Int,
    val ingresos: String,
    val costo: String,
    val ganancia: String,
    @SerialName("margen_pct") val margenPct: Double? = null,
    @SerialName("beneficio_costo") val beneficioCosto: Double? = null,
)

@Serializable
data class MetricasRespuesta(
    val periodo: String,
    @SerialName("zona_horaria") val zonaHoraria: String,
    @SerialName("en_curso") val enCurso: Boolean,
    val metricas: MetricasDto,
    @SerialName("metricas_anterior") val metricasAnterior: MetricasDto,
    @SerialName("ranking_rentabilidad") val rankingRentabilidad: List<RankingDto> = emptyList(),
)

@Serializable
data class ErrorDetalle(val detail: String = "")

@Serializable
data class LoginDto(val email: String, val password: String)

// ---- Fase 4: paridad con Fase 2 (cierre de caja, menú, recetas, costos, vendedores, exportación)

@Serializable
data class CierreResumen(
    val id: Long,
    val fecha: String,
    val efectivo: String,
    val transferencia: String,
    val tarjeta: String,
    @SerialName("fiado_pendiente") val fiadoPendiente: String,
    @SerialName("total_cobrado") val totalCobrado: String,
)

@Serializable
data class InsumoDetalle(
    val id: Long,
    val nombre: String,
    val unidad: String,
    val stock: String,
    @SerialName("stock_minimo") val stockMinimo: String,
    @SerialName("costo_unitario") val costoUnitario: String,
)

@Serializable
data class RecetaLinea(
    @SerialName("insumo_id") val insumoId: Long,
    val nombre: String,
    val cantidad: String,
    @SerialName("costo_unitario") val costoUnitario: String,
    @SerialName("costo_linea") val costoLinea: String,
)

@Serializable
data class CostoAlmuerzo(
    val id: Long,
    val nombre: String,
    val precio: String,
    @SerialName("costo_porcion") val costoPorcion: String,
    val margen: String,
    @SerialName("margen_pct") val margenPct: Double? = null,
)

@Serializable
data class CierreDto(val fecha: String? = null)

@Serializable
data class PorcionDto(@SerialName("almuerzo_id") val almuerzoId: Long, val porciones: Int)

@Serializable
data class MenuDto(val porciones: List<PorcionDto>)

@Serializable
data class PrecioPatch(val precio: String)

@Serializable
data class CostoInsumoPatch(@SerialName("costo_unitario") val costoUnitario: String)

@Serializable
data class IngredienteDto(@SerialName("insumo_id") val insumoId: Long, val cantidad: String)

@Serializable
data class RecetaDto(val ingredientes: List<IngredienteDto>)

@Serializable
data class VendedorDto(val email: String, val password: String)

@Serializable
data class VendedorResumen(
    val id: String,
    val email: String,
    val activo: Boolean,
)

@Serializable
data class EstadoVendedorDto(val activo: Boolean)

@Serializable
data class VentaResumen(
    val id: Long,
    @SerialName("client_uuid") val clientUuid: String,
    @SerialName("medio_pago") val medioPago: String,
    @SerialName("estado_pago") val estadoPago: String,
    @SerialName("cliente_nombre") val clienteNombre: String = "",
    val total: String,
    @SerialName("creado_en") val creadoEn: String,
    val anulada: Boolean = false,
    @SerialName("motivo_anulacion") val motivoAnulacion: String? = null,
    @SerialName("tipo_documento") val tipoDocumento: String = "interno",
    @SerialName("folio_documento") val folioDocumento: String? = null,
)

@Serializable
data class AnulacionDto(val motivo: String)
