package com.motorsport.calendario

import android.content.Context
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import androidx.recyclerview.widget.RecyclerView
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class DetalheListaAdapterTest {

    @Test
    fun criaLinhasSomenteQuandoSaoVinculadas() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        var criacoes = 0
        val adapter = DetalheListaAdapter()
        adapter.substituir(
            listOf(
                DetalheListaAdapter.Item(criar = {
                    criacoes++
                    TextView(it)
                })
            )
        )

        assertEquals(0, criacoes)

        val holder = adapter.onCreateViewHolder(FrameLayout(context), 0)
        adapter.onBindViewHolder(holder, 0)

        assertEquals(1, criacoes)
        assertEquals(1, holder.container.childCount)
    }

    @Test
    fun substituirNotificaAtualizacaoCompletaMesmoComMesmasChaves() {
        val adapter = DetalheListaAdapter()
        var alteracoes = 0
        adapter.registerAdapterDataObserver(object : RecyclerView.AdapterDataObserver() {
            override fun onChanged() {
                alteracoes++
            }
        })

        adapter.substituir(
            listOf(
                DetalheListaAdapter.Item(
                    criar = { TextView(it) },
                    chave = "etapa-1",
                    conteudo = "horario antigo"
                )
            )
        )
        adapter.substituir(
            listOf(
                DetalheListaAdapter.Item(
                    criar = { TextView(it) },
                    chave = "etapa-1",
                    conteudo = "horario atualizado"
                )
            )
        )

        assertEquals(2, alteracoes)
        assertEquals(1, adapter.itemCount)
    }

    @Test
    fun atualizadorEhAplicadoEmUmaViewNovaAoVincularItem() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        var criacoes = 0
        val adapter = DetalheListaAdapter()
        adapter.substituir(
            listOf(
                DetalheListaAdapter.Item(
                    criar = {
                        criacoes++
                        TextView(it)
                    },
                    atualizar = { (it as TextView).text = "Corrida · 15:30" }
                )
            )
        )

        val holder = adapter.onCreateViewHolder(FrameLayout(context), 0)
        adapter.onBindViewHolder(holder, 0)

        assertEquals(1, criacoes)
        assertEquals("Corrida · 15:30", (holder.container.getChildAt(0) as TextView).text.toString())
    }
}
