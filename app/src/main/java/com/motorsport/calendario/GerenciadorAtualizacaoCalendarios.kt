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
        val atualizar: (Context, () -> Unit) -> Unit
    )

    private val fontes: List<FonteAtualizacao> = listOf(
        FonteAtualizacao(CategoriaId.F1) { contexto, concluir ->
            F1CalendarApi.atualizar(contexto, concluir)
        },
        FonteAtualizacao(CategoriaId.F2) { contexto, concluir ->
            F2CalendarJson.atualizar(contexto, concluir)
        },
        FonteAtualizacao(CategoriaId.F3) { contexto, concluir ->
            F3CalendarJson.atualizar(contexto, concluir)
        },
        FonteAtualizacao(CategoriaId.F1_ACADEMY) { contexto, concluir ->
            F1AcademyCalendarJson.atualizar(contexto, concluir)
        },
        FonteAtualizacao(CategoriaId.INDYCAR) { contexto, concluir ->
            IndyCarCalendarJson.atualizar(contexto, concluir)
        },
        FonteAtualizacao(CategoriaId.FORMULA_E) { contexto, concluir ->
            FormulaECalendarJson.atualizar(contexto, concluir)
        },
        FonteAtualizacao(CategoriaId.MOTOGP) { contexto, concluir ->
            MotoCalendarJson.atualizar(contexto, ClasseMoto.MOTOGP, concluir)
        },
        FonteAtualizacao(CategoriaId.MOTO2) { contexto, concluir ->
            MotoCalendarJson.atualizar(contexto, ClasseMoto.MOTO2, concluir)
        },
        FonteAtualizacao(CategoriaId.MOTO3) { contexto, concluir ->
            MotoCalendarJson.atualizar(contexto, ClasseMoto.MOTO3, concluir)
        },
        FonteAtualizacao(CategoriaId.WEC) { contexto, concluir ->
            MotoCalendarJson.atualizar(contexto, ClasseMoto.WEC, concluir)
        },
        FonteAtualizacao(CategoriaId.NASCAR_CUP) { contexto, concluir ->
            NascarCupCalendarJson.atualizar(contexto, concluir)
        },
        FonteAtualizacao(CategoriaId.NASCAR_OREILLY) { contexto, concluir ->
            NascarXfinityCalendarJson.atualizar(contexto, concluir)
        },
        FonteAtualizacao(CategoriaId.NASCAR_TRUCK) { contexto, concluir ->
            NascarTruckCalendarJson.atualizar(contexto, concluir)
        }
    )

    /** Identificadores cobertos pelo registro central, expostos para testes de integridade. */
    internal val categoriasRegistradas: List<CategoriaId>
        get() = fontes.map { it.categoria }

    /**
     * Dispara todas as fontes independentes. O callback recebe a categoria cuja fonte
     * terminou de atualizar e só é chamado quando essa fonte gravou uma resposta válida.
     */
    fun atualizarTodas(context: Context, aoAtualizar: (CategoriaId) -> Unit) {
        val app = context.applicationContext
        fontes.forEach { fonte ->
            fonte.atualizar(app) {
                aoAtualizar(fonte.categoria)
            }
        }
    }
}
