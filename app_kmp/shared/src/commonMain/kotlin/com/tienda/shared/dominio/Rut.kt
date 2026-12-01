package com.tienda.shared.dominio

/**
 * RUT chileno: validación por módulo 11 y normalización a "NNNNNNNN-D".
 * Misma regla que el backend (app/rut.py): se prueban los mismos casos en ambos lados.
 */
object Rut {
    private val LIMPIO = Regex("^(\\d{7,8})-?([0-9kK])$")

    fun calcularDv(cuerpo: String): String {
        var suma = 0
        var factor = 2
        for (c in cuerpo.reversed()) {
            suma += (c - '0') * factor
            factor = if (factor < 7) factor + 1 else 2
        }
        return when (val resto = 11 - (suma % 11)) {
            11 -> "0"
            10 -> "K"
            else -> resto.toString()
        }
    }

    /** "12.345.678-5" -> "12345678-5". Lanza IllegalArgumentException si no es válido. */
    fun normalizar(texto: String): String {
        val limpio = texto.trim().replace(".", "").replace(" ", "")
        val coincidencia = LIMPIO.matchEntire(limpio)
            ?: throw IllegalArgumentException("Formato de RUT inválido (ej. 12.345.678-5)")
        val cuerpo = coincidencia.groupValues[1]
        val dv = coincidencia.groupValues[2].uppercase()
        require(calcularDv(cuerpo) == dv) { "El dígito verificador del RUT no es válido" }
        return "$cuerpo-$dv"
    }

    fun esValido(texto: String): Boolean = runCatching { normalizar(texto) }.isSuccess
}
