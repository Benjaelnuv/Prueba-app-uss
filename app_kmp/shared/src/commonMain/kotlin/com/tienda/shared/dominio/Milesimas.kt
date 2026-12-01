package com.tienda.shared.dominio

/**
 * Cantidades de insumos (stock, consumo) con 3 decimales exactos, guardadas en milésimas.
 * Ej.: "12.500" -> 12500 milésimas. Visualización: "12,5".
 */
@JvmInline
value class Milesimas private constructor(val valor: Long) : Comparable<Milesimas> {
    operator fun plus(otro: Milesimas): Milesimas = Milesimas(valor + otro.valor)
    operator fun minus(otro: Milesimas): Milesimas = Milesimas(valor - otro.valor)
    override fun compareTo(other: Milesimas): Int = valor.compareTo(other.valor)

    /** Formato del contrato: siempre 3 decimales con punto ("12.500"). */
    fun aContrato(): String {
        val signo = if (valor < 0) "-" else ""
        val absoluto = if (valor < 0) -valor else valor
        return "$signo${absoluto / 1000}.${(absoluto % 1000).toString().padStart(3, '0')}"
    }

    /** Sin ceros sobrantes, con coma decimal: 12500 -> "12,5"; 3000 -> "3". */
    fun aTexto(): String {
        val signo = if (valor < 0) "-" else ""
        val absoluto = if (valor < 0) -valor else valor
        val entero = absoluto / 1000
        val frac = (absoluto % 1000).toString().padStart(3, '0').trimEnd('0')
        return if (frac.isEmpty()) "$signo$entero" else "$signo$entero,$frac"
    }

    companion object {
        private val PATRON = Regex("^(-?)(0|[1-9][0-9]{0,11})(?:\\.([0-9]{1,3}))?$")

        fun parse(texto: String): Milesimas {
            val c = PATRON.matchEntire(texto.trim()) ?: throw IllegalArgumentException("Cantidad inválida: '$texto'")
            val signo = if (c.groupValues[1] == "-") -1L else 1L
            val frac = c.groupValues[3].padEnd(3, '0').toLong()
            return Milesimas(signo * (c.groupValues[2].toLong() * 1000 + frac))
        }
    }
}
