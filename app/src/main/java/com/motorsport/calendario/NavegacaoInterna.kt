package com.motorsport.calendario

import android.app.Activity
import android.content.Intent

/**
 * Abre a etapa seguinte/anterior sem acumular Activities de detalhes na pilha.
 * A direção da transição acompanha a direção do gesto do usuário.
 */
internal object NavegacaoInterna {

    fun abrir(activity: Activity, destino: Intent, avancando: Boolean = true) {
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
        // Mantém apenas a tela de detalhes atual acima da página principal.
        activity.finish()
    }
}
