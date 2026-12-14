package com.motorsport.calendario

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.time.OffsetDateTime
import java.security.MessageDigest

/**
 * Junta as sessões com horário confirmado de todas as categorias, usando os mesmos dados
 * que as telas usam (cache baixado ou JSON do APK). Não acessa a internet.
 */
internal object ColetorDeSessoes {

    // Mesmo arquivo gravado por F1CalendarApi.
    private const val ARQUIVO_CACHE_F1 = "f1_races_cache.json"

    private val camposF1 = listOf(
        "FirstPractice" to "Treino Livre 1",
        "SecondPractice" to "Treino Livre 2",
        "ThirdPractice" to "Treino Livre 3",
        "SprintQualifying" to "Classificação Sprint",
        "SprintShootout" to "Classificação Sprint",
        "Sprint" to "Corrida Sprint",
        "Qualifying" to "Classificação"
    )

    internal data class ResultadoColeta(
        val sessoes: List<SessaoParaAviso>,
        val houveFalha: Boolean,
        val categoriasComFalha: Set<String> = emptySet()
    )

    // O coletor também é chamado pelo agendador. Evita reler todos os JSONs quando
    // nenhuma fonte mudou desde a última coleta concluída.
    private val travaCache = Any()

    @Volatile
    private var assinaturaCache: String? = null

    @Volatile
    private var resultadoCacheado: ResultadoColeta? = null

    fun coletar(context: Context): List<SessaoParaAviso> =
        coletarComResultado(context).sessoes

    /**
     * Informa falhas de leitura além das sessões coletadas. O agendador usa esse estado para
     * não apagar uma fila válida quando um calendário temporariamente não puder ser lido.
     */
    fun coletarComResultado(context: Context): ResultadoColeta = synchronized(travaCache) {
        val app = context.applicationContext
        val assinaturaAntes = assinaturaDosCaches(app)
        val anterior = resultadoCacheado
        if (anterior != null && assinaturaAntes == assinaturaCache) return@synchronized anterior

        val resultado = coletarSemCache(app)
        val assinaturaDepois = assinaturaDosCaches(app)

        // Uma gravação durante a leitura invalida a tentativa de cache. Falhas também não
        // são memorizadas: a próxima chamada tenta novamente e preserva as categorias válidas.
        if (!resultado.houveFalha && assinaturaAntes == assinaturaDepois) {
            resultadoCacheado = resultado
            assinaturaCache = assinaturaDepois
        } else {
            resultadoCacheado = null
            assinaturaCache = null
        }
        resultado
    }

    internal fun assinaturaDosCaches(context: Context): String =
        context.filesDir.listFiles()
            .orEmpty()
            .filter { it.isFile && it.name.endsWith("_cache.json") }
            .sortedBy { it.name }
            .joinToString("|") { arquivo ->
                val hash = MessageDigest.getInstance("SHA-256").digest(arquivo.readBytes())
                    .joinToString("") { byte -> "%02x".format(byte) }
                arquivo.name + ":" + arquivo.length() + ":" + hash
            }

