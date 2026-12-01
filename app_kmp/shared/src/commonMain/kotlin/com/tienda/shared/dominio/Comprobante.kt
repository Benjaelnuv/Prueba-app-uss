package com.tienda.shared.dominio

/** Línea del comprobante: un plato con su cantidad y precio unitario (IVA incluido). */
data class LineaComprobante(val nombre: String, val cantidad: Int, val precioUnitario: Dinero)

/** Leyenda obligatoria: el comprobante interno no es un documento tributario. */
const val LEYENDA_COMPROBANTE = "Comprobante interno — No válido como documento tributario SII"

/**
 * Texto del comprobante interno, listo para copiar o enviar por WhatsApp.
 * El desglose neto/IVA aparece solo para boleta y factura.
 */
fun generarComprobante(
    negocio: String,
    fecha: String,
    lineas: List<LineaComprobante>,
    medioPago: String,
    documento: Documento = Documento(),
    cliente: String = "",
): String {
    val total = lineas.fold(Dinero.CERO) { acc, l -> acc + l.precioUnitario * l.cantidad }
    val sb = StringBuilder()
    sb.appendLine("*${negocio.uppercase()}*")
    sb.appendLine("Fecha: $fecha")
    if (cliente.isNotBlank()) sb.appendLine("Cliente: ${cliente.trim()}")
    if (documento.tipo != TipoDocumento.INTERNO) sb.appendLine("Documento: ${documento.tipo.etiqueta}")
    documento.folio?.let { sb.appendLine("Folio: $it") }
    documento.rut?.let { sb.appendLine("RUT: $it") }
    sb.appendLine("────────────────")
    lineas.forEach { l ->
        sb.appendLine("${l.cantidad} x ${l.nombre}  ${(l.precioUnitario * l.cantidad).formatoClp()}")
    }
    sb.appendLine("────────────────")
    sb.appendLine("TOTAL: ${total.formatoClp()}")
    if (documento.tipo != TipoDocumento.INTERNO) {
        val d = Iva.desglosar(total)
        sb.appendLine("Neto: ${d.neto.formatoClp()} · IVA 19%: ${d.iva.formatoClp()}")
    }
    sb.appendLine("Pago: $medioPago")
    sb.appendLine()
    sb.append(LEYENDA_COMPROBANTE)
    return sb.toString()
}
