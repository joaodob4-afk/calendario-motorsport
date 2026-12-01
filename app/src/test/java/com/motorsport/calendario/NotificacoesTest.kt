package com.motorsport.calendario

import android.app.Activity
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class NotificacoesTest {

    @Test
    @Config(sdk = [30])
    fun naoPedeAcessoEspecialAntesDoAndroid12() {
        val activity = Robolectric.buildActivity(Activity::class.java).create().get()
        assertFalse(Notificacoes.precisaPermissaoAlarmeExato(activity))
    }

    @Test
    @Config(sdk = [33])
    fun naoPedeAcessoEspecialNoAndroid13OuMaisNovo() {
        val activity = Robolectric.buildActivity(Activity::class.java).create().get()
        assertFalse(Notificacoes.precisaPermissaoAlarmeExato(activity))
    }

    @Test
    @Config(sdk = [30])
    fun bloqueiaAvisosRepetidosDaMesmaSessaoNoMesmoHorario() {
        val activity = Robolectric.buildActivity(Activity::class.java).create().get()
        val inicio = 1_800_000_000_000L
        val agora = 1_799_999_000_000L

        assertTrue(
            Notificacoes.podeExibirAvisoDaSessao(
                activity, "F1", "São Paulo", "Corrida", inicio, agora
            )
        )
        assertFalse(
            Notificacoes.podeExibirAvisoDaSessao(
                activity, "F1", "São Paulo", "Corrida", inicio, agora + 1_000L
            )
        )
        assertFalse(
            Notificacoes.podeExibirAvisoDaSessao(
                activity, "f1", "sao paulo", "corrida", inicio, agora + 30_000L
            )
        )
    }

    @Test
    @Config(sdk = [30])
    fun permiteOutraSessaoEUmNovoAvisoDepoisDoIntervalo() {
        val activity = Robolectric.buildActivity(Activity::class.java).create().get()
        val inicio = 1_800_000_000_000L
        val agora = 1_799_999_000_000L

        assertTrue(
            Notificacoes.podeExibirAvisoDaSessao(
                activity, "F1", "São Paulo", "Corrida", inicio, agora
            )
        )
        assertTrue(
            Notificacoes.podeExibirAvisoDaSessao(
                activity, "F1", "São Paulo", "Classificação", inicio, agora + 1_000L
            )
        )
        assertTrue(
            Notificacoes.podeExibirAvisoDaSessao(
                activity, "F1", "São Paulo", "Corrida", inicio, agora + 120_000L
            )
        )
    }
}
