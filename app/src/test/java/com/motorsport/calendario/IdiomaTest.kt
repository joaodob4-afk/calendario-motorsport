package com.motorsport.calendario

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class IdiomaTest {

    @Test
    fun mapeiaCategoriasParaRecursosLocalizados() {
        assertEquals(R.string.formula_1, Idioma.recursoCategoria("F1"))
        assertEquals(R.string.formula_2, Idioma.recursoCategoria("F2"))
        assertEquals(R.string.formula_3, Idioma.recursoCategoria("F3"))
        assertEquals(R.string.f1_academy, Idioma.recursoCategoria("F1 Academy"))
        assertEquals(R.string.formula_e, Idioma.recursoCategoria("Formula E"))
        assertEquals(R.string.nome_indycar, Idioma.recursoCategoria("IndyCar"))
        assertEquals(R.string.nascar_cup, Idioma.recursoCategoria("NASCAR Cup Series"))
        assertEquals(R.string.nascar_xfinity, Idioma.recursoCategoria("NASCAR Xfinity Series"))
        assertEquals(R.string.nascar_xfinity, Idioma.recursoCategoria("NASCAR O'Reilly Auto Parts Series"))
        assertEquals(R.string.nascar_truck, Idioma.recursoCategoria("NASCAR Craftsman Truck Series"))
    }

    @Test
    fun reconheceVariacoesDeEspacosEMaiusculas() {
        assertEquals(R.string.formula_e, Idioma.recursoCategoria("  FORMULA E "))
    }

    @Test
    @Config(qualifiers = "pt-rBR")
    fun preservaNomeOficialNoAparelhoConfiguradoEmPortugues() {
        val context = RuntimeEnvironment.getApplication()
        assertEquals("Brazilian Grand Prix", Idioma.evento(context, "Brazilian Grand Prix"))
        assertEquals("Australian Grand Prix", Idioma.evento(context, "Australian Grand Prix"))
        assertEquals("São Paulo Grand Prix", Idioma.evento(context, "GP de São Paulo"))
        assertEquals(
            "Firestone Grand Prix of St. Petersburg",
            Idioma.evento(context, "Firestone Grand Prix of St. Petersburg")
        )
    }

    @Test
    @Config(qualifiers = "en")
    fun preservaNomeOficialNoAparelhoConfiguradoEmIngles() {
        val context = RuntimeEnvironment.getApplication()
        assertEquals("Brazilian Grand Prix", Idioma.evento(context, "GP de São Paulo"))
        assertEquals("Australian Grand Prix", Idioma.evento(context, "GP da Austrália"))
    }

    @Test
    fun preservaCategoriasDesconhecidas() {
        assertNull(Idioma.recursoCategoria("Nova categoria"))
    }
}
