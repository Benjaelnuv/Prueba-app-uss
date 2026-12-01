package com.tienda.shared.dominio

/**
 * Monto de dinero exacto. Se guarda en centavos (Long): nunca Float ni Double.
 *
 * Entrada y salida del contrato del backend: texto decimal con punto ("1794867.80").
 * Se rechaza cualquier otra forma ("1,5", "1e3", "12.345"): no se redondea en silencio.
 */
@JvmInline
value class Dinero private constructor(val centavos: Long) : Comparable<Dinero> {

    operator fun plus(otro: Dinero): Dinero = Dinero(sumaSegura(centavos, otro.centavos))
    operator fun minus(otro: Dinero): Dinero = Dinero(sumaSegura(centavos, -otro.centavos))
    operator fun times(factor: Int): Dinero = Dinero(centavos * factor)
    operator fun unaryMinus(): Dinero = Dinero(-centavos)

    val esCero: Boolean get() = centavos == 0L
    val esNegativo: Boolean get() = centavos < 0L

    override fun compareTo(other: Dinero): Int = centavos.compareTo(other.centavos)

    /** Formato del contrato: "1794867.80". */
    override fun toString(): String {
        val signo = if (centavos < 0) "-" else ""
        val absoluto = if (centavos < 0) -centavos else centavos
        val pesos = absoluto / 100
        val cent = (absoluto % 100).toString().padStart(2, '0')
        return "$signo$pesos.$cent"
    }

    /**
     * Visualización en pesos chilenos: "$1.794.867" o "$1.794.867,80" si hay centavos.
     */
    fun formatoClp(): String {
        val signo = if (centavos < 0) "-" else ""
        val absoluto = if (centavos < 0) -centavos else centavos
        val pesos = absoluto / 100
        val cent = absoluto % 100
        val miles = pesos.toString().reversed().chunked(3).joinToString(".").reversed()
        val base = "$signo\$$miles"
        return if (cent == 0L) base else "$base,${cent.toString().padStart(2, '0')}"
    }

    companion object {
        val CERO = Dinero(0L)
        private val PATRON = Regex("^(-?)(0|[1-9][0-9]{0,14})(?:\\.([0-9]{1,2}))?$")

        fun deCentavos(centavos: Long): Dinero = Dinero(centavos)

        /** Parsea un monto del contrato. Lanza IllegalArgumentException si el texto no es válido. */
        fun parse(texto: String): Dinero {
            val coincidencia = PATRON.matchEntire(texto.trim())
                ?: throw IllegalArgumentException("Monto inválido: '$texto'")
            val signo = if (coincidencia.groupValues[1] == "-") -1L else 1L
            val entero = coincidencia.groupValues[2].toLong()
            val decimales = coincidencia.groupValues[3].padEnd(2, '0').toLong()
            return Dinero(signo * (entero * 100 + decimales))
        }

        fun parseOrNull(texto: String?): Dinero? =
            texto?.let { runCatching { parse(it) }.getOrNull() }

        private fun sumaSegura(a: Long, b: Long): Long {
            val r = a + b
            // Desbordamiento: los signos de los operandos coinciden y el resultado cambia de signo.
            if (((a xor r) and (b xor r)) < 0) throw ArithmeticException("Desbordamiento monetario")
            return r
        }
    }
}
