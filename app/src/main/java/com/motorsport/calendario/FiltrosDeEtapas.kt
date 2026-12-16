package com.motorsport.calendario

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.concurrent.CancellationException

/**
 * O que está filtrando a lista da tela inicial.
 *
 * - [categoria]: vazio = todas; senão, só as etapas dessa categoria (botões do topo).
 * - [mostrarFinalizadas]: desligado, as etapas que já terminaram ficam escondidas.
 * - [paises]: vazio = todos; senão, só etapas desses países (o texto é o campo "pais" dos dados).
 * - [meses]: vazio = todos; senão, só etapas que acontecem nesses meses (formato "2026-11").
 */
internal data class FiltrosDeEtapas(
    val categoria: String = "",
    val mostrarFinalizadas: Boolean = false,
    val paises: Set<String> = emptySet(),
    val meses: Set<String> = emptySet()
) {
    /** Identificador estável resolvido para a categoria selecionada, se ela for conhecida. */
    val categoriaId: CategoriaId?
        get() = categoria.takeIf { it.isNotBlank() }?.let(Categorias::id)

    /**
     * Compara pela identidade central quando a categoria é conhecida. Mantém a comparação
     * normalizada antiga para valores legados/desconhecidos, sem quebrar filtros salvos.
     */
    fun correspondeCategoria(nome: String): Boolean {
        if (categoria.isBlank()) return true
        val id = categoriaId
        return if (id != null) {
            Categorias.id(nome) == id
        } else {
            Formatacao.normalizar(nome) == Formatacao.normalizar(categoria)
        }
    }

    /** Quantos filtros do painel (sem contar a categoria) estão ligados. */
    val quantosAtivos: Int
        get() = (if (mostrarFinalizadas) 1 else 0) + paises.size + meses.size
}

/**
 * Regras do filtro da tela inicial, sem dependência do Android para poderem ser testadas
 * automaticamente.
 */
internal object RegrasDeFiltro {

    /** Interrompe cooperativamente cálculos substituídos por filtros ou dados mais recentes. */
    internal fun verificarInterrupcao() {
        if (Thread.currentThread().isInterrupted) {
            throw CancellationException("Cálculo de filtros substituído por uma versão mais recente.")
        }
    }

    private fun lerData(texto: String): LocalDate? =
        if (texto.isBlank()) null else runCatching { LocalDate.parse(texto) }.getOrNull()

    fun inicio(etapa: MainActivity.Etapa): LocalDate? = lerData(etapa.dataInicio)

    /**
     * Último dia da etapa. Sem data de fim (ou com fim antes do início), considera 3 dias de
     * evento. Sem data de início, a etapa nunca é tratada como finalizada.
     */
    fun fim(etapa: MainActivity.Etapa, hoje: LocalDate): LocalDate {
        val inicio = inicio(etapa) ?: hoje
        val fim = lerData(etapa.dataFim) ?: inicio.plusDays(2)
        return if (fim.isBefore(inicio)) inicio.plusDays(2) else fim
    }

    /** Horas que a etapa ainda conta como em andamento depois de começar a última sessão. */
    internal const val HORAS_APOS_ULTIMA_SESSAO = 4L

    /**
     * Terminou quando o último dia já passou ou, se o horário da última sessão é conhecido
     * ([MainActivity.Etapa.terminaEmMs]), quando esse horário já passou. Assim a etapa não fica
     * "em andamento" o dia inteiro depois de a corrida acabar.
     */
    fun finalizada(
        etapa: MainActivity.Etapa,
        hoje: LocalDate,
        agora: Instant = Instant.now()
    ): Boolean =
        fim(etapa, hoje).isBefore(hoje) ||
            (etapa.terminaEmMs > 0L && agora.toEpochMilli() >= etapa.terminaEmMs)

    /**
     * Preenche [MainActivity.Etapa.terminaEmMs] com o fim da última sessão + uma margem. Só vale
     * quando a última sessão conhecida cai no último dia da etapa (se alguma sessão final ainda está
     * "A confirmar", a última conhecida é mais cedo e não diz nada sobre o fim). Resistência (WEC)
     * fica de fora: a corrida de 24 horas começa um dia antes do fim.
     */
    fun comFimPorHorario(
        etapas: List<MainActivity.Etapa>,
        sessoes: List<SessaoParaAviso>
    ): List<MainActivity.Etapa> {
        verificarInterrupcao()
        if (sessoes.isEmpty()) return etapas

        val ultimas = ultimaSessaoPorEtapa(etapas, sessoes)
        val fuso = ZoneId.systemDefault()
        val resultado = ArrayList<MainActivity.Etapa>(etapas.size)

        for (etapa in etapas) {
            verificarInterrupcao()
            val ultima = ultimas[etapa]
            val ajustada = if (
                ultima == null ||
                Formatacao.normalizar(etapa.categoria) == "wec" ||
                !sessaoDefineFimDaEtapa(ultima.nome)
            ) {
                etapa
            } else {
                val instante = ultima.inicio.toInstant()
                val diaDaUltima = instante.atZone(fuso).toLocalDate()
                if (diaDaUltima.isBefore(fim(etapa, diaDaUltima))) {
                    etapa
                } else {
                    etapa.copy(
                        terminaEmMs = instante.plus(Duration.ofHours(HORAS_APOS_ULTIMA_SESSAO)).toEpochMilli()
                    )
                }
            }
            resultado += ajustada
        }
        return resultado
    }

