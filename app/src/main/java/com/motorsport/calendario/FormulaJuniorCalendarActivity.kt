package com.motorsport.calendario

import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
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

        carregarCalendario()

        // A lista também precisa buscar a temporada mais recente. Sem isso, uma instalação
        // com o JSON antigo do APK continua mostrando a temporada anterior até abrir detalhes.
        val categoriaId = Categorias.id(calendario.categoria)
        if (categoriaId != null) {
            GerenciadorAtualizacaoCalendarios.atualizar(this, categoriaId) { resultado ->
                if (resultado == ResultadoAtualizacaoCalendario.ATUALIZADO &&
                    !isFinishing && !isDestroyed
                ) {
                    carregarCalendario()
                }
            }
        }
    }

    private fun carregarCalendario() {
        CarregamentoCalendario.executar(this, { calendario.carregar(this) }) { resultado ->
            if (!isFinishing && !isDestroyed) {
                mostrarCalendario(resultado.getOrElse { emptyList() })
            }
        }
    }

    private fun mostrarCalendario(eventos: List<FormulaJuniorEvent>) {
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
                        getString(tituloRes),
                        eventos.firstOrNull()?.inicio?.takeLast(4)
                            ?: java.time.LocalDate.now().year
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

    private fun criarEtapa(evento: FormulaJuniorEvent): TextView {
        val bandeira = obterBandeira(evento.pais)
        return TextView(this).apply {
            text =
                "🏁 ${getString(R.string.etapa)} ${evento.etapa}\n\n" +
                Idioma.lugar(context, evento.circuito) + "\n" +
                "$bandeira ${Idioma.lugar(context, evento.pais)}\n\n" +
                "📅 ${Idioma.data(context, evento.inicio)} — ${Idioma.data(context, evento.fim)}"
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