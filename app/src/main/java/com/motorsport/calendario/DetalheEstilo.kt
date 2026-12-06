package com.motorsport.calendario

import android.app.Activity
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Date

/**
 * Visual das telas de detalhe de corrida (F1, F2, F3, IndyCar, Fórmula E, Moto e WEC), igual
 * ao da tela inicial: fundo cinza-escuro, cartões neutros e a cor da categoria como destaque.
 *
 * Cada tela cria um [DetalheEstilo] com o nome da categoria e usa as cores e os blocos daqui,
 * então um ajuste de visual feito neste arquivo vale para todas elas.
 */
internal class DetalheEstilo(private val tela: Activity, val categoria: String) {

    val fundo: Int = tela.getColor(R.color.fundo_tela)
    val superficie: Int = tela.getColor(R.color.superficie)
    val borda: Int = tela.getColor(R.color.borda_suave)
    val textoSuave: Int = tela.getColor(R.color.texto_suave)
    val textoPrincipal: Int = tela.getColor(R.color.texto_principal)

    /** Cor da categoria; categorias fora da lista usam o verde padrão. */
    val cor: Int = Categorias.info(categoria)?.let { Color.parseColor(it.cor) }
        ?: tela.getColor(R.color.acento)

    /**
     * Cor da categoria para texto, linhas e detalhes sobre o fundo da tela. No tema claro as cores
     * vivas (amarelo, verde-água, cinza-claro) sumiriam sobre o fundo claro, então escurecem; no
     * escuro continuam como são. Fundos preenchidos com texto escuro por cima usam [cor].
     */
    val corDeDestaque: Int = run {
        val noturno = (tela.resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        if (noturno) {
            cor
        } else {
            val hsl = FloatArray(3)
            ColorUtils.colorToHSL(cor, hsl)
            hsl[2] = minOf(hsl[2], 0.38f)
            ColorUtils.HSLToColor(hsl)
        }
    }

    /** Fundo do cartão da corrida principal: a superfície com um tom da cor da categoria. */
    val fundoCorrida: Int = ColorUtils.blendARGB(superficie, cor, 0.20f)

    private fun dp(valor: Float): Int = (valor * tela.resources.displayMetrics.density).toInt()

    /**
     * Barra do topo: seta de voltar e o nome da categoria. Ela só ocupa a largura toda e encosta
     * no topo se a tela que a contém não tiver recuo (ver o padding da raiz nas telas de detalhe).
     */
    fun cabecalho(titulo: String, descricaoVoltar: String, aoVoltar: () -> Unit): View {
        val linha = LinearLayout(tela).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(tela.getColor(R.color.azul_marinho))
            setPadding(dp(14f), dp(8f), dp(14f), dp(8f))
        }

        // Botão redondo (40dp visíveis numa área de toque de 48dp), igual ao da tela inicial.
        val voltar = ImageView(tela).apply {
            setImageResource(R.drawable.ic_seta_voltar)
            background = tela.getDrawable(R.drawable.bg_botao_icone)
            contentDescription = descricaoVoltar
            setPadding(dp(12f), dp(12f), dp(12f), dp(12f))
            isClickable = true
            isFocusable = true
            setOnClickListener { aoVoltar() }
            comEfeitoDeToque(escala = 0.9f)
        }
        linha.addView(voltar, LinearLayout.LayoutParams(dp(48f), dp(48f)))

        val texto = TextView(tela).apply {
            text = titulo
            textSize = 18f
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
            letterSpacing = 0.06f
        }
        linha.addView(
            texto,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                .apply { marginStart = dp(8f) }
        )

        return linha
    }

