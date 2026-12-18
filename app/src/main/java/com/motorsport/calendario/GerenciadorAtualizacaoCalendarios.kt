package com.motorsport.calendario

import android.content.Context

/**
 * Ponto único de coordenação das atualizações remotas dos calendários.
 *
 * Cada categoria mantém sua fonte e seu validador próprios. O gerenciador apenas registra
 * e dispara essas fontes; não mistura JSONs, não altera regras específicas e não substitui
 * um calendário válido quando uma fonte falha.
 */
internal object GerenciadorAtualizacaoCalendarios {

    private data class FonteAtualizacao(
        val categoria: CategoriaId,
        val atualizar: (Context, (ResultadoAtualizacaoCalendario) -> Unit) -> Unit
    )

    private val fontes: List<FonteAtualizacao> = listOf(
        FonteAtualizacao(CategoriaId.F1) { contexto, concluir ->
            F1CalendarApi.atualizarComResultado(contexto, concluir)
        },
        FonteAtualizacao(CategoriaId.F2) { contexto, concluir ->
            F2CalendarJson.atualizarComResultado(contexto, concluir)
        },
        FonteAtualizacao(CategoriaId.F3) { contexto, concluir ->
            F3CalendarJson.atualizarComResultado(contexto, concluir)
        },
        FonteAtualizacao(CategoriaId.F1_ACADEMY) { contexto, concluir ->
            F1AcademyCalendarJson.atualizarComResultado(contexto, concluir)
        },
        FonteAtualizacao(CategoriaId.INDYCAR) { contexto, concluir ->
            IndyCarCalendarJson.atualizarComResultado(contexto, concluir)
        },
        FonteAtualizacao(CategoriaId.FORMULA_E) { contexto, concluir ->
            FormulaECalendarJson.atualizarComResultado(contexto, concluir)
        },
        FonteAtualizacao(CategoriaId.MOTOGP) { contexto, concluir ->
            MotoCalendarJson.atualizarComResultado(contexto, ClasseMoto.MOTOGP, concluir)
        },
        FonteAtualizacao(CategoriaId.MOTO2) { contexto, concluir ->
            MotoCalendarJson.atualizarComResultado(contexto, ClasseMoto.MOTO2, concluir)
        },
        FonteAtualizacao(CategoriaId.MOTO3) { contexto, concluir ->
            MotoCalendarJson.atualizarComResultado(contexto, ClasseMoto.MOTO3, concluir)
        },
        FonteAtualizacao(CategoriaId.WEC) { contexto, concluir ->
            MotoCalendarJson.atualizarComResultado(contexto, ClasseMoto.WEC, concluir)
        },
        FonteAtualizacao(CategoriaId.NASCAR_CUP) { contexto, concluir ->
            NascarCupCalendarJson.atualizarComResultado(contexto, concluir)
        },
        FonteAtualizacao(CategoriaId.NASCAR_OREILLY) { contexto, concluir ->
            NascarXfinityCalendarJson.atualizarComResultado(contexto, concluir)
        },
        FonteAtualizacao(CategoriaId.NASCAR_TRUCK) { contexto, concluir ->
            NascarTruckCalendarJson.atualizarComResultado(contexto, concluir)
        }
    )

    private val fontesPorCategoria = fontes.associateBy { it.categoria }

    /** Identificadores cobertos pelo registro central, expostos para testes de integridade. */
    internal val categoriasRegistradas: List<CategoriaId>
        get() = fontes.map { it.categoria }

    private val trava = Any()
    private val atualizacoesEmAndamento =
        mutableMapOf<CategoriaId, MutableList<(ResultadoAtualizacaoCalendario) -> Unit>>()
    private val resultados = mutableMapOf<CategoriaId, ResultadoAtualizacaoCalendario>()

    /** Cópia dos últimos resultados recebidos, disponível para diagnóstico e testes. */
    internal fun resultadosDaUltimaExecucao(): Map<CategoriaId, ResultadoAtualizacaoCalendario> =
        synchronized(trava) { resultados.toMap() }

    /**
     * Atualiza uma categoria. Chamadas simultâneas para a mesma categoria compartilham
     * uma única requisição; todos os solicitantes recebem o mesmo resultado.
     */
    fun atualizar(
        context: Context,
        categoria: CategoriaId,
        aoConcluir: (ResultadoAtualizacaoCalendario) -> Unit
    ) {
        val fonte = fontesPorCategoria[categoria]
        if (fonte == null) {
            aoConcluir(ResultadoAtualizacaoCalendario.FALHOU)
            return
        }

        val iniciar = synchronized(trava) {
            val callbacks = atualizacoesEmAndamento[categoria]
            if (callbacks != null) {
                callbacks.add(aoConcluir)
                false
            } else {
                atualizacoesEmAndamento[categoria] = mutableListOf(aoConcluir)
                true
            }
        }
        if (!iniciar) return

        try {
            fonte.atualizar(context.applicationContext) { resultado ->
                val callbacks = synchronized(trava) {
                    resultados[categoria] = resultado
                    atualizacoesEmAndamento.remove(categoria).orEmpty().toList()
                }
                callbacks.forEach { callback ->
                    runCatching { callback(resultado) }
                        .onFailure { registrarFalha("GerenciadorAtualizacaoCalendarios.callback.$categoria", it) }
                }
            }
        } catch (e: Exception) {
            registrarFalha("GerenciadorAtualizacaoCalendarios.atualizar.$categoria", e)
            val callbacks = synchronized(trava) {
                resultados[categoria] = ResultadoAtualizacaoCalendario.FALHOU
                atualizacoesEmAndamento.remove(categoria).orEmpty().toList()
            }
            callbacks.forEach { callback ->
                runCatching { callback(ResultadoAtualizacaoCalendario.FALHOU) }
                    .onFailure { registrarFalha("GerenciadorAtualizacaoCalendarios.callback.$categoria", it) }
            }
        }
    }

    /**
     * Dispara todas as fontes independentes e devolve o desfecho individual de cada uma.
     * Uma fonte não bloqueia nem altera o resultado das demais. Categorias já em andamento
     * são reutilizadas em vez de iniciar uma segunda requisição.
     */
    fun atualizarTodas(
        context: Context,
        aoConcluir: (CategoriaId, ResultadoAtualizacaoCalendario) -> Unit
    ) {
        synchronized(trava) { resultados.clear() }
        fontes.forEach { fonte ->
            atualizar(context, fonte.categoria) { resultado ->
                aoConcluir(fonte.categoria, resultado)
            }
        }
    }
}