    private fun coletarSemCache(context: Context): ResultadoColeta {
        val categoriasComFalha = mutableSetOf<String>()
        fun seguro(
            origem: String,
            categorias: Set<String>,
            fonteDisponivel: () -> Boolean = { true },
            bloco: () -> List<SessaoParaAviso>
        ) = protegido(origem, {
            if (!fonteDisponivel()) {
                throw java.io.IOException("Nenhum calendário válido disponível para $origem")
            }
            bloco()
        }) { categoriasComFalha.addAll(categorias) }

        val sessoes =
            seguro("F1", setOf("F1")) { sessoesDaF1(context) } +
            seguro("F2", setOf("F2"), fonteDisponivel = { F2CalendarJson.fonteDisponivel(context) }) {
                F2CalendarJson.carregar(context).flatMap { evento ->
                    evento.sessoes.mapNotNull {
                        sessao("F2", evento.circuito, it.nome, it.data, it.horario, NomesDeEventos.nome("F2", evento.circuito))
                    }
                }
            } +
            seguro("F3", setOf("F3"), fonteDisponivel = { F3CalendarJson.fonteDisponivel(context) }) {
                F3CalendarJson.carregar(context).flatMap { evento ->
                    evento.sessoes.mapNotNull {
                        sessao("F3", evento.circuito, it.nome, it.data, it.horario, NomesDeEventos.nome("F3", evento.circuito))
                    }
                }
            } +
            seguro("F1 Academy", setOf("F1 Academy"), fonteDisponivel = { F1AcademyCalendarJson.fonteDisponivel(context) }) {
                F1AcademyCalendarJson.carregar(context).flatMap { evento ->
                    evento.sessoes.mapNotNull {
                        sessao("F1 Academy", evento.circuito, it.nome, it.data, it.horario, NomesDeEventos.nome("F1 Academy", evento.circuito))
                    }
                }
            } +
            seguro("IndyCar", setOf("IndyCar"), fonteDisponivel = { IndyCarCalendarJson.fonteDisponivel(context) }) {
                IndyCarCalendarJson.carregar(context).flatMap { evento ->
                    evento.sessoes.mapNotNull {
                        sessao("IndyCar", evento.circuito, it.nome, it.data, it.horario, evento.nome)
                    }
                }
            } +
            seguro("FormulaE", setOf("Formula E"), fonteDisponivel = { FormulaECalendarJson.fonteDisponivel(context) }) {
                FormulaECalendarJson.carregar(context).flatMap { evento ->
                    evento.sessoes.mapNotNull {
                        sessao("Formula E", evento.circuito, it.nome, it.data, it.horario, NomesDeEventos.nome("Formula E", evento.circuito))
                    }
                }
            } +
            seguro("NASCAR Cup", setOf("NASCAR Cup Series"), fonteDisponivel = { NascarCupCalendarJson.fonteDisponivel(context) }) {
                NascarCupCalendarJson.carregar(context).flatMap { evento ->
                    evento.sessoes.mapNotNull {
                        sessao("NASCAR Cup Series", evento.circuito, it.nome, it.data, it.horario, evento.nomeEvento.ifBlank { evento.circuito })
                    }
                }
            } +
            seguro("NASCAR O'Reilly", setOf("NASCAR O'Reilly Auto Parts Series"), fonteDisponivel = { NascarXfinityCalendarJson.fonteDisponivel(context) }) {
                NascarXfinityCalendarJson.carregar(context).flatMap { evento ->
                    evento.sessoes.mapNotNull {
                        sessao("NASCAR O'Reilly Auto Parts Series", evento.circuito, it.nome, it.data, it.horario, evento.nomeEvento.ifBlank { evento.circuito })
                    }
                }
            } +
            seguro("NASCAR Truck", setOf("NASCAR Craftsman Truck Series"), fonteDisponivel = { NascarTruckCalendarJson.fonteDisponivel(context) }) {
                NascarTruckCalendarJson.carregar(context).flatMap { evento ->
                    evento.sessoes.mapNotNull {
                        sessao("NASCAR Craftsman Truck Series", evento.circuito, it.nome, it.data, it.horario, evento.nomeEvento.ifBlank { evento.circuito })
                    }
                }
            } +
            ClasseMoto.values().flatMap { classe ->
                seguro("Moto ${classe.rotulo}", setOf(classe.rotulo), fonteDisponivel = { MotoCalendarJson.fonteDisponivel(context, classe) }) {
                    MotoCalendarJson.carregar(context, classe).flatMap { evento ->
                        evento.sessoes.mapNotNull {
                            sessao(
                                classe.rotulo,
                                evento.circuito,
                                it.nome,
                                it.data,
                                it.horario,
                                evento.nome.ifBlank {
                                    NomesDeEventos.nome(classe.rotulo, evento.circuito).orEmpty()
                                }
                            )
                        }
                    }
                }
            }

        return ResultadoColeta(
            sessoes,
            categoriasComFalha.isNotEmpty(),
            categoriasComFalha
        )
    }

