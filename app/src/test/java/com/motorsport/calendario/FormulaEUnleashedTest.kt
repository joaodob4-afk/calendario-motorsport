package com.motorsport.calendario

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FormulaEUnleashedTest {

    @Test
    fun ePrixUnleashedEReconhecidoComoCorridaNaRodadaDupla() {
        val nome = "E-Prix Unleashed (Rodada 8)"

        assertTrue(FormulaECalendarJson.ehCorrida(nome))
        assertEquals(8, FormulaECalendarJson.numeroDaRodada(nome))
    }

    @Test
    fun ePrixUnleashedSemNumeroContinuaReconhecidoComoCorrida() {
        assertTrue(FormulaECalendarJson.ehCorrida("E-Prix Unleashed"))
        assertEquals(null, FormulaECalendarJson.numeroDaRodada("E-Prix Unleashed"))
    }

    @Test
    fun treinoEClassificacaoNaoSaoCorridas() {
        assertFalse(FormulaECalendarJson.ehCorrida("Treino Livre"))
        assertFalse(FormulaECalendarJson.ehCorrida("Classificação"))
        assertEquals(null, FormulaECalendarJson.numeroDaRodada("Classificação"))
    }

    @Test
    fun corridaTradicionalContinuaIdentificada() {
        assertTrue(FormulaECalendarJson.ehCorrida("Corrida (Rodada 9)"))
        assertEquals(9, FormulaECalendarJson.numeroDaRodada("Corrida (Rodada 9)"))
    }
}
