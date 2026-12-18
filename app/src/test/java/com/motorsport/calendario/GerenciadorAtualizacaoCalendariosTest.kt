package com.motorsport.calendario

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GerenciadorAtualizacaoCalendariosTest {

    @Test
    fun todaCategoriaCadastradaTemUmaFonteDeAtualizacao() {
        val idsDoCadastro = Categorias.todas.map { it.id }.toSet()
        val idsDosAtualizadores = GerenciadorAtualizacaoCalendarios.categoriasRegistradas

        assertEquals(
            "Toda categoria precisa ter um atualizador registrado",
            idsDoCadastro,
            idsDosAtualizadores.toSet()
        )
    }

    @Test
    fun nenhumaCategoriaTemMaisDeUmAtualizadorRegistrado() {
        val ids = GerenciadorAtualizacaoCalendarios.categoriasRegistradas

        assertEquals(
            "Uma categoria não pode disparar duas fontes por engano",
            ids.size,
            ids.toSet().size
        )
    }

    @Test
    fun todasAsCategoriasDoCadastroEstaoCobertas() {
        assertTrue(GerenciadorAtualizacaoCalendarios.categoriasRegistradas.containsAll(
            Categorias.todas.map { it.id }
        ))
    }
    @Test
    fun classificaDeFormaUniformeOsQuatroResultadosDeAtualizacao() {
        assertEquals(
            ResultadoAtualizacaoCalendario.ATUALIZADO,
            ResultadoAtualizacaoCalendario.classificar(
                gravou = true,
                semAlteracoes = false,
                ignoradoIntervalo = false
            )
        )
        assertEquals(
            ResultadoAtualizacaoCalendario.SEM_ALTERACOES,
            ResultadoAtualizacaoCalendario.classificar(
                gravou = false,
                semAlteracoes = true,
                ignoradoIntervalo = false
            )
        )
        assertEquals(
            ResultadoAtualizacaoCalendario.IGNORADO_INTERVALO,
            ResultadoAtualizacaoCalendario.classificar(
                gravou = false,
                semAlteracoes = false,
                ignoradoIntervalo = true
            )
        )
        assertEquals(
            ResultadoAtualizacaoCalendario.FALHOU,
            ResultadoAtualizacaoCalendario.classificar(
                gravou = false,
                semAlteracoes = false,
                ignoradoIntervalo = false
            )
        )
    }

}
