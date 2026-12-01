package com.tienda.shared.dominio

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DineroTest {

    @Test
    fun parseaElTextoDelContratoSinPerderCentavos() {
        val d = Dinero.parse("1794867.80")
        assertEquals(179486780L, d.centavos)
        assertEquals("1794867.80", d.toString())
    }

    @Test
    fun aceptaEnterosYUnSoloDecimal() {
        assertEquals(300000L, Dinero.parse("3000").centavos)
        assertEquals(150L, Dinero.parse("1.5").centavos)
        assertEquals("1.50", Dinero.parse("1.5").toString())
        assertEquals(5L, Dinero.parse("0.05").centavos)
    }

    @Test
    fun suma0_10Mas0_20EsExacta() {
        // Con Double daría 0.30000000000000004; aquí es exacto.
        assertEquals("0.30", (Dinero.parse("0.10") + Dinero.parse("0.20")).toString())
    }

    @Test
    fun sumaRestaYComparacionSonExactas() {
        val total = Dinero.parse("4000.00") + Dinero.parse("2000.00") - Dinero.parse("0.01")
        assertEquals("5999.99", total.toString())
        assertTrue(Dinero.parse("10.00") > Dinero.parse("9.99"))
        assertEquals(Dinero.parse("3.10"), Dinero.parse("3.1"))
    }

    @Test
    fun multiplicaPorCantidadSinErrorBinario() {
        // 3 x 1990.00 = 5970.00 exacto
        assertEquals("5970.00", (Dinero.parse("1990.00") * 3).toString())
    }

    @Test
    fun rechazaFormatosQueNoSonDinero() {
        listOf("1,5", "1e3", "12.345", "abc", "", "-", "1.5.0", "1 000", "NaN", "Infinity")
            .forEach { texto ->
                assertFailsWith<IllegalArgumentException>("debió rechazar '$texto'") { Dinero.parse(texto) }
                assertNull(Dinero.parseOrNull(texto), texto)
            }
    }

    @Test
    fun formateaPesosChilenosConSeparadorDeMiles() {
        assertEquals("\$0", Dinero.CERO.formatoClp())
        assertEquals("\$4.500", Dinero.parse("4500.00").formatoClp())
        assertEquals("\$1.794.867", Dinero.parse("1794867.00").formatoClp())
        assertEquals("\$1.794.867,80", Dinero.parse("1794867.80").formatoClp())
        assertEquals("-\$1.200", Dinero.parse("-1200").formatoClp())
    }

    @Test
    fun detectaDesbordamientoEnVezDeDarVueltaElValor() {
        val grande = Dinero.deCentavos(Long.MAX_VALUE - 5)
        assertFailsWith<ArithmeticException> { grande + Dinero.deCentavos(10) }
    }

    @Test
    fun cantidadesDeStockConTresDecimales() {
        val m = Milesimas.parse("12.500")
        assertEquals("12,5", m.aTexto())
        assertEquals("12.500", m.aContrato())
        assertEquals("3", Milesimas.parse("3").aTexto())
        assertEquals("0.250", Milesimas.parse("0.25").aContrato())
        assertFailsWith<IllegalArgumentException> { Milesimas.parse("1.2345") }
    }
}
