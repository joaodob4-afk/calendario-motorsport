package com.motorsport.calendario

import android.os.Handler

/**
 * Distribui a criação das linhas da programação por vários frames, evitando bloquear
 * a abertura dos detalhes quando uma etapa tem muitas sessões (como Le Mans no WEC).
 */
internal class RenderizadorDeSessoes(
    private val handler: Handler,
    private val podeContinuar: () -> Boolean,
    private val tamanhoLote: Int = 4
) {
    private var tarefaPendente: Runnable? = null

    fun renderizar(acoes: List<() -> Unit>) {
        cancelar()
        if (acoes.isEmpty() || !podeContinuar()) return

        var indice = 0
        lateinit var proximoLote: Runnable
        proximoLote = Runnable {
            tarefaPendente = null
            if (!podeContinuar()) return@Runnable

            val limite = minOf(indice + tamanhoLote, acoes.size)
            while (indice < limite) {
                val indiceAtual = indice++
                try {
                    acoes[indiceAtual]()
                } catch (e: Exception) {
                    // Uma linha com dados inesperados não pode interromper a programação inteira.
                    registrarFalha("RenderizadorDeSessoes.renderizar", e)
                }
            }

            if (indice < acoes.size) {
                tarefaPendente = proximoLote
                handler.postDelayed(proximoLote, 16)
            }
        }

        tarefaPendente = proximoLote
        handler.post(proximoLote)
    }

    fun cancelar() {
        tarefaPendente?.let(handler::removeCallbacks)
        tarefaPendente = null
    }
}
