package com.motorsport.calendario

/**
 * Tradução dos nomes de sessões para os dois idiomas.
 *
 * Os calendários podem fornecer nomes em português ou em inglês, dependendo da categoria
 * e da fonte. A tradução acontece somente na apresentação; os dados originais permanecem
 * intactos. O idioma de destino é decidido uma única vez por Idioma, conforme os recursos
 * localizados pelo Android para o idioma do aparelho.
 */
internal object TraducaoDeSessoes {

    private data class Regra(val termo: Regex, val destino: String)

    private val espacosRepetidos = Regex("\\s+")

    // Expressões compostas precisam vir antes dos termos genéricos.
    private val paraIngles = listOf(
        "Classificação Sprint" to "Sprint Qualifying",
        "Corrida com Grid Invertido" to "Reverse Grid Race",
        "Corrida Grid Invertido" to "Reverse Grid Race",
        "Corrida de Abertura" to "Opening Race",
        "Corrida Principal" to "Feature Race",
        "Corrida Sprint" to "Sprint Race",
        "Corrida de Classificação" to "Qualifying Race",
        "Corrida Feature" to "Feature Race",
        "Competição de Pit Stop" to "Pit Stop Competition",
        "Treino Livre" to "Free Practice",
        "Treino Final" to "Final Practice",
        "Classificação" to "Qualifying",
        "Corrida" to "Race",
        "Rodada" to "Round",
        "Treino" to "Practice"
    )

    private val paraPortugues = listOf(
        "Warm-up" to "Aquecimento",
        "Warm Up" to "Aquecimento",
        "Pit Stop Competition" to "Competição de Pit Stop",
        "Reverse Grid Race" to "Corrida com Grid Invertido",
        "Opening Race" to "Corrida de Abertura",
        "Feature Race" to "Corrida Principal",
        "Corrida Feature" to "Corrida Principal",
        "Corrida Grid Invertido" to "Corrida com Grid Invertido",
        "Sprint Qualifying" to "Classificação Sprint",
        "Sprint Race" to "Corrida Sprint",
        "Qualifying Race" to "Corrida de Classificação",
        "Final Practice" to "Treino Final",
        "Free Practice" to "Treino Livre",
        "Qualifying" to "Classificação",
        "Practice" to "Treino",
        "Race" to "Corrida",
        "Round" to "Rodada"
    )

    private val regrasParaIngles = compilarRegras(paraIngles)
    private val regrasParaPortugues = compilarRegras(paraPortugues)

    private fun compilarRegras(regras: List<Pair<String, String>>): List<Regra> =
        regras.map { (origem, destino) ->
            Regra(
                Regex(
                    "(?<![\\p{L}\\p{N}-])${Regex.escape(origem)}(?![\\p{L}\\p{N}-])",
                    RegexOption.IGNORE_CASE
                ),
                destino
            )
        }

    /**
     * Substitui termos completos, sem alterar palavras maiores como "Pre-Race".
     * Normaliza espaços repetidos e não separáveis que podem vir das fontes.
     */
    private fun substituir(nome: String, regras: List<Regra>): String {
        val normalizado = nome
            .replace('\u00A0', ' ')
            .replace(espacosRepetidos, " ")
            .trim()

        return regras.fold(normalizado) { texto, regra ->
            regra.termo.replace(texto, regra.destino)
        }
    }

    fun paraIngles(nome: String): String = substituir(nome, regrasParaIngles)

    fun paraPortugues(nome: String): String = substituir(nome, regrasParaPortugues)
}
