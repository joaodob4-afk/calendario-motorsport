package com.motorsport.calendario

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReconciliadorDeAlarmesTest {

    @Test
    fun falhaEmUmaCategoriaPreservaSomenteOsAlarmesAntigosDela() {
        val fila = ReconciliadorDeAlarmes.reconciliar(
            anterioresPorCategoria = mapOf(
                "F1" to setOf("f1-antigo"),
                "F2" to setOf("f2-antigo")
            ),
            codigosLegados = emptySet(),
            novosPorCategoria = mapOf(
                "F1" to setOf("f1-atual"),
                "F3" to setOf("f3-atual")
            ),
            categoriasComFalha = setOf("F2")
        )

        assertEquals(setOf("f1-atual"), fila.porCategoria["F1"])
        assertEquals(setOf("f2-antigo"), fila.porCategoria["F2"])
        assertEquals(setOf("f3-atual"), fila.porCategoria["F3"])
        assertEquals(setOf("f1-atual", "f2-antigo", "f3-atual"), fila.todos)
    }

    @Test
    fun falhaAoAgendarPreservaAlarmesAntigosEOsNovosQueDeramCerto() {
        val fila = ReconciliadorDeAlarmes.reconciliar(
            anterioresPorCategoria = mapOf("IndyCar" to setOf("antigo")),
            codigosLegados = emptySet(),
            novosPorCategoria = mapOf("IndyCar" to setOf("novo-1")),
            categoriasComFalha = setOf("IndyCar")
        )

        assertEquals(setOf("antigo", "novo-1"), fila.porCategoria["IndyCar"])
    }

    @Test
    fun coletaCompletaRemoveCodigosObsoletosELegados() {
        val fila = ReconciliadorDeAlarmes.reconciliar(
            anterioresPorCategoria = mapOf(
                "F1" to setOf("f1-antigo"),
                "F2" to setOf("f2-antigo")
            ),
            codigosLegados = setOf("legado"),
            novosPorCategoria = mapOf("F1" to setOf("f1-novo")),
            categoriasComFalha = emptySet()
        )

        assertEquals(mapOf("F1" to setOf("f1-novo")), fila.porCategoria)
        assertTrue(fila.legados.isEmpty())
        assertEquals(setOf("f1-novo"), fila.todos)
    }

    @Test
    fun codigosLegadosSaoMantidosAteUmaColetaCompleta() {
        val fila = ReconciliadorDeAlarmes.reconciliar(
            anterioresPorCategoria = emptyMap(),
            codigosLegados = setOf("sem-categoria"),
            novosPorCategoria = mapOf("F1" to setOf("f1-novo")),
            categoriasComFalha = setOf("F2")
        )

        assertEquals(setOf("sem-categoria"), fila.legados)
        assertEquals(setOf("sem-categoria", "f1-novo"), fila.todos)
    }
}
