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

    /** Identificadores cobertos pelo registro central, expostos para testes de integridade. */
    internal val categoriasRegistradas: List<CategoriaId>
        get() = fontes.map { it.categoria }

    private val resultados = mutableMapOf<CategoriaId, ResultadoAtualizacaoCalendario>()

    /** Cópia dos últimos resultados recebidos, disponível para diagnóstico e testes. */
    internal fun resultadosDaUltimaExecucao(): Map<CategoriaId, ResultadoAtualizacaoCalendario> =
        synchronized(resultados) { resultados.toMap() }

    /**
     * Dispara todas as fontes independentes e devolve o desfecho individual de cada uma.
     * Uma fonte não bloqueia nem altera o resultado das demais.
     */
    fun atualizarTodas(
        context: Context,
        aoConcluir: (CategoriaId, ResultadoAtualizacaoCalendario) -> Unit
    ) {
        val app = context.applicationContext
        synchronized(resultados) { resultados.clear() }
        fontes.forEach { fonte ->
            fonte.atualizar(app) { resultado ->
                synchronized(resultados) {
                    resultados[fonte.categoria] = resultado
                }
                aoConcluir(fonte.categoria, resultado)
            }
        }
    }
}
