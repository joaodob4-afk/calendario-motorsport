package com.motorsport.calendario

import android.view.MotionEvent
import android.view.ViewConfiguration
import androidx.recyclerview.widget.RecyclerView
import java.util.WeakHashMap
import kotlin.math.abs

/**
 * Detecta deslizes horizontais sem consumir o scroll vertical nem os toques dos itens.
 * A navegação usa a ordem oficial das etapas e permanece dentro do calendário recebido.
 */
internal object SwipeEtapas {
    private val listeners = WeakHashMap<RecyclerView, RecyclerView.OnItemTouchListener>()

    fun anexar(
        view: RecyclerView,
        etapas: List<Int>,
        etapaAtual: Int,
        aoSelecionar: (Int, Boolean) -> Unit
    ) {
        val ordenadas = etapas.distinct().sorted()
        val indice = ordenadas.indexOf(etapaAtual)
        if (indice < 0) return

        listeners.remove(view)?.let(view::removeOnItemTouchListener)

        val densidade = view.resources.displayMetrics.density
        val distanciaMinima = 72f * densidade
        val distanciaDeArraste = ViewConfiguration.get(view.context).scaledTouchSlop.toFloat()
        var inicioX = 0f
        var inicioY = 0f
        var interceptando = false

        val listener = object : RecyclerView.OnItemTouchListener {
            override fun onInterceptTouchEvent(rv: RecyclerView, evento: MotionEvent): Boolean {
                when (evento.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        inicioX = evento.x
                        inicioY = evento.y
                        interceptando = false
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = evento.x - inicioX
                        val dy = evento.y - inicioY
                        if (abs(dx) > distanciaDeArraste && abs(dx) > abs(dy) * 1.25f) {
                            interceptando = true
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        if (!interceptando) {
                            inicioX = 0f
                            inicioY = 0f
                        }
                    }
                }
                return interceptando
            }

            override fun onTouchEvent(rv: RecyclerView, evento: MotionEvent) {
                if (evento.actionMasked == MotionEvent.ACTION_UP) {
                    val dx = evento.x - inicioX
                    val dy = evento.y - inicioY
                    if (abs(dx) >= distanciaMinima && abs(dx) > abs(dy) * 1.25f) {
                        val novoIndice = if (dx < 0) indice + 1 else indice - 1
                        if (novoIndice in ordenadas.indices) {
                            aoSelecionar(ordenadas[novoIndice], dx < 0)
                        }
                    }
                    interceptando = false
                } else if (evento.actionMasked == MotionEvent.ACTION_CANCEL) {
                    interceptando = false
                }
            }

            override fun onRequestDisallowInterceptTouchEvent(disallowIntercept: Boolean) = Unit
        }

        listeners[view] = listener
        view.addOnItemTouchListener(listener)
    }
}
