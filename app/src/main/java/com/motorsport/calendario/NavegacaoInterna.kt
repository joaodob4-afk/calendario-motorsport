package com.motorsport.calendario

import android.app.Activity
import android.content.Intent

/**
 * Centraliza as transições entre telas.
 *
 * Navegações comuns preservam a origem na pilha para que Voltar retorne à tela anterior.
 * A troca de etapa por gesto substitui a tela atual para não acumular detalhes visitados.
 */
internal object NavegacaoInterna {

    fun abrir(activity: Activity, destino: Intent, avancando: Boolean = true) {
        abrirInterno(activity, destino, avancando, finalizarOrigem = false)
    }

    /** Abre a tela de destino e encerra a origem; reservado à troca de etapa por deslize. */
    fun substituir(activity: Activity, destino: Intent, avancando: Boolean = true) {
        abrirInterno(activity, destino, avancando, finalizarOrigem = true)
    }

    private fun abrirInterno(
        activity: Activity,
        destino: Intent,
        avancando: Boolean,
        finalizarOrigem: Boolean
    ) {
        activity.startActivity(destino)
        activity.overridePendingTransition(
            if (avancando) R.anim.slide_in_right else R.anim.slide_in_left,
            if (avancando) R.anim.slide_out_left else R.anim.slide_out_right
        )
        if (finalizarOrigem) activity.finish()
    }
}
