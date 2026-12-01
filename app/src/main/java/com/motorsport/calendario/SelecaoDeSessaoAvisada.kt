package com.motorsport.calendario

import android.content.Context
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * Compara a sessão do aviso com a programação já convertida para o fuso do aparelho.
 * Nome e instante são usados juntos para não selecionar outra sessão com nome repetido.
 */
internal object SelecaoDeSessaoAvisada {

    private val formatoData = DateTimeFormatter.ofPattern("dd/MM/uuuu")

    fun corresponde(
        context: Context,
        nomeOriginal: String,
        data: String,
        horario: String,
        nomeAvisado: String,
        inicioMs: Long
    ): Boolean {
        if (!nomeCorresponde(context, nomeOriginal, nomeAvisado) || inicioMs <= 0L) return false

        val dataLocal = runCatching {
            LocalDate.parse(data.trim(), formatoData)
        }.getOrNull() ?: return false

        val hora = Regex("""^([01]?\\d|2[0-3]):([0-5]\\d)$""")
            .matchEntire(horario.trim()) ?: return false

        val instante = dataLocal.atTime(
            hora.groupValues[1].toInt(),
            hora.groupValues[2].toInt()
        ).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

        return mesmoMinuto(instante, inicioMs)
    }

    fun corresponde(
        context: Context,
        nomeOriginal: String,
        inicio: ZonedDateTime?,
        nomeAvisado: String,
        inicioMs: Long
    ): Boolean {
        if (!nomeCorresponde(context, nomeOriginal, nomeAvisado) || inicio == null || inicioMs <= 0L) {
            return false
        }
        return mesmoMinuto(inicio.toInstant().toEpochMilli(), inicioMs)
    }

    private fun nomeCorresponde(context: Context, nomeOriginal: String, nomeAvisado: String): Boolean {
        if (nomeOriginal.isBlank() || nomeAvisado.isBlank()) return false
        val alvo = Formatacao.normalizar(nomeAvisado)
        return Formatacao.normalizar(nomeOriginal) == alvo ||
            Formatacao.normalizar(Idioma.sessao(context, nomeOriginal)) == alvo
    }

    private fun mesmoMinuto(instanteA: Long, instanteB: Long): Boolean =
        instanteA / 60_000L == instanteB / 60_000L
}
