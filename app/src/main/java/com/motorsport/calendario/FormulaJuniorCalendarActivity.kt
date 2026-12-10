package com.motorsport.calendario

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity

/**
 * Lista de etapas do calendário de F2 ou F3 (mesmo layout e mesma lógica).
 * F2CalendarActivity e F3CalendarActivity só informam título, fonte dos dados e tela de detalhes.
 */
abstract class FormulaJuniorCalendarActivity : AppCompatActivity() {

    protected abstract val tituloRes: Int
    protected abstract val calendario: CalendarioFormulaJunior
    protected abstract val telaDeDetalhes: Class<out AppCompatActivity>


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

        CarregamentoCalendario.executar(this, { calendario.carregar(this) }) { resultado ->
            mostrarCalendario(resultado.getOrElse { emptyList() })
        }
    }

    private fun mostrarCalendario(eventos: List<FormulaJuniorEvent>)

        val layout =
            LinearLayout(this).apply {

                orientation =
                    LinearLayout.VERTICAL

                setPadding(emPx(20f), emPx(20f), emPx(20f), emPx(20f))

                setBackgroundColor(
                    getColor(R.color.fundo_tela)
                )
            }

        // ==========================
        // VOLTAR - TOPO ESQUERDO
        // ==========================

        val voltarTopo =
            criarBotaoVoltar()

        val parametrosTopo =
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )

        parametrosTopo.gravity =
            Gravity.LEFT

        parametrosTopo.setMargins(0, 0, 0, emPx(10f))

        layout.addView(
            voltarTopo,
            parametrosTopo
        )

        val titulo =
            TextView(this).apply {

                text =
                    getString(R.string.categoria_calendario, getString(tituloRes), eventos.firstOrNull()?.inicio?.takeLast(4) ?: java.time.LocalDate.now().year)

                textSize = 27f

                setTextColor(
                    getColor(R.color.texto_principal)
                )

                setTypeface(
                    null,
                    Typeface.BOLD
                )

                gravity =
                    Gravity.CENTER

                letterSpacing = 0.04f

                setPadding(0, emPx(10f), 0, emPx(28f))
            }

        layout.addView(
            titulo
        )

        for (
            evento in eventos
        ) {

            adicionarEtapa(
                layout,
                evento
            )
        }

        // ==========================
        // VOLTAR - FUNDO ESQUERDO
        // ==========================

        val voltarFundo =
            criarBotaoVoltar()

        val parametrosFundo =
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )

        parametrosFundo.gravity =
            Gravity.LEFT

        parametrosFundo.setMargins(0, emPx(24f), 0, emPx(20f))

        layout.addView(
            voltarFundo,
            parametrosFundo
        )

        val scroll =
            ScrollView(this).apply {
                addView(layout)
            }

        setContentView(
            scroll
        )
        aplicarInsetsDasBarras()
        pintarBarrasDoSistema(getColor(R.color.fundo_tela))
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

    private fun adicionarEtapa(
        layout: LinearLayout,
        evento: FormulaJuniorEvent
    ) {

        val bandeira =
            obterBandeira(
                evento.pais
            )

        val card =
            TextView(this).apply {

                text =
                    "🏁 ${getString(R.string.etapa)} ${evento.etapa}\n\n" +
                    Idioma.lugar(context, evento.circuito) + "\n" +
                    "$bandeira ${Idioma.lugar(context, evento.pais)}\n\n" +
                    "📅 ${Idioma.data(context, evento.inicio)} — ${Idioma.data(context, evento.fim)}"

                textSize = 17f

                setTextColor(
                    getColor(R.color.texto_principal)
                )

                setTypeface(
                    null,
                    Typeface.BOLD
                )

                gravity =
                    Gravity.CENTER

                setPadding(emPx(20f), emPx(20f), emPx(20f), emPx(20f))

                background =
                    getDrawable(
                        R.drawable.card_arredondado
                    )

                isClickable = true
                isFocusable = true

                setOnClickListener {

                    abrirEtapa(
                        evento
                    )
                }
            }

        val parametros =
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )

        parametros.setMargins(0, emPx(6f), 0, emPx(6f))

        layout.addView(
            card,
            parametros
        )
    }

    private fun obterBandeira(pais: String): String = Bandeiras.emoji(pais, "🌐")


    private fun abrirEtapa(
        evento: FormulaJuniorEvent
    ) {

        val intent =
            Intent(
                this,
                telaDeDetalhes
            )

        intent.putExtra(
            "ETAPA",
            evento.etapa
        )

        NavegacaoInterna.abrir(this, intent)
    }
}