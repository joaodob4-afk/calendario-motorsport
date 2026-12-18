package com.motorsport.calendario

import android.app.Activity
import android.content.Intent

/**
 * Centraliza as transições entre a página principal, calendários e detalhes.
 */
internal object NavegacaoInterna {

    /** Abre uma tela filha e encerra a origem, evitando acumular telas de detalhes. */
    fun abrir(activity: Activity, destino: Intent, avancando: Boolean = true) {
        abrirInterno(activity, destino, avancando, finalizarOrigem = true)
    }

    /**
     * Abre uma tela a partir da MainActivity sem encerrá-la.
     * Assim, Voltar nos detalhes sempre encontra a página principal na pilha.
     */
    fun abrirSemFinalizar(
        activity: Activity,
        destino: Intent,
        avancando: Boolean = true
    ) {
        abrirInterno(activity, destino, avancando, finalizarOrigem = false)
    }

    private fun abrirInterno(
        activity: Activity,
        destino: Intent,
        avancando: Boolean,
        finalizarOrigem: Boolean
    ) {
        activity.startActivity(destino)
        if (avancando) {
            activity.overridePendingTransition(
                R.anim.slide_in_right,
                R.anim.slide_out_left
            )
        } else {
            activity.overridePendingTransition(
                R.anim.slide_in_left,
                R.anim.slide_out_right
            )
        }
        if (finalizarOrigem) activity.finish()
    }
}
