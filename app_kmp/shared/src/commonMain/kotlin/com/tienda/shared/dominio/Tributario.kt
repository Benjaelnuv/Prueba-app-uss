package com.tienda.shared.dominio

/** Tipo de documento tributario liviano. "interno" es el valor por defecto. */
enum class TipoDocumento(val codigo: String, val etiqueta: String) {
    INTERNO("interno", "Interno"),
    BOLETA("boleta", "Boleta"),
    FACTURA("factura", "Factura");

    companion object {
        fun desdeCodigo(codigo: String): TipoDocumento = entries.first { it.codigo == codigo }
    }
}

/** Documento elegido para una venta. Valida y normaliza antes de enviar. */
data class Documento(
    val tipo: TipoDocumento = TipoDocumento.INTERNO,
    val folio: String? = null,
    val rut: String? = null,
) {
    /** Devuelve el documento validado (RUT normalizado). Lanza IllegalArgumentException si no sirve. */
    fun validado(): Documento {
        val folioLimpio = folio?.trim()?.takeIf { it.isNotEmpty() }
        require(folioLimpio == null || folioLimpio.length <= 20) { "El folio no puede pasar de 20 caracteres" }
        val rutNormalizado = rut?.trim()?.takeIf { it.isNotEmpty() }?.let { Rut.normalizar(it) }
        require(tipo != TipoDocumento.FACTURA || rutNormalizado != null) { "Para factura se requiere el RUT del cliente" }
        return copy(folio = folioLimpio, rut = rutNormalizado)
    }

    /** Un documento por defecto no agrega campos al JSON (compatibilidad con el backend). */
    val esPorDefecto: Boolean get() = tipo == TipoDocumento.INTERNO && folio == null && rut == null
}

/** Desglose de IVA (19 %) de un precio bruto, en centavos exactos y redondeo half-up. */
data class Desglose(val neto: Dinero, val iva: Dinero)

object Iva {
    /** neto = total / 1,19 redondeado a centavos (half-up); iva = total - neto. Igual que el backend. */
    fun desglosar(total: Dinero): Desglose {
        val c = total.centavos
        val neto = if (c >= 0) (c * 100 * 2 + 119) / 238 else -((-c * 100 * 2 + 119) / 238)
        return Desglose(Dinero.deCentavos(neto), Dinero.deCentavos(c - neto))
    }
}
