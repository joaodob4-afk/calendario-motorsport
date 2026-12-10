package com.motorsport.calendario

import android.content.Context
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class DeduplicadorDeAvisosTest {

    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Before
    fun limpar() {
        context.getSharedPreferences("avisos_entregues", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @After
    fun limparDepois() {
        context.getSharedPreferences("avisos_entregues", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @Test
    fun alarmesDaMesmaSessaoEmSequenciaGeramUmaUnicaNotificacao() {
        assertTrue(DeduplicadorDeAvisos.registrar(context, "F1|Interlagos|Corrida|1000", 10_000L))
        assertFalse(DeduplicadorDeAvisos.registrar(context, "F1|Interlagos|Corrida|1000", 10_500L))
    }

    @Test
    fun sessoesDiferentesPodemNotificarNoMesmoInstante() {
        assertTrue(DeduplicadorDeAvisos.registrar(context, "F1|Interlagos|Corrida|1000", 10_000L))
        assertTrue(DeduplicadorDeAvisos.registrar(context, "F2|Interlagos|Corrida|1000", 10_000L))
    }

    @Test
    fun mesmaSessaoPodeGerarNovoAvisoDepoisDaJanelaDeDuplicacao() {
        assertTrue(DeduplicadorDeAvisos.registrar(context, "F1|Interlagos|Corrida|1000", 10_000L))
        assertTrue(DeduplicadorDeAvisos.registrar(context, "F1|Interlagos|Corrida|1000", 41_000L))
    }

    @Test
    fun pequenaMudancaDoRelogioNaoLiberaDuplicacaoImediata() {
        assertTrue(DeduplicadorDeAvisos.registrar(context, "F1|Interlagos|Corrida|1000", 10_000L))
        assertFalse(DeduplicadorDeAvisos.registrar(context, "F1|Interlagos|Corrida|1000", 9_500L))
    }
}
