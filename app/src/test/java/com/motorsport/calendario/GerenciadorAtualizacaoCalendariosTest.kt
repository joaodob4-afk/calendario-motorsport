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
}