    /** Meses ("2026-11") em que a etapa acontece: o do início e o do fim (podem ser diferentes). */
    fun mesesDaEtapa(etapa: MainActivity.Etapa): Set<String> {
        val inicio = inicio(etapa) ?: return emptySet()
        val fim = lerData(etapa.dataFim)?.takeIf { !it.isBefore(inicio) } ?: inicio
        return setOf(YearMonth.from(inicio).toString(), YearMonth.from(fim).toString())
    }

    /**
     * Etapas que a categoria e a opção de finalizadas deixam passar. É a partir delas que se
     * montam as opções de país e de mês, para não oferecer uma opção que não mostra nada.
     */
    fun base(
        etapas: List<MainActivity.Etapa>,
        filtros: FiltrosDeEtapas,
        hoje: LocalDate
    ): List<MainActivity.Etapa> {
        verificarInterrupcao()
        val resultado = ArrayList<MainActivity.Etapa>()

        for (etapa in etapas) {
            verificarInterrupcao()
            if (
                filtros.correspondeCategoria(etapa.categoria) &&
                (filtros.mostrarFinalizadas || !finalizada(etapa, hoje))
            ) {
                resultado += etapa
            }
        }
        return resultado
    }

    /**
     * Os horários (instantes exatos) das sessões de cada etapa. A sessão é da etapa se for da
     * mesma categoria e cair entre dois dias antes do início e dois depois do fim. Quando a
     * fonte informa o nome do evento, ele também desambigua etapas próximas (doubleheaders).
     * Etapa sem nenhuma sessão com horário confirmado não aparece no resultado.
     */
    private data class SessaoIndexada(
        val sessao: SessaoParaAviso,
        val dia: LocalDate
    )

    /**
     * Índice ordenado das sessões da última lista coletada.
     *
     * Os filtros da tela principal podem ser alterados várias vezes sem que os horários mudem.
     * Reagrupar e ordenar todas as sessões a cada toque repetia trabalho desnecessário. A lista
     * de sessões é substituída quando uma nova coleta termina; comparar por identidade evita
     * reutilizar o índice depois dessa atualização.
     */
    private data class IndiceSessoes(
        val origem: List<SessaoParaAviso>,
        val porCategoria: Map<String, List<SessaoIndexada>>
    )

    private val travaIndiceSessoes = Any()

    @Volatile
    private var indiceSessoesCacheado: IndiceSessoes? = null

    private fun indiceSessoes(sessoes: List<SessaoParaAviso>): IndiceSessoes {
        verificarInterrupcao()
        indiceSessoesCacheado?.takeIf { it.origem === sessoes }?.let { return it }

        return synchronized(travaIndiceSessoes) {
            verificarInterrupcao()
            indiceSessoesCacheado?.takeIf { it.origem === sessoes } ?: run {
                val agrupadas = HashMap<String, MutableList<SessaoIndexada>>()
                for (sessao in sessoes) {
                    verificarInterrupcao()
                    agrupadas.getOrPut(Formatacao.normalizar(sessao.categoria)) { mutableListOf() }
                        .add(SessaoIndexada(sessao, sessao.inicio.toLocalDate()))
                }

                val porCategoria = agrupadas.mapValues { (_, lista) ->
                    verificarInterrupcao()
                    lista.sortedBy { it.dia }
                }
                IndiceSessoes(sessoes, porCategoria).also {
                    indiceSessoesCacheado = it
                }
            }
        }
    }

    /** Primeiro índice cujo dia é igual ou posterior à data informada. */
    private fun limiteInferior(sessoes: List<SessaoIndexada>, data: LocalDate): Int {
        var inicio = 0
        var fim = sessoes.size
        while (inicio < fim) {
            val meio = (inicio + fim) ushr 1
            if (sessoes[meio].dia < data) {
                inicio = meio + 1
            } else {
                fim = meio
            }
        }
        return inicio
    }

