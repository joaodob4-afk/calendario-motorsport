package com.motorsport.calendario

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity

class IndyCarCalendarActivity : AppCompatActivity() {

    override fun onCreate(
        savedInstanceState: Bundle?
    ) {
        super.onCreate(savedInstanceState)

        overridePendingTransition(
            R.anim.slide_in_right,
            R.anim.slide_out_left
        )

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {

                override fun handleOnBackPressed() {
                    voltarParaTelaAnterior()
                }
            }
        )

        CarregamentoCalendario.executar(this, { IndyCarCalendarJson.carregar(this) }) { resultado ->
            mostrarCalendario(resultado.getOrElse { emptyList() })
        }
    }

    private fun mostrarCalendario(eventos: List<IndyCarEvent>) {
        val itens = mutableListOf<DetalheListaAdapter.Item>()
        itens += DetalheListaAdapter.Item(
            criar = { criarBotaoVoltar() },
            margemInferiorDp = 10
        )
        itens += DetalheListaAdapter.Item(
            criar = {
                TextView(this).apply {
                    text = getString(
                        R.string.categoria_calendario,
                        "INDYCAR",
                        descreverTemporada(eventos)
                    )
                    textSize = 27f
                    setTextColor(getColor(R.color.texto_principal))
                    setTypeface(null, Typeface.BOLD)
                    gravity = Gravity.CENTER
                    letterSpacing = 0.04f
                    setPadding(0, emPx(10f), 0, emPx(28f))
                }
            }
        )

        if (eventos.isEmpty()) {
            itens += DetalheListaAdapter.Item(
                criar = {
                    TextView(this).apply {
                        text = getString(
                            R.string.calendario_nao_carregado,
                            getString(R.string.nome_indycar)
                        )
                        textSize = 17f
                        setTextColor(getColor(R.color.texto_suave))
                        gravity = Gravity.CENTER
                        setPadding(0, emPx(20f), 0, emPx(20f))
                    }
                }
            )
        }

        eventos.forEach { evento ->
            itens += DetalheListaAdapter.Item(
                criar = { criarEtapa(evento) },
                margemSuperiorDp = 6,
                margemInferiorDp = 6
            )
        }
        itens += DetalheListaAdapter.Item(
            criar = { criarBotaoVoltar() },
            margemSuperiorDp = 24,
            margemInferiorDp = 20
        )

        val adapter = DetalheListaAdapter().apply { substituir(itens) }
        setContentView(ListaDeCalendario.criar(this, adapter))
        aplicarInsetsDasBarras()
        pintarBarrasDoSistema(getColor(R.color.fundo_tela))
    }

    // Ex.: eventos de 2026 a 2027 -> "2026/27".
    private fun descreverTemporada(
        eventos: List<IndyCarEvent>
    ): String {
        val anoInicio = eventos.firstOrNull()?.inicio?.takeLast(4)
        val anoFim = eventos.lastOrNull()?.fim?.takeLast(4)

        if (anoInicio == null || anoFim == null) return ""

        return if (anoInicio == anoFim) {
            anoInicio
        } else {
            "$anoInicio/${anoFim.takeLast(2)}"
        }
    }

    private fun criarBotaoVoltar(): TextView {

        return TextView(this).apply {

            text =
                getString(R.string.voltar_botao)

            textSize = 15f

            setTextColor(
                getColor(R.color.texto_suave)
            )

            setTypeface(
                null,
                Typeface.BOLD
            )

            gravity =
                Gravity.LEFT

            setPadding(0, emPx(8f), 0, emPx(8f))

            isClickable = true
            isFocusable = true

            setOnClickListener {
                voltarParaTelaAnterior()
            }
        }
    }

    private fun voltarParaTelaAnterior() {

        finish()

        overridePendingTransition(
            R.anim.slide_in_left,
            R.anim.slide_out_right
        )
    }

    private fun criarEtapa(evento: IndyCarEvent): TextView {
        val bandeira = obterBandeira(evento.pais)
        val datas = if (evento.inicio == evento.fim) {
            Idioma.data(this, evento.inicio)
        } else {
            "${Idioma.data(this, evento.inicio)} – ${Idioma.data(this, evento.fim)}"
        }
        val localTexto = Idioma.lugar(
            this,
            if (evento.local.isNotBlank()) evento.local else evento.pais
        )

        return TextView(this).apply {
            text =
                "🏎 ${evento.nome}\n\n" +
                "$bandeira $localTexto\n\n" +
                "📅 $datas"
            textSize = 17f
            setTextColor(getColor(R.color.texto_principal))
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(emPx(20f), emPx(20f), emPx(20f), emPx(20f))
            background = getDrawable(R.drawable.card_arredondado)
            isClickable = true
            isFocusable = true
            setOnClickListener { abrirEtapa(evento) }
        }
    }

    private fun obterBandeira(pais: String): String = Bandeiras.emoji(pais, "🏳️")


    private fun abrirEtapa(
        evento: IndyCarEvent
    ) {

        val intent =
            Intent(
                this,
                IndyCarActivity::class.java
            )

        intent.putExtra(
            "ETAPA",
            evento.etapa
        )

        NavegacaoInterna.abrir(this, intent)
    }
}