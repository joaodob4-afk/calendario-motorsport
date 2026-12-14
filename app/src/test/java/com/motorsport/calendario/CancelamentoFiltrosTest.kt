package com.motorsport.calendario

import java.util.concurrent.CancellationException
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.assertFalse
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

    @Test
    fun cancelamentoNaoInterrompeOsCalculosSeguintesDoExecutor() {
        val primeiro = ExecutoresDoApp.executarCalculo {
            Thread.currentThread().interrupt()
            RegrasDeFiltro.verificarInterrupcao()
        }

        var foiCancelado = false
        try {
            primeiro.get(5, TimeUnit.SECONDS)
        } catch (falha: ExecutionException) {
            foiCancelado = falha.cause is CancellationException
        }
        assertTrue(foiCancelado)

        val proximoComecaInterrompido = AtomicBoolean(true)
        ExecutoresDoApp.executarCalculo {
            proximoComecaInterrompido.set(Thread.currentThread().isInterrupted)
        }.get(5, TimeUnit.SECONDS)

        assertFalse(proximoComecaInterrompido.get())
    }
}