    private fun sessoesPorEtapa(
        etapas: List<MainActivity.Etapa>,
        sessoes: List<SessaoParaAviso>
    ): Map<MainActivity.Etapa, List<SessaoParaAviso>> {
        verificarInterrupcao()
        if (sessoes.isEmpty()) return emptyMap()

        // Reutiliza o índice enquanto a mesma coleta estiver em uso. Cada etapa consulta
        // somente o intervalo de datas relevante por busca binária.
        val porCategoria = indiceSessoes(sessoes).porCategoria
        val resultado = HashMap<MainActivity.Etapa, List<SessaoParaAviso>>()

        for (etapa in etapas) {
            verificarInterrupcao()
            val inicio = inicio(etapa) ?: continue
            val fim = lerData(etapa.dataFim)?.takeIf { !it.isBefore(inicio) } ?: inicio
            val daCategoria = porCategoria[Formatacao.normalizar(etapa.categoria)] ?: continue
            val eventoDaEtapa = Formatacao.normalizar(etapa.nomeEvento)

            // Mantém a janela original de dois dias antes/depois, mas busca só esse intervalo.
            val primeiro = limiteInferior(daCategoria, inicio.minusDays(2))
            val depoisDoUltimo = limiteInferior(daCategoria, fim.plusDays(3))
            val correspondentes = ArrayList<SessaoParaAviso>()
            val locaisDaEtapa = listOf(etapa.local, etapa.circuito)
                .asSequence()
                .filter { it.isNotBlank() }
                .map(Formatacao::normalizar)
                .toSet()

            for (indice in primeiro until depoisDoUltimo) {
                if ((indice and 0x0F) == 0) verificarInterrupcao()
                val sessao = daCategoria[indice].sessao
                val diaDaSessao = daCategoria[indice].dia
                val eventoDaSessao = Formatacao.normalizar(sessao.evento)
                val mesmoEvento = (eventoDaEtapa.isBlank() && eventoDaSessao.isBlank()) ||
                    (eventoDaEtapa.isNotBlank() && eventoDaSessao == eventoDaEtapa)
                val mesmoLocal = sessao.local.isNotBlank() &&
                    Formatacao.normalizar(sessao.local) in locaisDaEtapa &&
                    !diaDaSessao.isBefore(inicio.minusDays(1)) &&
                    !diaDaSessao.isAfter(fim.plusDays(1))
                if (mesmoEvento || mesmoLocal) correspondentes += sessao
            }

            if (correspondentes.isNotEmpty()) resultado[etapa] = correspondentes
        }

        return resultado
    }

    private fun ultimaSessaoPorEtapa(
        etapas: List<MainActivity.Etapa>,
        sessoes: List<SessaoParaAviso>
    ): Map<MainActivity.Etapa, SessaoParaAviso> {
        val associadas = sessoesPorEtapa(etapas, sessoes)
        val resultado = HashMap<MainActivity.Etapa, SessaoParaAviso>(associadas.size)
        for ((etapa, lista) in associadas) {
            verificarInterrupcao()
            resultado[etapa] = sessaoFinalDaEtapa(lista)
        }
        return resultado
    }

    private fun sessaoFinalDaEtapa(sessoes: List<SessaoParaAviso>): SessaoParaAviso =
        sessoes
            .filter { sessaoDefineFimDaEtapa(it.nome) }
            .maxByOrNull { it.inicio.toInstant() }
            ?: sessoes.maxBy { it.inicio.toInstant() }

    /** Só a corrida principal (não sprint/abertura/grid invertido) define o fim do evento. */
    private fun sessaoDefineFimDaEtapa(nome: String): Boolean {
        val normalizado = Formatacao.normalizar(nome)
        if (!PlanoDeAvisos.ehCorrida(nome)) return false
        return listOf("sprint", "grid invertido", "abertura").none { it in normalizado }
    }

    /** Quando começa a primeira sessão de cada etapa. */
    fun primeirasSessoes(
        etapas: List<MainActivity.Etapa>,
        sessoes: List<SessaoParaAviso>
    ): Map<MainActivity.Etapa, Instant> {
        val associadas = sessoesPorEtapa(etapas, sessoes)
        val resultado = HashMap<MainActivity.Etapa, Instant>(associadas.size)
        for ((etapa, lista) in associadas) {
            verificarInterrupcao()
            resultado[etapa] = lista.minBy { it.inicio.toInstant() }.inicio.toInstant()
        }
        return resultado
    }

    /** Quando começa a última sessão de cada etapa (em geral, a corrida). */
    fun ultimasSessoes(
        etapas: List<MainActivity.Etapa>,
        sessoes: List<SessaoParaAviso>
    ): Map<MainActivity.Etapa, Instant> {
        val ultimas = ultimaSessaoPorEtapa(etapas, sessoes)
        val resultado = HashMap<MainActivity.Etapa, Instant>(ultimas.size)
        for ((etapa, sessao) in ultimas) {
            verificarInterrupcao()
            resultado[etapa] = sessao.inicio.toInstant()
        }
        return resultado
    }