    /**
     * Cartão de destaque do topo da página: selo e letreiro da categoria, nome da corrida,
     * circuito, bandeira e local, período e contagem regressiva.
     * [circuito] pode ser vazio; [bandeiraRes] 0 esconde a bandeira.
     */
    fun heroi(
        eyebrow: String,
        nome: String,
        circuito: String,
        bandeiraRes: Int,
        local: String,
        periodo: String,
        contador: String
    ): View {
        val card = LayoutInflater.from(tela).inflate(R.layout.item_detalhe_cabecalho, null, false)

        card.isClickable = false
        card.isFocusable = false
        card.minimumHeight = 0
        card.setPadding(dp(16f), dp(16f), dp(16f), dp(14f))

        val raio = dp(20f).toFloat()

        card.background = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(ColorUtils.blendARGB(superficie, cor, 0.22f), fundo)
        ).apply {
            cornerRadius = raio
            setStroke(dp(1f).coerceAtLeast(1), borda)
        }
        card.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, raio)
            }
        }
        card.clipToOutline = true

        val rotulo = Categorias.rotuloDoSelo(categoria)

        card.findViewById<TextView>(R.id.destaqueBadge).apply {
            text = rotulo
            setTextColor(Color.parseColor("#0B0D0F"))
            background = GradientDrawable().apply {
                setColor(cor)
                cornerRadius = dp(9f).toFloat()
            }
        }

        card.findViewById<TextView>(R.id.destaqueTitulo).text = eyebrow

        card.findViewById<TextView>(R.id.destaqueNome).apply {
            text = nome
            // Nomes longos (ex.: IndyCar) usam letra menor e podem ocupar mais linhas.
            textSize = if (nome.length > 26) 19f else 21f
            maxLines = 3
        }

        card.findViewById<TextView>(R.id.destaqueCircuito).apply {
            if (circuito.isNotBlank()) {
                text = circuito
                visibility = View.VISIBLE
            }
        }

        val bandeira = card.findViewById<ImageView>(R.id.destaqueBandeira)
        if (bandeiraRes != 0) {
            bandeira.setImageResource(bandeiraRes)
            bandeira.visibility = View.VISIBLE
            val r = dp(4f).toFloat()
            bandeira.outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, r)
                }
            }
            bandeira.clipToOutline = true
            bandeira.foreground = tela.getDrawable(R.drawable.borda_bandeira)
        }

        card.findViewById<TextView>(R.id.destaqueLocal).text = local
        card.findViewById<TextView>(R.id.destaqueData).apply {
            text = periodo
            // Letra menor e até duas linhas: a data nunca fica escondida pelo selo da contagem.
            textSize = 13f
            letterSpacing = 0.01f
        }

        card.findViewById<TextView>(R.id.destaqueStatus).apply {
            text = contador
            setTextColor(Color.parseColor("#0B0D0F"))
            background = GradientDrawable().apply {
                setColor(cor)
                cornerRadius = dp(10f).toFloat()
            }
        }

        card.contentDescription = "$categoria, $nome, $local, $periodo, $contador"

        return card
    }

    /**
     * Cabeçalho de um dia da programação, compartilhado por todas as categorias.
     * O texto (dia da semana ou data completa) continua sendo definido pela categoria.
     */
    fun grupoDia(destino: LinearLayout, titulo: String) {
        val linha = LinearLayout(tela).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(11f), dp(7f), dp(12f), dp(7f))
            background = GradientDrawable().apply {
                cornerRadius = dp(10f).toFloat()
                setColor(ColorUtils.blendARGB(superficie, cor, 0.09f))
            }
        }

        linha.addView(
            View(tela).apply {
                background = GradientDrawable().apply {
                    cornerRadius = dp(2f).toFloat()
                    setColor(corDeDestaque)
                }
            },
            LinearLayout.LayoutParams(dp(3f), dp(18f)).apply {
                marginEnd = dp(10f)
            }
        )

        linha.addView(
            TextView(tela).apply {
                text = titulo
                textSize = 13f
                setTextColor(textoPrincipal)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                maxLines = 1
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )

        destino.addView(
            linha,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(10f)
                bottomMargin = dp(8f)
            }
        )
    }

    /**
     * Cartão de sessão padronizado. A categoria continua responsável por traduzir
     * o nome, formatar o horário e decidir qual sessão recebe destaque.
     */
    fun sessao(
        destino: LinearLayout,
        nome: String,
        horario: String,
        destaque: Boolean,
        provisorio: Boolean = false,
        selecionadaAviso: Boolean = false
    ): View {
        val preenchimento = when {
            selecionadaAviso -> ColorUtils.blendARGB(superficie, cor, 0.24f)
            destaque -> fundoCorrida
            else -> superficie
        }
        val corMarcador = if (selecionadaAviso || destaque) corDeDestaque else borda

        val linha = LinearLayout(tela).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(62f)
            setPadding(dp(12f), dp(11f), dp(12f), dp(11f))
            background = GradientDrawable().apply {
                cornerRadius = dp(14f).toFloat()
                setColor(preenchimento)
                setStroke(
                    dp(if (selecionadaAviso) 2f else if (destaque) 1.5f else 1f).coerceAtLeast(1),
                    if (selecionadaAviso || destaque) corDeDestaque else borda
                )
            }
        }

        linha.addView(
            View(tela).apply {
                background = GradientDrawable().apply {
                    cornerRadius = dp(2f).toFloat()
                    setColor(corMarcador)
                }
            },
            LinearLayout.LayoutParams(dp(3f), dp(34f)).apply {
                marginEnd = dp(11f)
            }
        )

        val colunaNome = LinearLayout(tela).apply {
            orientation = LinearLayout.VERTICAL
        }
        colunaNome.addView(
            TextView(tela).apply {
                text = nome
                textSize = 14f
                setTextColor(textoPrincipal)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
        )
        if (provisorio) {
            colunaNome.addView(
                TextView(tela).apply {
                    text = tela.getString(R.string.horario_provisorio)
                    textSize = 11f
                    setTextColor(textoSuave)
                    typeface = Typeface.create("sans-serif", Typeface.NORMAL)
                    maxLines = 1
                }
            )
        }
        linha.addView(
            colunaNome,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )

        val fundoHorario = when {
            selecionadaAviso || destaque -> ColorUtils.blendARGB(superficie, cor, 0.20f)
            else -> ColorUtils.blendARGB(superficie, cor, 0.08f)
        }
        linha.addView(
            TextView(tela).apply {
                text = horario
                textSize = 14f
                setTextColor(if (destaque || selecionadaAviso) corDeDestaque else textoPrincipal)
                typeface = Typeface.create("sans-serif", Typeface.BOLD)
                gravity = Gravity.CENTER
                maxLines = 2
                setPadding(dp(10f), dp(7f), dp(10f), dp(7f))
                background = GradientDrawable().apply {
                    cornerRadius = dp(10f).toFloat()
                    setColor(fundoHorario)
                }
            },
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(10f) }
        )

        destino.addView(
            linha,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8f) }
        )
        return linha
    }

    /** Cria um cabeçalho de dia para uso em uma lista virtualizada. */
    fun criarGrupoDia(titulo: String): View {
        val temporario = LinearLayout(tela)
        grupoDia(temporario, titulo)
        return temporario.getChildAt(0).also(temporario::removeView)
    }

    /** Cria um card de sessão sem anexá-lo a uma coluna previamente montada. */
    fun criarSessao(
        nome: String,
        horario: String,
        destaque: Boolean,
        provisorio: Boolean = false,
        selecionadaAviso: Boolean = false
    ): View {
        val temporario = LinearLayout(tela)
        return sessao(temporario, nome, horario, destaque, provisorio, selecionadaAviso)
            .also(temporario::removeView)
    }

    /** Texto do selo do cartão: HOJE, AMANHÃ, "N DIAS", EM ANDAMENTO ou FINALIZADA. */
    fun contador(inicio: LocalDate?, fim: LocalDate?): String {
        if (inicio == null) return tela.getString(R.string.status_agendada)

        val hoje = LocalDate.now()
        if ((fim ?: inicio).isBefore(hoje)) return tela.getString(R.string.status_finalizada)

        return if (inicio.isBefore(hoje)) {
            tela.getString(R.string.status_em_andamento)
        } else {
            TextoDeContagem.de(tela, inicio, hoje)
        }
    }

    /** Mesmo que [contador], para telas que guardam as datas como [Date]. */
    fun contador(inicio: Date?, fim: Date?): String {
        val zona = ZoneId.systemDefault()
        return contador(
            inicio?.toInstant()?.atZone(zona)?.toLocalDate(),
            fim?.toInstant()?.atZone(zona)?.toLocalDate()
        )
    }
}