    private fun sessao(
        categoria: String,
        local: String,
        nome: String,
        data: String,
        horario: String,
        evento: String?
    ): SessaoParaAviso? {
        val inicio = PlanoDeAvisos.inicioDaSessao(data, horario) ?: return null
        return SessaoParaAviso(categoria, local, nome, inicio, evento.orEmpty())
    }

    /** Um problema em uma categoria não pode impedir os avisos das outras. */
    private fun protegido(
        origem: String,
        bloco: () -> List<SessaoParaAviso>,
        aoFalhar: () -> Unit
    ): List<SessaoParaAviso> =
        try {
            bloco()
        } catch (e: Exception) {
            registrarFalha("ColetorDeSessoes.$origem", e)
            aoFalhar()
            emptyList()
        }

    private fun sessoesDaF1(context: Context): List<SessaoParaAviso> {
        // A ausência de cache não significa calendário vazio: primeiro tenta recuperar a
        // cópia embutida e valida a fonte. Sem uma fonte válida, preservamos os alarmes antigos.
        if (F1CalendarApi.carregarCache(context) == null) {
            throw java.io.IOException("Calendário F1 indisponível")
        }
        val arquivo = File(context.applicationContext.filesDir, ARQUIVO_CACHE_F1)
        if (!arquivo.isFile) throw java.io.IOException("Cache F1 ausente após a validação")
        return sessoesDaF1(arquivo.readText(Charsets.UTF_8))
    }

    /** Lê o JSON da API da F1 (Jolpica). Sessão sem data ou sem hora com fuso é ignorada. */
    internal fun sessoesDaF1(json: String): List<SessaoParaAviso> {
        val corridas = JSONObject(json)
            .getJSONObject("MRData")
            .getJSONObject("RaceTable")
            .getJSONArray("Races")

        val resultado = mutableListOf<SessaoParaAviso>()

        for (i in 0 until corridas.length()) {
            val corrida = corridas.optJSONObject(i) ?: continue

            val local = corrida.optJSONObject("Circuit")
                ?.optJSONObject("Location")
                ?.optString("locality", "")
                .orEmpty()
                .ifBlank { corrida.optString("raceName", "") }

            val circuito = corrida.optJSONObject("Circuit")
            // A notificação deve usar o mesmo nome oficial que a API entrega e a tela exibe.
            // Só recorre ao nome normalizado quando a resposta não traz raceName.
            val nomeDaApi = corrida.optString("raceName", "").trim()
            val evento = nomeDaApi.ifBlank {
                NomesDeEventos.nome(
                    "F1",
                    circuito?.optJSONObject("Location")?.optString("locality", "").orEmpty(),
                    circuito?.optString("circuitId", "").orEmpty(),
                    circuito?.optJSONObject("Location")?.optString("country", "").orEmpty()
                ).orEmpty()
            }

            for ((campo, nome) in camposF1) {
                val sessao = corrida.optJSONObject(campo) ?: continue
                sessaoDaF1(local, evento, nome, sessao)?.let { resultado.add(it) }
            }

            sessaoDaF1(local, evento, "Corrida", corrida)?.let { resultado.add(it) }
        }

        return resultado
    }

    private fun sessaoDaF1(local: String, evento: String, nome: String, objeto: JSONObject): SessaoParaAviso? {
        val data = objeto.optString("date", "")
        val hora = objeto.optString("time", "")

        if (data.isBlank() || hora.isBlank()) return null

        return try {
            val inicio = OffsetDateTime.parse("${data}T$hora")
                .atZoneSameInstant(PlanoDeAvisos.BRASILIA)

            SessaoParaAviso("F1", local, nome, inicio, evento)
        } catch (e: Exception) {
            registrarDescarte("ColetorDeSessoes.sessaoDaF1", e)
            null
        }
    }
}
