package com.motorsport.calendario

/**
 * Identificador estável da categoria. Não deve ser usado como nome no JSON, rótulo visual
 * ou chave de preferência: esses valores podem mudar sem alterar a identidade interna.
 */
internal enum class CategoriaId {
    F1,
    F2,
    F3,
    F1_ACADEMY,
    INDYCAR,
    FORMULA_E,
    MOTOGP,
    MOTO2,
    MOTO3,
    WEC,
    NASCAR_CUP,
    NASCAR_OREILLY,
    NASCAR_TRUCK
}

/** Família de implementação do calendário; não implica que as categorias compartilhem dados. */
internal enum class TipoCalendario {
    F1,
    FORMULA_JUNIOR,
    F1_ACADEMY,
    FORMULA_E,
    INDYCAR,
    MOTO,
    WEC,
    NASCAR
}

/**
 * Configuração única de identidade e apresentação de uma categoria.
 *
 * `nome` permanece igual ao campo "categoria" dos JSONs por compatibilidade.
 * `id` é a identidade interna estável; `tipoCalendario` descreve qual fluxo especializado
 * deve tratar o calendário. Não colocar carregamento de rede ou navegação nesta classe.
 */
internal data class CategoriaInfo(
    val id: CategoriaId,
    val nome: String,
    val cor: String,
    val ordem: Int,
    val tipoCalendario: TipoCalendario,
    /** Texto curto para o selo dos cards (opcional), útil para nomes muito longos. */
    val abreviacao: String? = null,
    /** Mantém o filtro disponível mesmo quando a fonte ainda não publicou etapas. */
    val exibirFiltroSemEtapas: Boolean = false
) {
    /** Nome apresentado atualmente ao usuário; mantido igual ao nome dos dados nesta etapa. */
    val nomeExibicao: String
        get() = nome
}

/**
 * Cadastro central de categorias. A lista é a fonte única para ordem, identidade,
 * apresentação e família do calendário. Os métodos antigos são mantidos para não exigir
 * migração simultânea de filtros, alertas e componentes visuais.
 */
internal object Categorias {

    /** Verde neon do app, usado por categorias que ainda não estão na lista. */
    const val COR_PADRAO = "#39FF14"

    val todas: List<CategoriaInfo> = listOf(
        CategoriaInfo(CategoriaId.F1, "F1", "#FF3B30", 0, TipoCalendario.F1),
        CategoriaInfo(CategoriaId.F2, "F2", "#26A8FF", 1, TipoCalendario.FORMULA_JUNIOR),
        CategoriaInfo(CategoriaId.F3, "F3", "#F28124", 2, TipoCalendario.FORMULA_JUNIOR),
        CategoriaInfo(CategoriaId.F1_ACADEMY, "F1 Academy", "#FF73FF", 3, TipoCalendario.F1_ACADEMY),
        CategoriaInfo(CategoriaId.INDYCAR, "IndyCar", "#B891F2", 4, TipoCalendario.INDYCAR),
        CategoriaInfo(CategoriaId.FORMULA_E, "Formula E", "#22D3EE", 5, TipoCalendario.FORMULA_E),
        CategoriaInfo(CategoriaId.MOTOGP, "MotoGP", "#FFCC00", 6, TipoCalendario.MOTO),
        CategoriaInfo(CategoriaId.MOTO2, "Moto2", "#FF5FA2", 7, TipoCalendario.MOTO),
        CategoriaInfo(CategoriaId.MOTO3, "Moto3", "#41D99C", 8, TipoCalendario.MOTO),
        CategoriaInfo(CategoriaId.WEC, "WEC", "#CBD5E1", 9, TipoCalendario.WEC),
        // NASCAR: família de verdes (cores livres), longe das demais categorias e distintas entre si
        CategoriaInfo(CategoriaId.NASCAR_CUP, "NASCAR Cup Series", "#81BF43", 10, TipoCalendario.NASCAR, "NASCAR CUP", true),
        CategoriaInfo(CategoriaId.NASCAR_OREILLY, "NASCAR O'Reilly Auto Parts Series", "#DBFABB", 11, TipoCalendario.NASCAR, "NASCAR O'REILLY", true),
        CategoriaInfo(CategoriaId.NASCAR_TRUCK, "NASCAR Craftsman Truck Series", "#2FEB2F", 12, TipoCalendario.NASCAR, "NASCAR TRUCK", true)
    )

    private val porId: Map<CategoriaId, CategoriaInfo> = todas.associateBy { it.id }

    fun porId(id: CategoriaId): CategoriaInfo = requireNotNull(porId[id])

    /** Categorias com etapas, mais as que optaram por manter o filtro visível sem dados. */
    fun visiveisNosFiltros(idsPresentes: Set<CategoriaId>): List<CategoriaInfo> =
        todas.filter { it.id in idsPresentes || it.exibirFiltroSemEtapas }

    fun info(nome: String): CategoriaInfo? =
        todas.firstOrNull { Formatacao.normalizar(it.nome) == Formatacao.normalizar(nome) }

    fun id(nome: String): CategoriaId? = info(nome)?.id

    /** Cor da categoria em #RRGGBB; categorias fora da lista usam [COR_PADRAO]. */
    fun corHex(nome: String): String = info(nome)?.cor ?: COR_PADRAO

    /** Texto do selo nos cards: abreviação, quando existir, ou o nome completo. */
    fun rotuloDoSelo(nome: String): String = (info(nome)?.abreviacao ?: nome).uppercase()
}
