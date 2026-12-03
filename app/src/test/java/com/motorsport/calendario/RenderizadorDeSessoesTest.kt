package com.motorsport.calendario

import android.os.Handler
import android.os.Looper
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class RenderizadorDeSessoesTest {

    @Test
    fun continuaComAsProximasSessoesQuandoUmaLinhaFalha() {
        var renderizadas = 0
        val renderizador = RenderizadorDeSessoes(
            handler = Handler(Looper.getMainLooper()),
            podeContinuar = { true },
            tamanhoLote = 1
        )

        renderizador.renderizar(
            listOf(
                { renderizadas++ },
                { throw IllegalStateException("sessão com dados inválidos") },
                { renderizadas++ }
            )
        )

        shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS)

        assertEquals(2, renderizadas)
    }

    @Test
    fun cancelarImpedeOsLotesPendentes() {
        var renderizadas = 0
        val renderizador = RenderizadorDeSessoes(
            handler = Handler(Looper.getMainLooper()),
            podeContinuar = { true },
            tamanhoLote = 1
        )

        renderizador.renderizar(listOf({ renderizadas++ }))
        renderizador.cancelar()
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(0, renderizadas)
    }
}
