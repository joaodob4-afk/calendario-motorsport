package com.motorsport.calendario

/** Alarm codes currently retained, grouped by the category that created them. */
internal data class FilaDeCodigosDeAviso(
    val porCategoria: Map<String, Set<String>>,
    val legados: Set<String> = emptySet()
) {
    val todos: Set<String>
        get() = porCategoria.values.flatMap { it }.toSet() + legados
}

/**
 * Replaces alarms for categories read successfully, but keeps the previous queue for categories
 * whose calendar or AlarmManager operation failed. Legacy codes remain until a complete run can
 * safely identify their category.
 */
internal object ReconciliadorDeAlarmes {

    fun reconciliar(
        anterioresPorCategoria: Map<String, Set<String>>,
        codigosLegados: Set<String>,
        novosPorCategoria: Map<String, Set<String>>,
        categoriasComFalha: Set<String>
    ): FilaDeCodigosDeAviso {
        val categorias = (
            anterioresPorCategoria.keys +
                novosPorCategoria.keys +
                categoriasComFalha
            ).toSet()
        val resultado = mutableMapOf<String, Set<String>>()

        for (categoria in categorias) {
            val antigos = anterioresPorCategoria[categoria].orEmpty()
            val novos = novosPorCategoria[categoria].orEmpty()
            val codigos = if (categoria in categoriasComFalha) antigos + novos else novos
            if (codigos.isNotEmpty()) resultado[categoria] = codigos
        }

        return FilaDeCodigosDeAviso(
            porCategoria = resultado,
            legados = if (categoriasComFalha.isEmpty()) emptySet() else codigosLegados
        )
    }
}
