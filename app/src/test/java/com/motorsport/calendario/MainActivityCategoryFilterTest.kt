package com.motorsport.calendario

import android.os.Looper
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class MainActivityCategoryFilterTest {

    @Test
    fun calendarioFormulaEAtualizadoApareceAoVoltarParaHome() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).create().get()
        val f1 = etapa("F1", "2099-03-01")
        activity.setCampo("etapasF1Dinamicas", listOf(f1))
        activity.setCampo("carregandoCalendarios", false)
        activity.setCampo("carregamentoCalendariosEmAndamento", true)
        activity.setCampo("listaPrincipalPrecisaAtualizar", true)
        activity.chamarMetodo("montarChipsDeCategoria")
        activity.chamarMetodo("mostrarEtapas")
        aguardarRenderizacao()

        val formulaE = etapa("Formula E", "2099-04-01")
        activity.setCampo("etapasFormulaEDinamicas", listOf(formulaE))
        activity.setCampo("listaPrincipalPrecisaAtualizar", true)
        activity.chamarMetodo("mostrarMenu", Boolean::class.javaPrimitiveType!!)
        aguardarRenderizacao()

        val chips = activity.findViewById<LinearLayout>(R.id.containerChips)
        assertTrue(
            (0 until chips.childCount)
                .map { chips.getChildAt(it) }
                .filterIsInstance<TextView>()
                .any { it.text.toString() == "FORMULA E" }
        )

        val adapter = activity.findViewById<RecyclerView>(R.id.scrollPrincipal).adapter
        assertEquals(6, adapter?.itemCount)
    }

    @Test
    fun tocarChipDeCategoriaAtualizaAsEtapasExibidas() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).create().get()
        val f1 = etapa("F1", "2099-03-01")
        val f2 = etapa("F2", "2099-04-01")
        activity.setCampo("etapasF1Dinamicas", listOf(f1))
        activity.setCampo("etapasF2Dinamicas", listOf(f2))
        activity.setCampo(
            "sessoes",
            listOf(
                sessao("F1", f1, "2099-03-01T14:00:00Z"),
                sessao("F2", f2, "2099-04-01T14:00:00Z")
            )
        )
        activity.setCampo("carregandoCalendarios", false)
        activity.setCampo("carregamentoCalendariosEmAndamento", true)
        activity.chamarMetodo("montarChipsDeCategoria")

        val chips = activity.findViewById<LinearLayout>(R.id.containerChips)
        val chipF1 = (0 until chips.childCount)
            .map { chips.getChildAt(it) }
            .filterIsInstance<TextView>()
            .first { it.text.toString() == "F1" }

        chipF1.performClick()
        shadowOf(Looper.getMainLooper()).idleFor(120, TimeUnit.MILLISECONDS)
        ExecutoresDoApp.executarCalculo {}.get(5, TimeUnit.SECONDS)
        shadowOf(Looper.getMainLooper()).idle()

        val adapter = activity.findViewById<RecyclerView>(R.id.scrollPrincipal).adapter
        assertEquals(3, adapter?.itemCount)
    }

    private fun etapa(categoria: String, data: String) = MainActivity.Etapa(
        categoria = categoria,
        pais = "País",
        circuito = "Circuito $categoria",
        data = data,
        dataInicio = data,
        dataFim = data,
        nomeEvento = "Etapa $categoria"
    )

    private fun sessao(
        categoria: String,
        etapa: MainActivity.Etapa,
        inicio: String
    ) = SessaoParaAviso(
        categoria = categoria,
        local = etapa.circuito,
        nome = "Race",
        inicio = ZonedDateTime.parse(inicio),
        evento = etapa.nomeEvento
    )

    private fun MainActivity.setCampo(nome: String, valor: Any) {
        MainActivity::class.java.getDeclaredField(nome).apply {
            isAccessible = true
            set(this@setCampo, valor)
        }
    }

    private fun MainActivity.chamarMetodo(nome: String) {
        MainActivity::class.java.getDeclaredMethod(nome).apply {
            isAccessible = true
            invoke(this@chamarMetodo)
        }
    }

    private fun MainActivity.chamarMetodo(nome: String, parametro: Class<*>) {
        MainActivity::class.java.getDeclaredMethod(nome, parametro).apply {
            isAccessible = true
            invoke(this@chamarMetodo, false)
        }
    }

    private fun aguardarRenderizacao() {
        shadowOf(Looper.getMainLooper()).idle()
        ExecutoresDoApp.executarCalculo {}.get(5, TimeUnit.SECONDS)
        shadowOf(Looper.getMainLooper()).idle()
    }
}
