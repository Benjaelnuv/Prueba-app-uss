package com.tienda.shared.dominio

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Mismos casos que tests/test_tributario.py del backend: ambos lados deben coincidir. */
class RutTest {
    @Test
    fun normalizaFormatosValidos() {
        assertEquals("12345678-5", Rut.normalizar("12.345.678-5"))
        assertEquals("12345678-5", Rut.normalizar("12345678-5"))
        assertEquals("12345678-5", Rut.normalizar("12345678 5"))
        assertEquals("6000000-K", Rut.normalizar("6.000.000-k"))
        assertEquals("6000000-K", Rut.normalizar("6000000K"))
        assertEquals("11111111-1", Rut.normalizar("11.111.111-1"))
        assertEquals("7000000-8", Rut.normalizar(" 7.000.000-8 "))
    }

    @Test
    fun rechazaRutsInvalidos() {
        listOf("12.345.678-4", "6000000-9", "1234567", "12.345.678-", "AB345678-5", "123-4", "", "12345678-KK")
            .forEach { entrada ->
                assertFalse(Rut.esValido(entrada), entrada)
                assertFailsWith<IllegalArgumentException>(entrada) { Rut.normalizar(entrada) }
            }
    }

    @Test
    fun calculaDvConK() {
        assertEquals("K", Rut.calcularDv("6000000"))
        assertEquals("5", Rut.calcularDv("12345678"))
        assertEquals("1", Rut.calcularDv("5000000"))
    }
}

class IvaTest {
    @Test
    fun desgloseExactoYSumaCuadra() {
        val d = Iva.desglosar(Dinero.parse("1190"))
        assertEquals("1000.00", d.neto.toString())
        assertEquals("190.00", d.iva.toString())
        val d2 = Iva.desglosar(Dinero.parse("100"))
        assertEquals("84.03", d2.neto.toString())
        assertEquals("15.97", d2.iva.toString())
        val d3 = Iva.desglosar(Dinero.parse("10.01"))
        assertEquals("8.41", d3.neto.toString())
        assertEquals("1.60", d3.iva.toString())
        assertEquals(Dinero.parse("10.01"), d3.neto + d3.iva)
    }
}

class DocumentoTest {
    @Test
    fun internoPorDefectoNoAgregaCampos() {
        assertTrue(Documento().esPorDefecto)
        assertFalse(Documento(TipoDocumento.BOLETA).esPorDefecto)
    }

    @Test
    fun facturaExigeRutValido() {
        assertFailsWith<IllegalArgumentException> { Documento(TipoDocumento.FACTURA).validado() }
        assertFailsWith<IllegalArgumentException> { Documento(TipoDocumento.FACTURA, rut = "12.345.678-4").validado() }
        assertEquals("12345678-5", Documento(TipoDocumento.FACTURA, rut = "12.345.678-5").validado().rut)
    }

    @Test
    fun boletaAceptaRutOpcionalPeroValidoSiViene() {
        assertEquals(null, Documento(TipoDocumento.BOLETA).validado().rut)
        assertFailsWith<IllegalArgumentException> { Documento(TipoDocumento.BOLETA, rut = "1-1").validado() }
    }

    @Test
    fun folioLargoSeRechaza() {
        assertFailsWith<IllegalArgumentException> { Documento(folio = "x".repeat(21)).validado() }
    }
}

class ComprobanteTest {
    private val lineas = listOf(
        LineaComprobante("Pollo asado", 2, Dinero.parse("4500")),
        LineaComprobante("Café", 1, Dinero.parse("1500")),
    )

    @Test
    fun comprobanteInternoTraeLaLeyendaYTotalSinDesglose() {
        val texto = generarComprobante("Mi Tienda", "01/12/2026 14:30", lineas, "efectivo")
        assertTrue(texto.contains("TOTAL: \$10.500"))
        assertTrue(texto.contains("2 x Pollo asado  \$9.000"))
        assertFalse(texto.contains("Neto:"))
        assertTrue(texto.endsWith(LEYENDA_COMPROBANTE))
        assertEquals("Comprobante interno — No válido como documento tributario SII", LEYENDA_COMPROBANTE)
    }

    @Test
    fun facturaMuestraRutFolioYDesgloseNetoIva() {
        val texto = generarComprobante("Mi Tienda", "01/12/2026 14:30", lineas, "transferencia",
            Documento(TipoDocumento.FACTURA, folio = "F-77", rut = "12345678-5"), cliente = "Ana Pérez")
        assertTrue(texto.contains("Documento: Factura"))
        assertTrue(texto.contains("Folio: F-77"))
        assertTrue(texto.contains("RUT: 12345678-5"))
        assertTrue(texto.contains("Cliente: Ana Pérez"))
        assertTrue(texto.contains("Neto: \$8.823,53 · IVA 19%: \$1.676,47"))
        assertTrue(texto.contains(LEYENDA_COMPROBANTE), "la leyenda siempre va")
    }
}
