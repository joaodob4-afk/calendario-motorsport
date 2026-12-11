package com.motorsport.calendario

import android.content.Context
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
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
    fun atualizaQuantidadeDeItensSemInflarAsLinhas() {
        val adapter = DetalheListaAdapter()
        adapter.substituir(
            listOf(
                DetalheListaAdapter.Item(criar = { TextView(it) }),
                DetalheListaAdapter.Item(criar = { TextView(it) })
            )
        )

        assertEquals(2, adapter.itemCount)
    }

    @Test
    fun reutilizaViewEAtualizaConteudoAoVincularOutroItem() {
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
                    chave = "primeiro",
                    conteudo = "A",
                    atualizar = { (it as TextView).text = "A" }
                ),
                DetalheListaAdapter.Item(
                    criar = {
                        criacoes++
                        TextView(it)
                    },
                    chave = "segundo",
                    conteudo = "B",
                    atualizar = { (it as TextView).text = "B" }
                )
            )
        )

        val holder = adapter.onCreateViewHolder(FrameLayout(context), 1)
        adapter.onBindViewHolder(holder, 0)
        assertEquals("A", (holder.container.getChildAt(0) as TextView).text.toString())

        adapter.onBindViewHolder(holder, 1)
        assertEquals("B", (holder.container.getChildAt(0) as TextView).text.toString())
        assertEquals(1, criacoes)
    }
}
