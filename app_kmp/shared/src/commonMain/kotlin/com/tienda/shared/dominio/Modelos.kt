package com.tienda.shared.dominio

import com.tienda.shared.red.AlmuerzoResumen
import com.tienda.shared.red.FiadoPendiente
import com.tienda.shared.red.MetricasDto
import com.tienda.shared.red.MetricasRespuesta
import com.tienda.shared.red.RankingDto

/** Resumen financiero con montos exactos. Los porcentajes siguen siendo números (no son dinero). */
data class ResumenFinanciero(
    val periodo: String,
    val zonaHoraria: String,
    val enCurso: Boolean,
    val nVentas: Int,
    val ingresos: Dinero,
    val cobrado: Dinero,
    val fiadoGenerado: Dinero,
    val carteraPendiente: Dinero,
    val costos: Dinero,
    val gananciaNeta: Dinero,
    val margenPct: Double?,
    val ticketPromedio: Dinero?,
    val ranking: List<RankingItem>,
)

data class RankingItem(
    val nombre: String,
    val porciones: Int,
    val ingresos: Dinero,
    val costo: Dinero,
    val ganancia: Dinero,
    val margenPct: Double?,
)

data class Almuerzo(val id: Long, val nombre: String, val precio: Dinero, val porciones: Int)

data class DeudaFiado(val ventaId: Long, val cliente: String, val total: Dinero, val saldo: Dinero)

fun MetricasRespuesta.aResumen(): ResumenFinanciero = ResumenFinanciero(
    periodo = periodo,
    zonaHoraria = zonaHoraria,
    enCurso = enCurso,
    nVentas = metricas.nVentas,
    ingresos = Dinero.parse(metricas.ingresos),
    cobrado = Dinero.parse(metricas.cobrado),
    fiadoGenerado = Dinero.parse(metricas.fiadoGenerado),
    carteraPendiente = Dinero.parse(metricas.carteraPendiente),
    costos = Dinero.parse(metricas.costos),
    gananciaNeta = Dinero.parse(metricas.gananciaNeta),
    margenPct = metricas.margenPct,
    ticketPromedio = Dinero.parseOrNull(metricas.ticketPromedio),
    ranking = rankingRentabilidad.map { it.aItem() },
)

private fun RankingDto.aItem() = RankingItem(
    nombre = nombre,
    porciones = porciones,
    ingresos = Dinero.parse(ingresos),
    costo = Dinero.parse(costo),
    ganancia = Dinero.parse(ganancia),
    margenPct = margenPct,
)

fun AlmuerzoResumen.aModelo() = Almuerzo(id, nombre, Dinero.parse(precio), porcionesDisponibles)

fun FiadoPendiente.aModelo() = DeudaFiado(
    ventaId = ventaId,
    cliente = clienteNombre,
    total = Dinero.parse(total),
    saldo = Dinero.parse(saldo),
)

/** Usado por pruebas y por la UI para mostrar la cartera por cobrar. */
fun MetricasDto.carteraDinero(): Dinero = Dinero.parse(carteraPendiente)
