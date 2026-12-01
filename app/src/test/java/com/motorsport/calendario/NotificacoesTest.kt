package com.motorsport.calendario

import android.app.Activity
import org.junit.Assert.assertFalse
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
}
