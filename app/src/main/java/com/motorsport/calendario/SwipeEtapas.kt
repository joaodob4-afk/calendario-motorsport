package com.motorsport.calendario

import android.view.MotionEvent
import android.view.View
import kotlin.math.abs

/**
 * Detecta deslizes horizontais sem consumir os toques nem o scroll vertical da lista.
 * A lista de etapas é ordenada pelo número oficial da etapa e não atravessa categorias.
 */
internal object SwipeEtapas {
    fun anexar(
        view: View,
        etapas: List<Int>,
        etapaAtual: Int,
        aoSelecionar: (Int) -> Unit
    ) {
        val ordenadas = etapas.distinct().sorted()
        val indice = ordenadas.indexOf(etapaAtual)
        if (indice < 0) return

        val densidade = view.resources.displayMetrics.density
        val distanciaMinima = 72f * densidade
        val toque = FloatArray(2)

        view.setOnTouchListener { _, evento ->
            when (evento.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    toque[0] = evento.x
                    toque[1] = evento.y
                }
                MotionEvent.ACTION_UP -> {
                    val dx = evento.x - toque[0]
                    val dy = evento.y - toque[1]
                    if (abs(dx) >= distanciaMinima && abs(dx) > abs(dy) * 1.25f) {
                        val novoIndice = if (dx < 0) indice + 1 else indice - 1
                        if (novoIndice in ordenadas.indices) {
                            aoSelecionar(ordenadas[novoIndice])
                        }
                    }
                }
                MotionEvent.ACTION_CANCEL -> Unit
            }
            false
        }
    }
}