    /**
     * A lista da tela inicial: todos os filtros aplicados. A ordem é a de quem começa mais cedo:
     * pela primeira sessão de cada etapa, quando os horários são conhecidos ([sessoes]); sem
     * eles, pelo primeiro dia. Etapas sem data vão para o fim.
     */
    data class ResultadoAplicacao(
        val etapas: List<MainActivity.Etapa>,
        val primeirasSessoes: Map<MainActivity.Etapa, Instant>,
        val ultimasSessoes: Map<MainActivity.Etapa, Instant>
    )

    /**
     * Aplica os filtros e calcula os dois horários por etapa em uma única associação.
     * Antes, a tela principal percorria as mesmas sessões separadamente para descobrir
     * a primeira e a última sessão, repetindo trabalho na thread da interface.
     */
    fun aplicarComSessoes(
        etapas: List<MainActivity.Etapa>,
        filtros: FiltrosDeEtapas,
        hoje: LocalDate,
        sessoes: List<SessaoParaAviso> = emptyList()
    ): ResultadoAplicacao {
        verificarInterrupcao()
        val filtradas = ArrayList<MainActivity.Etapa>()
        for (etapa in base(etapas, filtros, hoje)) {
            verificarInterrupcao()
            if (
                (filtros.paises.isEmpty() || etapa.pais in filtros.paises) &&
                (filtros.meses.isEmpty() || mesesDaEtapa(etapa).any { it in filtros.meses })
            ) {
                filtradas += etapa
            }
        }

        val associadas = sessoesPorEtapa(filtradas, sessoes)
        val primeiras = HashMap<MainActivity.Etapa, Instant>(associadas.size)
        val ultimas = HashMap<MainActivity.Etapa, Instant>(associadas.size)
        for ((etapa, lista) in associadas) {
            verificarInterrupcao()
            primeiras[etapa] = lista.minBy { it.inicio.toInstant() }.inicio.toInstant()
            ultimas[etapa] = sessaoFinalDaEtapa(lista).inicio.toInstant()
        }

        val fuso = ZoneId.systemDefault()
        val ordenadas = filtradas.sortedWith(Comparator { a, b ->
            verificarInterrupcao()
            val inicioA = primeiras[a]
                ?: inicio(a)?.atStartOfDay(fuso)?.toInstant()
                ?: Instant.MAX
            val inicioB = primeiras[b]
                ?: inicio(b)?.atStartOfDay(fuso)?.toInstant()
                ?: Instant.MAX
            inicioA.compareTo(inicioB)
        })

        verificarInterrupcao()
        return ResultadoAplicacao(ordenadas, primeiras, ultimas)
    }

    fun aplicar(
        etapas: List<MainActivity.Etapa>,
        filtros: FiltrosDeEtapas,
        hoje: LocalDate,
        sessoes: List<SessaoParaAviso> = emptyList()
    ): List<MainActivity.Etapa> =
        aplicarComSessoes(etapas, filtros, hoje, sessoes).etapas

    /** Países que aparecem nas etapas de [base] (nomes como estão nos dados). */
    fun paisesDisponiveis(base: List<MainActivity.Etapa>): List<String> =
        base.map { it.pais }.filter { it.isNotBlank() }.distinct()

    /** Meses ("2026-11") das etapas de [base], em ordem cronológica. */
    fun mesesDisponiveis(base: List<MainActivity.Etapa>): List<String> =
        base.flatMap { mesesDaEtapa(it) }.distinct().sorted()

    /**
     * Tira dos filtros o que deixou de existir (por exemplo, o país de uma etapa finalizada
     * depois de esconder as finalizadas), para nunca sobrar um filtro que esvazia a lista
     * sem o usuário ver.
     */
    fun podar(
        etapas: List<MainActivity.Etapa>,
        filtros: FiltrosDeEtapas,
        hoje: LocalDate
    ): FiltrosDeEtapas {
        val paisesDisponiveis = HashSet<String>()
        val mesesDisponiveis = HashSet<String>()

        // A versão anterior criava uma lista intermediária e percorria essa lista mais duas
        // vezes para obter países e meses. Uma única passagem preserva as mesmas regras.
        for (etapa in etapas) {
            verificarInterrupcao()
            if (
                !filtros.correspondeCategoria(etapa.categoria) ||
                (!filtros.mostrarFinalizadas && finalizada(etapa, hoje))
            ) continue

            if (etapa.pais.isNotBlank()) paisesDisponiveis += etapa.pais
            mesesDisponiveis.addAll(mesesDaEtapa(etapa))
        }

        return filtros.copy(
            paises = filtros.paises.intersect(paisesDisponiveis),
            meses = filtros.meses.intersect(mesesDisponiveis)
        )
    }
}
