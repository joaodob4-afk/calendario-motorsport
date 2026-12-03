package com.motorsport.calendario

/** Códigos de alarmes mantidos, agrupados pela categoria que os criou. */
internal data class FilaDeCodigosDeAviso(
    val porCategoria: Map<String, Set<String>>,
    val legados: Set<String> = emptySet()
) {
    val todos: Set<String>
        get() = porCategoria.values.flatMap { it }.toSet() + legados
}

/**
 * Substitui os alarmes das categorias lidas corretamente, mas mantém a fila anterior das
 * categorias cujo calendário ou agendamento falhou. Códigos antigos sem categoria ficam
 * preservados até uma execução completa permitir identificá-los com segurança.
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
