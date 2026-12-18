package com.motorsport.calendario

import android.content.Intent
import java.io.File
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class F1CalendarActivity : AppCompatActivity() {

    private var geracaoCarregamento = 0
    private var temporadaExibida = java.time.LocalDate.now().year
    private val adapterCalendario = DetalheListaAdapter()

    override fun onCreate(savedInstanceState: Bundle?) {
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

        setContentView(ListaDeCalendario.criar(this, adapterCalendario))
        aplicarInsetsDasBarras()
        pintarBarrasDoSistema(getColor(R.color.fundo_tela))

        mostrarCarregando()
        carregarCalendario()

        // Primeiro mostra o cache disponível. Quando a atualização terminar, recarrega
        // a lista para refletir os horários detalhados recém-gravados.
        GerenciadorAtualizacaoCalendarios.atualizar(this, CategoriaId.F1) { resultado ->
            if (resultado == ResultadoAtualizacaoCalendario.ATUALIZADO &&
                !isFinishing && !isDestroyed
            ) {
                mostrarCarregando()
                carregarCalendario()
            }
        }
    }

    private fun criarTitulo(): TextView =
        TextView(this).apply {
            text = getString(R.string.f1_calendario_titulo, temporadaExibida)
            textSize = 27f
            setTextColor(getColor(R.color.texto_principal))
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            letterSpacing = 0.04f
            setPadding(0, emPx(10f), 0, emPx(28f))
        }

    private fun mostrarCarregando(mensagem: String = getString(R.string.f1_carregando_calendario)) {
        adapterCalendario.substituir(
            listOf(
                DetalheListaAdapter.Item(
                    criar = { criarBotaoVoltar() },
                    margemInferiorDp = 10
                ),
                DetalheListaAdapter.Item(criar = { criarTitulo() }),
                DetalheListaAdapter.Item(
                    criar = {
                        TextView(this).apply {
                            text = mensagem
                            textSize = 17f
                            setTextColor(getColor(R.color.texto_suave))
                            gravity = Gravity.CENTER
                            setPadding(0, emPx(20f), 0, emPx(20f))
                        }
                    }
                )
            )
        )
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

    private fun carregarCalendario() {
        val geracao = ++geracaoCarregamento
        ExecutoresDoApp.io.execute {
            try {
                val corridas = buscarCorridasF1()
                runOnUiThread {
                    if (isFinishing || isDestroyed || geracao != geracaoCarregamento) {
                        return@runOnUiThread
                    }
                    mostrarCorridas(corridas)
                }
            } catch (e: Exception) {
                runOnUiThread {
                    if (isFinishing || isDestroyed || geracao != geracaoCarregamento) {
                        return@runOnUiThread
                    }
                    mostrarErro(
                        getString(R.string.f1_erro_calendario, e.javaClass.simpleName)
                    )
                }
            }
        }
    }

    private fun mostrarCorridas(corridas: JSONArray) {
        val itens = mutableListOf<DetalheListaAdapter.Item>()
        itens += DetalheListaAdapter.Item(
            criar = { criarBotaoVoltar() },
            margemInferiorDp = 10
        )
        itens += DetalheListaAdapter.Item(criar = { criarTitulo() })

        for (indice in 0 until corridas.length()) {
            val corrida = corridas.getJSONObject(indice)
            itens += DetalheListaAdapter.Item(
                criar = { criarEtapa(corrida) },
                margemSuperiorDp = 6,
                margemInferiorDp = 6
            )
        }
        itens += itemRodape()
        adapterCalendario.substituir(itens)
    }

    private fun mostrarErro(mensagem: String) {
        adapterCalendario.substituir(
            listOf(
                DetalheListaAdapter.Item(
                    criar = { criarBotaoVoltar() },
                    margemInferiorDp = 10
                ),
                DetalheListaAdapter.Item(criar = { criarTitulo() }),
                DetalheListaAdapter.Item(
                    criar = {
                        TextView(this).apply {
                            text = mensagem
                            textSize = 17f
                            setTextColor(getColor(R.color.texto_suave))
                            gravity = Gravity.CENTER
                            setPadding(0, emPx(20f), 0, emPx(20f))
                        }
                    }
                ),
                itemRodape()
            )
        )
    }

    private fun itemRodape() = DetalheListaAdapter.Item(
        criar = { criarBotaoVoltar() },
        margemSuperiorDp = 24,
        margemInferiorDp = 20
    )

    private fun criarEtapa(race: JSONObject): TextView {
        val nome = race.optString(
            "raceName",
            getString(R.string.grande_premio_nome)
        )
        val circuito = race.optJSONObject("Circuit")
            ?.optString("circuitName", getString(R.string.circuito_nao_informado))
            ?: getString(R.string.circuito_nao_informado)
        val localizacao = race.optJSONObject("Circuit")?.optJSONObject("Location")
        val cidade = localizacao?.optString("locality", "").orEmpty()
        val pais = localizacao?.optString("country", "").orEmpty()
        val bandeira = obterBandeira(pais)
        val data = race.optString("date", "")
        val hora = race.optString("time", "")
        val dataHoraBrasil = converterParaBrasilia(data, hora)

        return TextView(this).apply {
            text =
                "🏁 $nome\n\n" +
                "📍 $circuito\n" +
                "$bandeira $cidade • $pais\n\n" +
                "📅 $dataHoraBrasil"
            textSize = 17f
            setTextColor(getColor(R.color.texto_principal))
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(emPx(20f), emPx(20f), emPx(20f), emPx(20f))
            background = getDrawable(R.drawable.card_arredondado)
            isClickable = true
            isFocusable = true
            setOnClickListener { abrirEtapa(race) }
        }
    }

    private fun converterParaBrasilia(
        data: String,
        hora: String
    ): String {

        return try {

            val horarioUtc =
                OffsetDateTime.parse(
                    "${data}T$hora"
                )

            val brasilia =
                ZoneId.systemDefault()

            val horarioBrasil =
                horarioUtc.atZoneSameInstant(
                    brasilia
                )

            val formato =
                DateTimeFormatter.ofPattern(getString(R.string.formato_data_hora), Idioma.locale(this))

            horarioBrasil.format(
                formato
            )

        } catch (e: Exception) {
registrarDescarte("F1CalendarActivity.converterParaBrasilia", e)

            if (data.isNotEmpty()) {

                try {

                    val dataFormatada =
                        java.time.LocalDate
                            .parse(data)
                            .format(
                                DateTimeFormatter.ofPattern(getString(R.string.formato_data), Idioma.locale(this))
                            )

                    dataFormatada

                } catch (e: Exception) {
registrarDescarte("F1CalendarActivity.converterParaBrasilia", e)

                    data
                }

            } else {

                getString(R.string.data_nao_informada)
            }
        }
    }

    private fun obterBandeira(pais: String): String = Bandeiras.emoji(pais, "🏳️")


    private fun abrirEtapa(
        race: JSONObject
    ) {

        val intent =
            Intent(
                this,
                F1Activity::class.java
            )

        intent.putExtra(
            "RACE",
            race.toString()
        )

        NavegacaoInterna.abrir(this, intent)
    }

    private fun buscarCorridasF1(): JSONArray {
        // Garante que o asset esteja semeado e aproveita o cache completo, inclusive offline.
        F1CalendarApi.carregarCache(this)
        val arquivoCache = File(filesDir, "f1_races_cache.json")
        if (arquivoCache.isFile) {
            try {
                val jsonCache = JSONObject(
                    arquivoCache.readText(Charsets.UTF_8)
                )
                val tabela = jsonCache.getJSONObject("MRData").getJSONObject("RaceTable")
                temporadaExibida = tabela.optString("season", "").toIntOrNull()
                    ?: java.time.LocalDate.now().year
                val corridasCache = tabela.getJSONArray("Races")

                if (corridasCache.length() > 0) {
                    return corridasCache
                }
            } catch (e: Exception) {
                registrarFalha("F1CalendarActivity.buscarCorridasF1", e)
                // Cache ausente/corrompido: tenta a rede abaixo.
            }
        }

        var connection: HttpURLConnection? = null
        try {
            val url = URL(
                "https://api.jolpi.ca/ergast/f1/$temporadaExibida/races/?limit=100"
            )
            connection = url.openConnection() as HttpURLConnection
            connection.requestMethod = "GET"
            connection.connectTimeout = 10000
            connection.readTimeout = 10000
            connection.setRequestProperty(
                "User-Agent",
                "CalendarioMotorsport/1.0"
            )
            connection.setRequestProperty("Accept", "application/json")

            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                throw java.io.IOException(
                    "Resposta HTTP ${connection.responseCode}"
                )
            }

            val resposta = connection.inputStream
                .bufferedReader(Charsets.UTF_8)
                .use { it.readText() }

            val tabela = JSONObject(resposta).getJSONObject("MRData").getJSONObject("RaceTable")
            val temporadaResposta = tabela.optString("season", "").toIntOrNull()
            if (temporadaResposta != null && temporadaResposta != temporadaExibida) {
                throw java.io.IOException("A API retornou outra temporada")
            }
            val corridas = tabela.getJSONArray("Races")

            if (corridas.length() == 0) {
                throw java.io.IOException("Calendário recebido não contém etapas")
            }

            // A atualização em segundo plano da F1CalendarApi busca a programação
            // detalhada; não substituímos esse cache com a resposta básica desta tela.

            return corridas
        } catch (e: Exception) {
            registrarFalha("F1CalendarActivity.buscarCorridasF1", e)
            // Sem cache nem rede, não inventa um calendário desatualizado.
            return JSONArray()
        } finally {
            connection?.disconnect()
        }
    }

}