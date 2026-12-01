package com.tienda.shared.sync

/** Milisegundos desde epoch. Implementado por plataforma. */
expect fun ahoraEpochMs(): Long

/**
 * Instante ISO-8601 en UTC con sufijo Z, p. ej. "2026-12-01T14:30:00Z".
 * Implementación pura (sin java.time) para que sea común a todas las plataformas.
 */
fun isoUtc(epochMs: Long): String {
    val segundos = Math.floorDiv(epochMs, 1000L)
    val dias = Math.floorDiv(segundos, 86_400L)
    val segundosDelDia = Math.floorMod(segundos, 86_400L)
    val (anio, mes, dia) = fechaDesdeDiasDesdeEpoch(dias)
    val hora = segundosDelDia / 3600
    val minuto = (segundosDelDia % 3600) / 60
    val seg = segundosDelDia % 60
    fun dos(v: Long) = v.toString().padStart(2, '0')
    return "$anio-${dos(mes)}-${dos(dia)}T${dos(hora)}:${dos(minuto)}:${dos(seg)}Z"
}

/** Algoritmo de Howard Hinnant (civil_from_days). */
internal fun fechaDesdeDiasDesdeEpoch(diasDesdeEpoch: Long): Triple<Long, Long, Long> {
    val z = diasDesdeEpoch + 719_468
    val era = Math.floorDiv(z, 146_097L)
    val docDelEra = z - era * 146_097
    val anioDelEra = (docDelEra - docDelEra / 1460 + docDelEra / 36_524 - docDelEra / 146_096) / 365
    val anio = anioDelEra + era * 400
    val diaDelAnio = docDelEra - (365 * anioDelEra + anioDelEra / 4 - anioDelEra / 100)
    val mp = (5 * diaDelAnio + 2) / 153
    val dia = diaDelAnio - (153 * mp + 2) / 5 + 1
    val mes = if (mp < 10) mp + 3 else mp - 9
    return Triple(if (mes <= 2) anio + 1 else anio, mes, dia)
}
