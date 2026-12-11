package com.motorsport.calendario

import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.assertTrue
import org.junit.Test

class CancelamentoFiltrosTest {

    @Test
    fun calculoInterrompidoEncerraSemContinuarProcessamento() {
        val cancelado = AtomicBoolean(false)
        val thread = Thread {
            Thread.currentThread().interrupt()
            try {
                RegrasDeFiltro.comFimPorHorario(emptyList(), emptyList())
            } catch (_: CancellationException) {
                cancelado.set(true)
            }
        }

        thread.start()
        thread.join()

        assertTrue(cancelado.get())
    }
}
