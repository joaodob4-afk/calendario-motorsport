package com.motorsport.calendario

import android.content.Context

/**
 * Evita que alarmes diferentes da mesma sessão gerem várias notificações juntas,
 * por exemplo quando o usuário adianta o relógio do aparelho.
 */
internal object DeduplicadorDeAvisos {

    private const val ARQUIVO = "avisos_entregues"
    private const val PREFIXO_SESSAO = "sessao|"
    private const val JANELA_DUPLICACAO_MS = 30_000L
    private const val RETENCAO_MS = 24 * 60 * 60 * 1_000L

    private val trava = Any()

    /**
     * Registra a entrega da sessão. Retorna false quando outro alarme da mesma sessão
     * já produziu uma notificação nos últimos 30 segundos.
     */
    fun registrar(context: Context, chaveSessao: String, agoraMs: Long): Boolean =
        synchronized(trava) {
            val preferencias = context.applicationContext.getSharedPreferences(
                ARQUIVO,
                Context.MODE_PRIVATE
            )
            val chave = PREFIXO_SESSAO + chaveSessao
            val ultimaEntrega = preferencias.getLong(chave, Long.MIN_VALUE)

            if (ultimaEntrega != Long.MIN_VALUE) {
                val diferenca = agoraMs - ultimaEntrega
                if (diferenca in -JANELA_DUPLICACAO_MS..JANELA_DUPLICACAO_MS) {
                    return@synchronized false
                }
            }

            val editor = preferencias.edit()
            preferencias.all.forEach { (nome, valor) ->
                if (nome.startsWith(PREFIXO_SESSAO) && valor is Long) {
                    val diferenca = agoraMs - valor
                    if (diferenca > RETENCAO_MS || diferenca < -RETENCAO_MS) {
                        editor.remove(nome)
                    }
                }
            }
            editor.putLong(chave, agoraMs).apply()
            true
        }
}
