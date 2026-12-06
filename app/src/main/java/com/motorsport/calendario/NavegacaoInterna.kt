package com.motorsport.calendario

import android.app.Activity
import android.content.Intent

/**
 * Ponto único para abrir telas internas a partir da navegação principal.
 *
 * Mantém as Activities existentes e padroniza a transição de entrada.
 * Os dados específicos de cada destino continuam no Intent, sem alterar
 * o contrato usado pelas telas ou pelas notificações.
 */
internal object NavegacaoInterna {

    fun abrir(activity: Activity, destino: Intent) {
        activity.startActivity(destino)
        activity.overridePendingTransition(
            R.anim.slide_in_right,
            R.anim.slide_out_left
        )
    }
}
