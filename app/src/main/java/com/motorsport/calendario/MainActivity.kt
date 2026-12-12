package com.motorsport.calendario

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import org.json.JSONObject
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicInteger

class MainActivity : AppCompatActivity() {

    private companion object {
        const val CHAVE_CATEGORIA = "categoria_atual"
        const val CHAVE_FILTRO_CATEGORIA = "filtro_categoria"
        const val CHAVE_FILTRO_FINALIZADAS = "filtro_finalizadas"
        const val CHAVE_FILTRO_PAISES = "filtro_paises"
        const val CHAVE_FILTRO_MESES = "filtro_meses"

        /**
         * Mantém os calendários já interpretados enquanto o processo do app estiver vivo.
         * Ao voltar de uma tela ou recriar a Activity, não é necessário reler todos os JSONs.
         */
        @Volatile
        private var dadosEmMemoria: DadosEmMemoria? = null
    }

    /** Diferente de vazio enquanto a tela de detalhe de uma categoria está aberta. */
    private var categoriaAtual = ""

    /** Destino de uma notificação, processado assim que os calendários locais terminarem de carregar. */
    private var avisoPendente: Intent? = null

    data class Etapa(
        val categoria: String,
        val pais: String,
        val circuito: String,
        val data: String,
        val dataInicio: String = "",
        val circuitId: String = "",
        val dataFim: String = "",
        /** Nome do evento quando a própria fonte já traz um (IndyCar). Vazio: ver [NomesDeEventos]. */
        val nomeEvento: String = "",
        /** Cidade ou local legível, quando a fonte traz um. Vazio: usa [circuito]. */
        val local: String = "",
        /**
         * Instante (ms) a partir do qual a etapa já terminou, calculado pelo horário da última
         * sessão (ver [RegrasDeFiltro.comFimPorHorario]). 0 = desconhecido: vale só o último dia.
         */
        val terminaEmMs: Long = 0L
    )

    private data class DadosEmMemoria(
        val f1: List<Etapa>?,
        val f2: List<Etapa>?,
        val f3: List<Etapa>?,
        val f1Academy: List<Etapa>?,
        val indyCar: List<Etapa>?,
        val formulaE: List<Etapa>?,
        val moto: List<Etapa>?,
        val nascarCup: List<Etapa>?,
        val nascarXfinity: List<Etapa>?,
        val nascarTruck: List<Etapa>?,
        val sessoes: List<SessaoParaAviso>
    )

    private lateinit var listaEtapas: RecyclerView
    private lateinit var layoutManagerEtapas: LinearLayoutManager
    private val adaptadorEtapas = DetalheListaAdapter()

    /** Mantém a hierarquia da página inicial enquanto a tela de categoria é exibida. */
    private var menuView: View? = null
    private var listaPrincipalPrecisaAtualizar = true

    /** Categorias favoritas e finalizadas escolhidas (painel do coração e interruptor da tela inicial). */
    private var filtros = FiltrosDeEtapas()

    /** Janelinha da seta, com as categorias que aparecem na página inicial; criada em [mostrarMenu]. */
    private var miniPagina: MiniPaginaDeCategorias? = null

    /** Índices dos cabeçalhos de mês para atualizar o mês fixo conforme a rolagem. */
    private var marcadoresDeMes: List<Pair<Int, java.time.LocalDate>> = emptyList()
    private var posicaoAncoraTopo = 0
    private var offsetInicialDaAncora = 0

    private var botaoTopoVisivel = false

    /** Primeira sessão (instante exato) de cada etapa da lista atual; dá o horário e o dia do card. */
    private var primeirasSessoesDaLista: Map<Etapa, java.time.Instant> = emptyMap()

    /** Última sessão (instante exato) de cada etapa da lista atual; dá a linha de baixo da data. */
    private var ultimasSessoesDaLista: Map<Etapa, java.time.Instant> = emptyMap()

    /** Tema (claro/escuro) com que a tela foi montada; se mudar enquanto ela está parada, ela se refaz. */
    private var modoNoturnoDaTela = false

    /**
     * A tela trata a troca de tema sozinha (uiMode no manifesto), em vez de ser recriada: o
     * Android mostraria um fundo branco no meio da recriação. Aqui as views são refeitas no
     * lugar, com as cores novas, sem fechar a janela. Filtros e categoria escolhidos continuam.
     */
    override fun onConfigurationChanged(novaConfiguracao: android.content.res.Configuration) {
        super.onConfigurationChanged(novaConfiguracao)
        atualizarParaOTema()
    }

    private fun atualizarParaOTema() {
        val atual = modoNoturnoAtual()
        if (atual == modoNoturnoDaTela) return
        modoNoturnoDaTela = atual

        // Na tela de detalhe da categoria (sempre escura) não há nada a refazer; a tela inicial
        // será inflada novamente, já no tema certo, quando o usuário voltar.
        // Desvincula o adaptador da árvore antiga antes de descartá-la.
        menuView?.findViewById<RecyclerView>(R.id.scrollPrincipal)?.adapter = null
        menuView = null
        listaPrincipalPrecisaAtualizar = true
        if (categoriaAtual.isEmpty()) {
            mostrarMenu(animar = false)
        }
    }

    private fun modoNoturnoAtual(): Boolean =
        (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES

    /** Sessões com horário confirmado de todas as categorias; definem quem começa mais cedo. */
    private var sessoes: List<SessaoParaAviso> = emptyList()

    /** Uma linha da lista: card de etapa, cabeçalho de mês ([mes]) ou cabeçalho de dia ([dia]). */
    private class LinhaDaLista(
        val etapa: Etapa?,
        val mes: java.time.LocalDate?,
        val dia: java.time.LocalDate? = null,
        val corridas: Int = 0
    )

    private class PreparacaoVisualDaLista(
        val linhas: List<LinhaDaLista>,
        val primeiraAtiva: Int,
        val ancora: Int,
        val marcadoresDeMes: List<Pair<Int, java.time.LocalDate>>,
        val statusPorEtapa: Map<Etapa, String>
    )

    /** Dia em que a lista foi desenhada pela última vez; se o dia mudar, ela é refeita. */
    private var dataDaUltimaLista: java.time.LocalDate? = null

    /** Quando a lista foi desenhada pela última vez; etapas também terminam no meio do dia. */
    private var instanteDaUltimaLista = 0L

    private val handlerRedesenho = Handler(Looper.getMainLooper())

    /** Resolve os dados de uma etapa sem fazer leitura de JSON na thread da interface. */
    private val executorAberturaEtapa = Executors.newSingleThreadExecutor()
    private var tarefaAberturaEtapa: Future<*>? = null
    private var geracaoAberturaEtapa = 0

    /** Descarta resultados de filtros antigos quando o usuário muda opções rapidamente. */
    private var tarefaPreparacaoLista: Future<*>? = null
    private var geracaoPreparacaoLista = 0

    private val redesenhoDaLista = Runnable {
        if (categoriaAtual.isEmpty()) {
            mostrarEtapas()
        }
    }

    /** Reúne as leituras de sessões disparadas por vários calendários atualizados juntos. */
    private val recarregarSessoesDaLista = Runnable {
        if (isFinishing || isDestroyed) return@Runnable

        ExecutoresDoApp.io.execute {
            val coletadas = coletarSessoes(applicationContext)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                sessoes = coletadas
                atualizarDadosEmMemoria()
                redesenharListaDepois()
            }
        }
    }

    private fun atualizarDadosEmMemoria() {
        dadosEmMemoria = DadosEmMemoria(
            f1 = etapasF1Dinamicas,
            f2 = etapasF2Dinamicas,
            f3 = etapasF3Dinamicas,
            f1Academy = etapasF1AcademyDinamicas,
            indyCar = etapasIndyCarDinamicas,
            formulaE = etapasFormulaEDinamicas,
            moto = etapasMotoDinamicas,
            nascarCup = etapasNascarCupDinamicas,
            nascarXfinity = etapasNascarXfinityDinamicas,
            nascarTruck = etapasNascarTruckDinamicas,
            sessoes = sessoes
        )
    }

    private fun atualizarSessoesDaListaDepois() {
        if (isFinishing || isDestroyed) return
        handlerRedesenho.removeCallbacks(recarregarSessoesDaLista)
        handlerRedesenho.postDelayed(recarregarSessoesDaLista, 700)
    }

    /**
     * Ao abrir o app, vários calendários terminam de baixar quase ao mesmo tempo. Em vez de
     * refazer a lista inteira a cada um, agrupa tudo em um único redesenho.
     */
    private fun redesenharListaDepois() {
        if (isFinishing || isDestroyed) return
        listaPrincipalPrecisaAtualizar = true
        handlerRedesenho.removeCallbacks(redesenhoDaLista)
        handlerRedesenho.postDelayed(redesenhoDaLista, 400)
    }

    /** Verdadeiro enquanto uma recarga única da Moto está esperando para rodar. */
    private var recargaMotoAgendada = false

    private var etapasF1Dinamicas: List<Etapa>? = null
    private var etapasF2Dinamicas: List<Etapa>? = null
    private var etapasF3Dinamicas: List<Etapa>? = null
    private var etapasF1AcademyDinamicas: List<Etapa>? = null
    private var etapasFormulaEDinamicas: List<Etapa>? = null
    private var etapasIndyCarDinamicas: List<Etapa>? = null
    private var etapasMotoDinamicas: List<Etapa>? = null
    private var etapasNascarCupDinamicas: List<Etapa>? = null
    private var etapasNascarXfinityDinamicas: List<Etapa>? = null
    private var etapasNascarTruckDinamicas: List<Etapa>? = null

    /** Etapas com términos ajustados e identidades das fontes que formaram o resultado. */
    private var cacheDeTodasEtapas: List<Etapa>? = null
    private var origemDoCache: List<Any?> = emptyList()

    /** Categorias presentes na lista, recalculadas apenas quando a lista de etapas muda. */
    private var origemCategoriasPresentes: List<Any?>? = null
    private var categoriasPresentes: Set<String> = emptySet()

    /** Identidades das fontes usadas para invalidar o cache de etapas ajustadas por sessão. */
    private fun origemDasEtapas(): List<Any?> = listOf(
        etapasF1Dinamicas, etapasF2Dinamicas, etapasF3Dinamicas, etapasF1AcademyDinamicas,
        etapasFormulaEDinamicas, etapasIndyCarDinamicas, etapasMotoDinamicas,
        etapasNascarCupDinamicas, etapasNascarXfinityDinamicas, etapasNascarTruckDinamicas, sessoes
    )

    /** Junta as listas já interpretadas; não calcula horários nem percorre as sessões. */
    private fun etapasSemFim(): List<Etapa> =
        (etapasF1Dinamicas ?: emptyList()) +
            (etapasF2Dinamicas ?: emptyList()) +
            (etapasF3Dinamicas ?: emptyList()) +
            (etapasF1AcademyDinamicas ?: emptyList()) +
            (etapasFormulaEDinamicas ?: emptyList()) +
            (etapasIndyCarDinamicas ?: emptyList()) +
            (etapasMotoDinamicas ?: emptyList()) +
            (etapasNascarCupDinamicas ?: emptyList()) +
            (etapasNascarXfinityDinamicas ?: emptyList()) +
            (etapasNascarTruckDinamicas ?: emptyList())

    private fun mesmaOrigem(a: List<Any?>, b: List<Any?>): Boolean =
        a.size == b.size && a.indices.all { indice -> a[indice] === b[indice] }

    /** Retorna o resultado calculado apenas quando todas as fontes continuam idênticas. */
    private fun etapasCacheadasSeValidas(): List<Etapa>? {
        val guardado = cacheDeTodasEtapas
        return guardado?.takeIf { mesmaOrigem(origemDasEtapas(), origemDoCache) }
    }

    private fun parseDataSegura(data: String?): java.time.LocalDate? {
        if (data.isNullOrBlank()) return null
        return try {
            java.time.LocalDate.parse(data)
        } catch (e: Exception) {
            registrarDescarte("MainActivity.parseDataSegura", e)
            null
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        modoNoturnoDaTela = modoNoturnoAtual()

        savedInstanceState?.let {
            filtros = FiltrosDeEtapas(
                categoria = it.getString(CHAVE_FILTRO_CATEGORIA).orEmpty(),
                mostrarFinalizadas = it.getBoolean(CHAVE_FILTRO_FINALIZADAS),
                paises = it.getStringArrayList(CHAVE_FILTRO_PAISES)?.toSet().orEmpty(),
                meses = it.getStringArrayList(CHAVE_FILTRO_MESES)?.toSet().orEmpty()
            )
        }

        // As categorias favoritas ficam gravadas no aparelho.
        filtros = filtros.copy(categoriasFavoritas = PreferenciasDeFavoritas.categorias(this))

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    val gaveta = findViewById<DrawerLayout>(R.id.drawerLayout)
                    if (categoriaAtual.isEmpty() && gaveta != null) {
                        if (gaveta.isDrawerOpen(GravityCompat.START)) {
                            gaveta.closeDrawer(GravityCompat.START)
                            return
                        }
                    }

                    if (categoriaAtual.isNotEmpty()) {
                        categoriaAtual = ""
                        mostrarMenu()
                        overridePendingTransition(
                            R.anim.slide_in_left,
                            R.anim.slide_out_right
                        )
                    } else {
                        finish()
                    }
                }
            }
        )

        mostrarMenu()

        // Deixa a primeira tela ser montada e desenhada antes de iniciar a leitura dos calendários.
        // Assim o trabalho de disco/JSON não compete com a inflação inicial da interface.
        listaEtapas.post {
            carregarCalendarios(baixar = savedInstanceState == null)
        }

        if (intent.getBooleanExtra(AgendadorDeAvisos.EXTRA_ABRIR_AVISO, false)) {
            avisoPendente = Intent(intent)
        }

        savedInstanceState?.getString(CHAVE_CATEGORIA)
            ?.takeIf { it.isNotEmpty() }
            ?.let { abrirCategoria(it) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)

        if (intent.getBooleanExtra(AgendadorDeAvisos.EXTRA_ABRIR_AVISO, false)) {
            avisoPendente = Intent(intent)
            processarAvisoPendente()
        }
    }

    /** Abre o evento correspondente ao aviso depois que a leitura dos calendários terminar. */
    private fun processarAvisoPendente() {
        if (carregandoCalendarios) return
        val aviso = avisoPendente ?: return
        val etapasDisponiveis = etapasCacheadasSeValidas() ?: return
        avisoPendente = null

        val categoria = aviso.getStringExtra(AgendadorDeAvisos.EXTRA_CATEGORIA).orEmpty()
        val local = aviso.getStringExtra(AgendadorDeAvisos.EXTRA_LOCAL).orEmpty()
        val evento = aviso.getStringExtra(AgendadorDeAvisos.EXTRA_EVENTO).orEmpty()
        val nomeSessao = aviso.getStringExtra(AgendadorDeAvisos.EXTRA_NOME).orEmpty()
        val inicioMs = aviso.getLongExtra(AgendadorDeAvisos.EXTRA_INICIO_MS, 0L)

        if (categoria.isBlank() || inicioMs <= 0L) return

        val dataAvisada = java.time.Instant.ofEpochMilli(inicioMs)
            .atZone(PlanoDeAvisos.BRASILIA)
            .toLocalDate()

        val candidatas = etapasDisponiveis.filter { etapa ->
            if (etapa.categoria != categoria) return@filter false
            val inicio = parseDataSegura(etapa.dataInicio) ?: return@filter false
            val fim = parseDataSegura(etapa.dataFim) ?: inicio
            !dataAvisada.isBefore(inicio) && !dataAvisada.isAfter(fim)
        }

        val porEvento = if (evento.isBlank()) emptyList() else candidatas.filter {
            it.nomeEvento.equals(evento, ignoreCase = true)
        }
        val porLocal = if (local.isBlank()) emptyList() else candidatas.filter { etapa ->
            listOf(etapa.local, etapa.circuito).any { nome ->
                nome.isNotBlank() && (
                    nome.equals(local, ignoreCase = true) ||
                        nome.contains(local, ignoreCase = true) ||
                        local.contains(nome, ignoreCase = true)
                    )
            }
        }

        val etapa = porEvento.singleOrNull()
            ?: porLocal.singleOrNull()
            ?: candidatas.singleOrNull()

        if (etapa != null) {
            categoriaAtual = ""
            abrirEtapa(etapa, nomeSessao, inicioMs)
        } else {
            // Se o calendário mudou desde o agendamento, não abre um evento possivelmente errado.
            abrirCategoria(categoria)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(CHAVE_CATEGORIA, categoriaAtual)
        outState.putString(CHAVE_FILTRO_CATEGORIA, filtros.categoria)
        outState.putBoolean(CHAVE_FILTRO_FINALIZADAS, filtros.mostrarFinalizadas)
        outState.putStringArrayList(CHAVE_FILTRO_PAISES, ArrayList(filtros.paises))
        outState.putStringArrayList(CHAVE_FILTRO_MESES, ArrayList(filtros.meses))
    }

    /** true até a primeira leitura dos calendários terminar (evita o aviso "nenhuma etapa"). */
    private var carregandoCalendarios = true
    private var carregamentoCalendariosEmAndamento = false
    private var coletaSessoesEmAndamento = false

    /** Lê as sessões (cache ou JSON do APK); um problema aqui só desfaz a ordem por horário. */
    private fun coletarSessoes(app: android.content.Context): List<SessaoParaAviso> =
        try {
            ColetorDeSessoes.coletar(app)
        } catch (e: Exception) {
            registrarFalha("MainActivity.coletarSessoes", e)
            emptyList()
        }

    private fun lerEtapas(origem: String, bloco: () -> List<Etapa>?): List<Etapa>? =
        try {
            bloco()
        } catch (e: Exception) {
            registrarFalha("MainActivity.carregarCalendarios.$origem", e)
            null
        }

    /**
     * Lê os calendários (cache ou JSON do APK) fora da thread principal, para a primeira tela
     * aparecer logo. O download das versões novas só começa depois, para uma leitura antiga
     * nunca sobrescrever uma atualização.
     */
    private fun carregarCalendarios(baixar: Boolean = true) {
        if (carregamentoCalendariosEmAndamento) return

        // Em retornos à tela principal e recriações da Activity, reaproveita o resultado já
        // interpretado. A atualização online continua funcionando em segundo plano quando pedida.
        dadosEmMemoria?.let { dados ->
            etapasF1Dinamicas = dados.f1
            etapasF2Dinamicas = dados.f2
            etapasF3Dinamicas = dados.f3
            etapasF1AcademyDinamicas = dados.f1Academy
            etapasIndyCarDinamicas = dados.indyCar
            etapasFormulaEDinamicas = dados.formulaE
            etapasMotoDinamicas = dados.moto
            etapasNascarCupDinamicas = dados.nascarCup
            etapasNascarXfinityDinamicas = dados.nascarXfinity
            etapasNascarTruckDinamicas = dados.nascarTruck
            sessoes = dados.sessoes
            carregandoCalendarios = false

            if (categoriaAtual.isEmpty()) {
                atualizarBotaoFiltro()
                atualizarBarraDeFinalizadas()
                montarChipsDeCategoria()
                mostrarEtapas()
            }
            processarAvisoPendente()
            AgendadorDeAvisos.reagendarEmSegundoPlano(applicationContext)
            if (baixar) baixarCalendariosNovos()
            return
        }

        carregamentoCalendariosEmAndamento = true
        val app = applicationContext

        val carregamentos: List<() -> List<Etapa>?> = listOf(
            { lerEtapas("F1") { F1CalendarApi.carregarCache(app) } },
            { lerEtapas("F2") { F2CalendarJson.comoEtapas(F2CalendarJson.carregar(app)) } },
            { lerEtapas("F3") { F3CalendarJson.comoEtapas(F3CalendarJson.carregar(app)) } },
            {
                lerEtapas("F1Academy") {
                    F1AcademyCalendarJson.comoEtapas(F1AcademyCalendarJson.carregar(app))
                }
            },
            {
                lerEtapas("IndyCar") {
                    IndyCarCalendarJson.comoEtapas(IndyCarCalendarJson.carregar(app))
                }
            },
            {
                lerEtapas("FormulaE") {
                    FormulaECalendarJson.comoEtapas(FormulaECalendarJson.carregar(app))
                }
            },
            { lerEtapas("Moto") { MotoCalendarJson.etapasDeTodas(app) } },
            {
                lerEtapas("NASCAR Cup") {
                    NascarCupCalendarJson.comoEtapas(NascarCupCalendarJson.carregar(app))
                }
            },
            {
                lerEtapas("NASCAR O'Reilly") {
                    NascarXfinityCalendarJson.comoEtapas(NascarXfinityCalendarJson.carregar(app))
                }
            },
            {
                lerEtapas("NASCAR Truck") {
                    NascarTruckCalendarJson.comoEtapas(NascarTruckCalendarJson.carregar(app))
                }
            }
        )


        // As fontes são independentes. O pool limita a três leituras simultâneas, sem bloquear
        // uma thread à espera das outras e sem criar uma thread por categoria.
        val resultados = arrayOfNulls<List<Etapa>>(carregamentos.size)
        val pendentes = AtomicInteger(carregamentos.size)
        carregamentos.forEachIndexed { indice, carregar ->
            ExecutoresDoApp.io.execute {
                resultados[indice] = carregar()
                if (pendentes.decrementAndGet() == 0) {
                    runOnUiThread {
                        concluirCarregamentoCalendarios(resultados, app, baixar)
                    }
                }
            }
        }
    }


    /** Publica os dez resultados somente depois que todas as leituras locais terminarem. */
    private fun concluirCarregamentoCalendarios(
        resultados: Array<List<Etapa>?>,
        app: android.content.Context,
        baixar: Boolean
    ) {
        if (isFinishing || isDestroyed) {
            carregamentoCalendariosEmAndamento = false
            return
        }
        carregamentoCalendariosEmAndamento = false

        etapasF1Dinamicas = resultados[0]
        etapasF2Dinamicas = resultados[1]
        etapasF3Dinamicas = resultados[2]
        etapasF1AcademyDinamicas = resultados[3]
        etapasIndyCarDinamicas = resultados[4]
        etapasFormulaEDinamicas = resultados[5]
        etapasMotoDinamicas = resultados[6]
        etapasNascarCupDinamicas = resultados[7]
        etapasNascarXfinityDinamicas = resultados[8]
        etapasNascarTruckDinamicas = resultados[9]
        carregandoCalendarios = false
        atualizarDadosEmMemoria()

        if (categoriaAtual.isEmpty()) {
            atualizarBotaoFiltro()
            atualizarBarraDeFinalizadas()
            montarChipsDeCategoria()
            mostrarEtapas()
        }

        // A navegação de uma notificação depende dos calendários, não da coleta de horários.
        processarAvisoPendente()

        // A coleta de horários continua separada para não atrasar a primeira renderização.
        coletaSessoesEmAndamento = true
        ExecutoresDoApp.io.execute {
            val coletadas = coletarSessoes(app)
            runOnUiThread {
                if (isFinishing || isDestroyed) {
                    coletaSessoesEmAndamento = false
                    return@runOnUiThread
                }

                sessoes = coletadas
                atualizarDadosEmMemoria()
                coletaSessoesEmAndamento = false

                if (categoriaAtual.isEmpty()) {
                    val primeiraVisivel = layoutManagerEtapas.findFirstVisibleItemPosition()
                    val deslocamento = if (primeiraVisivel != RecyclerView.NO_POSITION) {
                        layoutManagerEtapas.findViewByPosition(primeiraVisivel)?.top ?: 0
                    } else {
                        0
                    }
                    mostrarEtapas()
                    if (primeiraVisivel != RecyclerView.NO_POSITION) {
                        listaEtapas.post {
                            val destino = primeiraVisivel.coerceAtMost(adaptadorEtapas.itemCount - 1)
                            if (destino >= 0) {
                                layoutManagerEtapas.scrollToPositionWithOffset(destino, deslocamento)
                            }
                        }
                    }
                }

                // Só agenda depois da leitura inicial, evitando disputar disco com a lista.
                AgendadorDeAvisos.reagendarEmSegundoPlano(app)
                if (baixar) baixarCalendariosNovos()
            }
        }
    }

    /** Baixa as versões novas dos calendários; ao terminar cada uma, a lista é atualizada. */
    private fun baixarCalendariosNovos() {
        F2CalendarJson.atualizar(this) {
            recarregar({ F2CalendarJson.comoEtapas(F2CalendarJson.carregar(applicationContext)) }) { etapasF2Dinamicas = it }
        }

        F3CalendarJson.atualizar(this) {
            recarregar({ F3CalendarJson.comoEtapas(F3CalendarJson.carregar(applicationContext)) }) { etapasF3Dinamicas = it }
        }

        F1AcademyCalendarJson.atualizar(this) {
            recarregar({ F1AcademyCalendarJson.comoEtapas(F1AcademyCalendarJson.carregar(applicationContext)) }) { etapasF1AcademyDinamicas = it }
        }

        IndyCarCalendarJson.atualizar(this) {
            recarregar({ IndyCarCalendarJson.comoEtapas(IndyCarCalendarJson.carregar(applicationContext)) }) { etapasIndyCarDinamicas = it }
        }

        FormulaECalendarJson.atualizar(this) {
            recarregar({ FormulaECalendarJson.comoEtapas(FormulaECalendarJson.carregar(applicationContext)) }) { etapasFormulaEDinamicas = it }
        }

        NascarCupCalendarJson.atualizar(this) {
            recarregar({ NascarCupCalendarJson.comoEtapas(NascarCupCalendarJson.carregar(applicationContext)) }) { etapasNascarCupDinamicas = it }
        }
        NascarXfinityCalendarJson.atualizar(this) {
            recarregar({ NascarXfinityCalendarJson.comoEtapas(NascarXfinityCalendarJson.carregar(applicationContext)) }) { etapasNascarXfinityDinamicas = it }
        }
        NascarTruckCalendarJson.atualizar(this) {
            recarregar({ NascarTruckCalendarJson.comoEtapas(NascarTruckCalendarJson.carregar(applicationContext)) }) { etapasNascarTruckDinamicas = it }
        }

        // MotoGP, Moto2, Moto3 e WEC usam as mesmas telas; cada classe tem o seu calendário.
        // As 4 classes costumam terminar quase juntas: agrupa tudo em uma única recarga.
        for (classe in ClasseMoto.values()) {
            MotoCalendarJson.atualizar(this, classe) {
                if (recargaMotoAgendada) return@atualizar
                recargaMotoAgendada = true
                handlerRedesenho.postDelayed({
                    recargaMotoAgendada = false
                    recarregar({ MotoCalendarJson.etapasDeTodas(applicationContext) }) { etapasMotoDinamicas = it }
                }, 800)
            }
        }

        F1CalendarApi.atualizar(this) {
            recarregar({ F1CalendarApi.carregarCache(applicationContext) }) { etapasF1Dinamicas = it }
        }
    }

    /**
     * Relê um calendário fora da thread principal (disco + JSON), reagenda os avisos e só então
     * aplica o resultado na tela, se ela ainda existir.
     */
    private fun recarregar(carga: () -> List<Etapa>?, aplicar: (List<Etapa>?) -> Unit) {
        val app = applicationContext
        ExecutoresDoApp.io.execute {
            val etapas = lerEtapas("recarregar", carga)
            AgendadorDeAvisos.reagendarEmSegundoPlano(app)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (etapas != null) {
                    aplicar(etapas)
                    atualizarDadosEmMemoria()
                }
                atualizarSessoesDaListaDepois()
            }
        }
    }


    override fun onResume() {
        super.onResume()

        // O tema pode ter sido trocado nas configurações enquanto esta tela estava parada.
        atualizarParaOTema()

        // O painel lateral mostra o estado das notificações; atualiza ao voltar das configurações.
        findViewById<LinearLayout>(R.id.containerMenuLateral)?.let {
            MenuPrincipal.montar(this, it)
        }

        // Releitura periódica ao voltar do segundo plano: atualiza o que mudou nas fontes
        // e recalcula etapas finalizadas sem depender de fechar e abrir o app.
        val ultima = dataDaUltimaLista
        val passouUmTempo = System.currentTimeMillis() - instanteDaUltimaLista > 10 * 60 * 1000L
        val precisaRecarregar = categoriaAtual.isEmpty() && ultima != null &&
            (ultima != java.time.LocalDate.now() || passouUmTempo)

        if (precisaRecarregar) {
            carregarCalendarios(baixar = true)
        } else if (!carregandoCalendarios &&
            !carregamentoCalendariosEmAndamento &&
            !coletaSessoesEmAndamento
        ) {
            // Durante a abertura, o reagendamento aguarda a leitura local das sessões terminar.
            AgendadorDeAvisos.reagendarEmSegundoPlano(this)
        }
    }

    override fun onDestroy() {
        geracaoAberturaEtapa++
        tarefaAberturaEtapa?.cancel(true)
        geracaoPreparacaoLista++
        tarefaPreparacaoLista?.cancel(true)
        executorAberturaEtapa.shutdownNow()
        handlerRedesenho.removeCallbacksAndMessages(null)
        menuView?.findViewById<RecyclerView>(R.id.scrollPrincipal)?.adapter = null
        menuView = null
        super.onDestroy()
    }


    /**
     * A tela inicial usa um cinza-escuro no lugar do preto. A janela e as barras do sistema
     * seguem a mesma cor, para não aparecer uma faixa mais escura no topo e no pé.
     */
    private fun definirCorDaJanela(cor: Int) {
        pintarBarrasDoSistema(cor)
    }

    private fun animarEntrada() {
        val tela = findViewById<android.view.View>(android.R.id.content)
        tela.translationX = 80f
        tela.alpha = 0f
        tela.animate()
            .translationX(0f)
            .alpha(1f)
            .setDuration(280)
            .start()
    }

    private fun mostrarMenu(animar: Boolean = true) {
        // A página principal fica destacada da janela, mas continua viva quando abrimos uma
        // categoria. Ao voltar, restauramos a mesma árvore e o estado do RecyclerView.
        val menuExistente = menuView
        val menuFoiCriado = menuExistente == null
        val raizMenu = menuExistente ?: layoutInflater.inflate(R.layout.activity_main, null, false)
            .also { menuView = it }
        setContentView(raizMenu)
        aplicarInsetsDasBarras()
        definirCorDaJanela(getColor(R.color.azul_marinho))
        if (animar) animarEntrada()

        listaEtapas = findViewById(R.id.scrollPrincipal)
        layoutManagerEtapas = listaEtapas.layoutManager as? LinearLayoutManager
            ?: LinearLayoutManager(this).also { listaEtapas.layoutManager = it }
        listaEtapas.adapter = adaptadorEtapas
        listaEtapas.itemAnimator = null
        listaEtapas.setHasFixedSize(true)

        MenuPrincipal.montar(this, findViewById(R.id.containerMenuLateral))

        if (menuFoiCriado) {
            findViewById<View>(R.id.btnMenu).setOnClickListener {
                findViewById<DrawerLayout>(R.id.drawerLayout).openDrawer(GravityCompat.START)
            }

            configurarAnimacaoDoMenu()

            val seta = findViewById<View>(R.id.btnFiltro)
            miniPagina = MiniPaginaDeCategorias(
                activity = this,
                selecionadas = { filtros.categoriasFavoritas },
                aoMudar = { novas -> aplicarFiltros(filtros.copy(categoriasFavoritas = novas)) },
                aoAbrirOuFechar = { aberta ->
                    seta.animate().rotation(if (aberta) 180f else 0f).setDuration(220).start()
                    if (!aberta && listaDesatualizada) {
                        handlerRedesenho.removeCallbacks(redesenhoDosFiltros)
                        handlerRedesenho.postDelayed(redesenhoDosFiltros, 60)
                    }
                }
            )
            seta.setOnClickListener { miniPagina?.alternar(seta) }
            findViewById<View>(R.id.btnMenu).comEfeitoDeToque(escala = 0.9f)
            findViewById<View>(R.id.btnFiltro).comEfeitoDeToque(escala = 0.9f)
            BarraInferior.montar(this, findViewById(R.id.barraInferior))
            configurarBotaoTopo()
            configurarAtualizacao()
            montarChipsDeCategoria()
        }

        atualizarBotaoFiltro()
        atualizarBarraDeFinalizadas()

        // Mantém a atualização periódica de status mesmo se a categoria ficou aberta por vários minutos.
        val ultimaLista = dataDaUltimaLista
        if (ultimaLista != null &&
            (ultimaLista != java.time.LocalDate.now() ||
                System.currentTimeMillis() - instanteDaUltimaLista > 10 * 60 * 1000L)
        ) {
            listaPrincipalPrecisaAtualizar = true
        }

        // Ao retornar sem alterações, não refaz filtros, cards nem posição de rolagem.
        if (menuFoiCriado || listaPrincipalPrecisaAtualizar) mostrarEtapas()
    }

    /** Selo na seta: quantas categorias aparecem quando são só algumas (some quando aparecem todas). */
    private fun atualizarBotaoFiltro() {
        val selo = findViewById<TextView>(R.id.badgeFiltro) ?: return
        val quantos = filtros.categoriasFavoritas.size.takeIf { it < Categorias.todas.size } ?: 0
        val estavaVisivel = selo.visibility == View.VISIBLE
        val antes = selo.text.toString()

        selo.text = quantos.toString()
        selo.visibility = if (quantos > 0) View.VISIBLE else View.GONE

        if (quantos > 0 && (!estavaVisivel || antes != quantos.toString())) selo.animarPop()
    }

    /** O painel de alertas (menu lateral) entra em cascata: cada linha sobe e aparece, uma após a outra. */
    private fun configurarAnimacaoDoMenu() {
        val gaveta = findViewById<DrawerLayout>(R.id.drawerLayout) ?: return
        var animou = false

        gaveta.addDrawerListener(object : DrawerLayout.SimpleDrawerListener() {
            override fun onDrawerSlide(drawerView: View, slideOffset: Float) {
                if (slideOffset <= 0f || animou) return

                animou = true
                findViewById<LinearLayout>(R.id.containerMenuLateral)?.entrarEmCascata()
            }

            override fun onDrawerClosed(drawerView: View) {
                animou = false
            }
        })
    }

    /** Há uma mudança de filtro ainda não refletida na lista da tela inicial. */
    private var listaDesatualizada = false
    private var rolarAoTopoPendente = false

    private val redesenhoDosFiltros = Runnable {
        if (!listaDesatualizada || categoriaAtual.isNotEmpty()) return@Runnable

        listaDesatualizada = false
        mostrarEtapas()

        if (rolarAoTopoPendente) {
            rolarAoTopoPendente = false
            layoutManagerEtapas.scrollToPositionWithOffset(posicaoAncoraTopo, 0)
        }
    }

    /**
     * Aplica uma mudança vinda do painel do coração ou do interruptor "Finalizadas": guarda o
     * que é gravado no aparelho (categorias favoritas) e atualiza a lista.
     *
     * Refazer a lista é o trabalho mais pesado do app e travava as animações do toque. Por isso
     * ele espera: com a janelinha da seta aberta, só acontece quando ela fecha; com o
     * interruptor, começa depois da animação dele.
     */
    private fun aplicarFiltros(novos: FiltrosDeEtapas) {
        val anteriores = filtros

        if (novos != anteriores) {
            listaPrincipalPrecisaAtualizar = true
            // Invalida imediatamente qualquer preparação feita com filtros antigos, mesmo durante
            // o pequeno debounce da animação/painel antes da próxima renderização.
            geracaoPreparacaoLista++
            tarefaPreparacaoLista?.cancel(true)
        }
        filtros = novos
        // A poda das opções disponíveis acontece no executor quando a lista é preparada.

        // A categoria escolhida nos chips some das opções se deixar de ser favorita.
        if (filtros.categoria.isNotEmpty() && filtros.categoriasFavoritas.isNotEmpty() &&
            Formatacao.normalizar(filtros.categoria) !in filtros.categoriasFavoritas
        ) {
            filtros = filtros.copy(categoria = "")
        }

        val favoritasMudaram = filtros.categoriasFavoritas != anteriores.categoriasFavoritas
        val categoriaMudou = filtros.categoria != anteriores.categoria
        val filtrosDeLocalOuDataMudaram =
            filtros.paises != anteriores.paises || filtros.meses != anteriores.meses
        val finalizadasMudaram = filtros.mostrarFinalizadas != anteriores.mostrarFinalizadas

        if (favoritasMudaram) {
            PreferenciasDeFavoritas.definirCategorias(this, filtros.categoriasFavoritas)
        }

        atualizarBotaoFiltro()
        atualizarBarraDeFinalizadas()
        if (favoritasMudaram || categoriaMudou) montarChipsDeCategoria()

        // País e mês também alteram o conjunto exibido. Antes, esses dois filtros atualizavam
        // o estado visual do painel, mas não disparavam uma nova aplicação à lista.
        if (favoritasMudaram || categoriaMudou || filtrosDeLocalOuDataMudaram || finalizadasMudaram) {
            listaDesatualizada = true
            rolarAoTopoPendente = true

            handlerRedesenho.removeCallbacks(redesenhoDosFiltros)

            // Com a janelinha aberta, a lista espera ela fechar (ver aoAbrirOuFechar).
            if (miniPagina?.aberta != true) {
                handlerRedesenho.postDelayed(redesenhoDosFiltros, 220)
            }
        }
    }

    /**
     * Chips de categoria na faixa azul: "Todas" e uma por categoria com etapas (e favorita, quando
     * há favoritas). Tocar filtra a lista por ela; tocar de novo na mesma volta a "Todas".
     */
    private fun montarChipsDeCategoria() {
        val container = findViewById<LinearLayout>(R.id.containerChips) ?: return
        val faixa = findViewById<View>(R.id.chipsCategorias)

        val favoritas = filtros.categoriasFavoritas
        val origem = origemDasEtapas()
        if (origemCategoriasPresentes?.let { mesmaOrigem(origem, it) } != true) {
            categoriasPresentes = etapasSemFim()
                .asSequence()
                .map { Formatacao.normalizar(it.categoria) }
                .toSet()
            origemCategoriasPresentes = origem
        }
        val disponiveis = Categorias.todas.filter { info ->
            Formatacao.normalizar(info.nome) in categoriasPresentes &&
                (favoritas.isEmpty() || Formatacao.normalizar(info.nome) in favoritas)
        }

        container.removeAllViews()
        faixa?.visibility = if (disponiveis.size > 1) View.VISIBLE else View.GONE
        if (disponiveis.size <= 1) return

        val atual = Formatacao.normalizar(filtros.categoria)
        val escuro = android.graphics.Color.parseColor("#0B2046")
        val claro = android.graphics.Color.parseColor("#DCE6FA")

        fun chip(texto: String, cor: Int?, selecionado: Boolean, aoTocar: () -> Unit) {
            val corDeFundo = cor ?: android.graphics.Color.parseColor("#E8EEF8")

            val chip = TextView(this).apply {
                this.text = texto
                textSize = 13f
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(emPx(14f), 0, emPx(14f), 0)
                setTextColor(if (selecionado) escuro else claro)
                background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = emPx(18f).toFloat()
                    if (selecionado) {
                        setColor(corDeFundo)
                    } else {
                        setColor(android.graphics.Color.TRANSPARENT)
                        setStroke(emPx(1f).coerceAtLeast(1), getColor(R.color.azul_marinho_borda))
                    }
                }

                if (cor != null && !selecionado) {
                    val ponto = android.graphics.drawable.GradientDrawable().apply {
                        shape = android.graphics.drawable.GradientDrawable.OVAL
                        setColor(cor)
                        setSize(emPx(8f), emPx(8f))
                    }
                    setCompoundDrawablesRelativeWithIntrinsicBounds(ponto, null, null, null)
                    compoundDrawablePadding = emPx(6f)
                }

                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    emPx(36f)
                ).apply { marginEnd = emPx(8f) }

                isClickable = true
                setOnClickListener { aoTocar() }
            }

            container.addView(chip)
        }

        chip(getString(R.string.chip_todas), null, atual.isEmpty()) {
            aplicarFiltros(filtros.copy(categoria = ""))
        }

        for (info in disponiveis) {
            val selecionada = Formatacao.normalizar(info.nome) == atual
            chip(
                Categorias.rotuloDoSelo(info.nome),
                android.graphics.Color.parseColor(info.cor),
                selecionada
            ) {
                aplicarFiltros(filtros.copy(categoria = if (selecionada) "" else info.nome))
            }
        }
    }

    /** "Finalizadas" e o interruptor, acima das etapas: ligado, as etapas que já acabaram aparecem. */
    private fun atualizarBarraDeFinalizadas() {
        val barra = findViewById<View>(R.id.barraFinalizadas) ?: return
        val espaco = findViewById<android.widget.FrameLayout>(R.id.trocoFinalizadas) ?: return
        val ligado = filtros.mostrarFinalizadas
        val anterior = (espaco.getChildAt(0) as? InterruptorModerno)?.ligado

        espaco.removeAllViews()
        espaco.addView(
            InterruptorModerno(
                this,
                ligado,
                anterior,
                corLigado = getColor(R.color.azul_destaque),
                corDaTrilha = getColor(R.color.azul_marinho),
                corDoContorno = getColor(R.color.azul_marinho_borda)
            ).apply {
                isClickable = true
                isFocusable = true
                contentDescription = getString(R.string.cd_finalizadas)
                setOnClickListener {
                    aplicarFiltros(filtros.copy(mostrarFinalizadas = !ligado))
                }
            }
        )

        // Tocar em qualquer ponto da linha também liga e desliga.
        barra.isClickable = true
        barra.isFocusable = true
        barra.setOnClickListener {
            aplicarFiltros(filtros.copy(mostrarFinalizadas = !filtros.mostrarFinalizadas))
        }
    }

    /**
     * Puxar a lista para baixo, estando no topo, atualiza: baixa os calendários de novo e refaz
     * os avisos. A lista se atualiza sozinha quando cada calendário termina de baixar.
     */
    private fun configurarAtualizacao() {
        val puxar = findViewById<androidx.swiperefreshlayout.widget.SwipeRefreshLayout>(R.id.atualizarLista)
            ?: return

        puxar.setColorSchemeColors(getColor(R.color.azul_destaque))
        puxar.setProgressBackgroundColorSchemeColor(getColor(R.color.superficie))

        puxar.setOnRefreshListener {
            AgendadorDeAvisos.reagendarEmSegundoPlano(this)
            baixarCalendariosNovos()
            redesenharListaDepois()

            // Os downloads seguem em segundo plano; o indicador some depois de um instante.
            handlerRedesenho.postDelayed({ puxar.isRefreshing = false }, 1400)
        }
    }

    /** Botão de retorno ao início da lista virtualizada. */
    private fun configurarBotaoTopo() {
        val botao = findViewById<View>(R.id.btnTopo) ?: return

        botaoTopoVisivel = false
        mesNoTopo = -1
        val limite = emPx(240f)

        listaEtapas.clearOnScrollListeners()
        listaEtapas.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                mostrarBotaoTopo(
                    botao,
                    recyclerView.computeVerticalScrollOffset() > offsetInicialDaAncora + limite
                )
                atualizarMesDoTopo()
            }
        })

        listaEtapas.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> atualizarMesDoTopo() }
        findViewById<TextView>(R.id.mesTopo)?.typeface =
            android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD)
        botao.setOnClickListener {
            listaEtapas.smoothScrollToPosition(posicaoAncoraTopo)
        }
        botao.comEfeitoDeToque(escala = 0.88f)
    }

    /** Sobe e aparece ao rolar; desce e some ao voltar para perto do topo. */
    private fun mostrarBotaoTopo(botao: View, mostrar: Boolean) {
        if (mostrar == botaoTopoVisivel) return
        botaoTopoVisivel = mostrar

        botao.animate().cancel()
        val deslocamento = emPx(20f).toFloat()

        if (mostrar) {
            botao.alpha = 0f
            botao.translationY = deslocamento
            botao.visibility = View.VISIBLE
            botao.animate()
                .alpha(1f)
                .translationY(0f)
                .setStartDelay(0)
                .setDuration(220)
                .setInterpolator(DecelerateInterpolator())
                .start()
        } else {
            botao.animate()
                .alpha(0f)
                .translationY(deslocamento)
                .setStartDelay(0)
                .setDuration(160)
                .setInterpolator(AccelerateInterpolator())
                .withEndAction { botao.visibility = View.GONE }
                .start()
        }
    }

    private fun fimDaEtapa(etapa: Etapa): java.time.LocalDate =
        RegrasDeFiltro.fim(etapa, java.time.LocalDate.now())


    /** Abre a tela da etapa, de acordo com a categoria (usado pela lista). */
    private fun abrirEtapa(
        etapa: Etapa,
        nomeSessao: String? = null,
        inicioMs: Long = 0L
    ) {
        when (etapa.categoria) {
            "F1" -> abrirEventoF1PelaEtapa(etapa, nomeSessao, inicioMs)
            "F2" -> abrirEventoF2PelaEtapa(etapa, nomeSessao, inicioMs)
            "F3" -> abrirEventoF3PelaEtapa(etapa, nomeSessao, inicioMs)
            "F1 Academy" -> abrirEventoF1AcademyPelaEtapa(etapa, nomeSessao, inicioMs)
            "Formula E" -> abrirEventoFormulaEPelaEtapa(etapa, nomeSessao, inicioMs)
            "IndyCar" -> abrirEventoIndyCarPelaEtapa(etapa, nomeSessao, inicioMs)
            "MotoGP", "Moto2", "Moto3", "WEC" -> abrirEventoMotoPelaEtapa(etapa, nomeSessao, inicioMs)
            "NASCAR Cup Series" -> abrirEventoNascarPelaEtapa(etapa, NascarCupCalendarJson, NascarCupActivity::class.java, nomeSessao, inicioMs)
            "NASCAR O'Reilly Auto Parts Series" -> abrirEventoNascarPelaEtapa(etapa, NascarXfinityCalendarJson, NascarXfinityActivity::class.java, nomeSessao, inicioMs)
            "NASCAR Craftsman Truck Series" -> abrirEventoNascarPelaEtapa(etapa, NascarTruckCalendarJson, NascarTruckActivity::class.java, nomeSessao, inicioMs)
        }
    }

    /**
     * Procura a etapa nos dados locais fora da thread principal. Uma abertura mais recente
     * cancela a anterior; só o resultado da última solicitação pode navegar.
     */
    private fun <T : Any> carregarEtapaEmSegundoPlano(
        origem: String,
        carregar: () -> T?,
        aoConcluir: (T?) -> Unit
    ) {
        tarefaAberturaEtapa?.cancel(true)
        val geracao = ++geracaoAberturaEtapa

        tarefaAberturaEtapa = executorAberturaEtapa.submit {
            val resultado = runCatching(carregar)
            runOnUiThread {
                if (geracao != geracaoAberturaEtapa || isFinishing || isDestroyed) return@runOnUiThread
                tarefaAberturaEtapa = null
                resultado.exceptionOrNull()?.let {
                    registrarFalha("MainActivity.abrirEtapa.$origem", it)
                }
                aoConcluir(resultado.getOrNull())
            }
        }
    }

    private fun Intent.comAvisoSessao(nomeSessao: String?, inicioMs: Long): Intent = apply {
        if (!nomeSessao.isNullOrBlank() && inicioMs > 0L) {
            putExtra(AgendadorDeAvisos.EXTRA_NOME, nomeSessao)
            putExtra(AgendadorDeAvisos.EXTRA_INICIO_MS, inicioMs)
        }
    }

    /** Selo só com contorno e texto na cor informada (status das etapas). */
    private fun estilizarContorno(view: TextView, cor: Int) {
        view.setTextColor(cor)
        view.background = android.graphics.drawable.GradientDrawable().apply {
            setColor(android.graphics.Color.TRANSPARENT)
            cornerRadius = emPx(8f).toFloat()
            setStroke(emPx(1f).coerceAtLeast(1), cor)
        }
    }

    /** Selo preenchido na cor da categoria, com texto escuro (selo da categoria e botões). */
    private fun estilizarSeloPreenchido(view: TextView, cor: Int, raioDp: Float) {
        view.setTextColor(android.graphics.Color.parseColor("#0B0D0F"))
        view.background = android.graphics.drawable.GradientDrawable().apply {
            setColor(cor)
            cornerRadius = emPx(raioDp).toFloat()
        }
    }

    /** Cor de destaque da categoria; categorias fora da lista usam o verde padrão. */
    private fun corDaCategoria(categoria: String): Int =
        Categorias.info(categoria)?.let { android.graphics.Color.parseColor(it.cor) }
            ?: getColor(R.color.acento)

    /** Fundo do card com a faixa lateral na cor da categoria, colada na borda (ver [FundoDeCard]). */
    private fun estilizarCard(item: android.view.View, cor: Int) {
        item.background = FundoDeCard(
            corDaFaixa = cor,
            corInicial = ColorUtils.blendARGB(getColor(R.color.superficie), cor, 0.14f),
            corFinal = getColor(R.color.superficie),
            corDaBorda = getColor(R.color.borda_suave),
            raio = emPx(16f).toFloat(),
            larguraDaFaixa = emPx(4f).toFloat(),
            larguraDaBorda = emPx(1f).coerceAtLeast(1).toFloat()
        )
    }

    /** Mês mostrado agora na faixa azul (ano*12+mês); evita animar quando nada mudou. */
    private var mesNoTopo = -1

    /** "Novembro" em destaque e, fora do ano atual, o ano menor e mais claro ao lado. */
    private fun rotuloDoMes(data: java.time.LocalDate): CharSequence {
        val idiomaApp = Idioma.locale(this)
        val nome = data.month.getDisplayName(java.time.format.TextStyle.FULL, idiomaApp)
            .replaceFirstChar { it.titlecase(idiomaApp) }

        if (data.year == java.time.LocalDate.now().year) return nome

        val texto = android.text.SpannableString("$nome ${data.year}")
        val inicioDoAno = nome.length + 1
        texto.setSpan(
            android.text.style.RelativeSizeSpan(0.68f),
            inicioDoAno, texto.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        texto.setSpan(
            android.text.style.ForegroundColorSpan(android.graphics.Color.parseColor("#9FB4DC")),
            inicioDoAno, texto.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        return texto
    }

    /** Troca o mês da faixa azul: o antigo sobe e some, o novo sobe de baixo. */
    private fun mostrarMesNoTopo(data: java.time.LocalDate) {
        val rotulo = findViewById<TextView>(R.id.mesTopo) ?: return
        val chave = data.year * 12 + data.monthValue

        if (chave == mesNoTopo) return

        val primeiraVez = mesNoTopo == -1
        mesNoTopo = chave

        rotulo.animate().cancel()

        if (primeiraVez) {
            rotulo.text = rotuloDoMes(data)
            rotulo.alpha = 1f
            rotulo.translationY = 0f
            return
        }

        val deslocamento = emPx(10f).toFloat()
        rotulo.animate().alpha(0f).translationY(-deslocamento).setDuration(110).withEndAction {
            rotulo.text = rotuloDoMes(data)
            rotulo.translationY = deslocamento
            rotulo.animate().alpha(1f).translationY(0f).setDuration(200)
                .setInterpolator(DecelerateInterpolator()).start()
        }.start()
    }

    /**
     * Mês da faixa azul. Usa a posição do primeiro item visível, sem manter referências
     * a Views que o RecyclerView pode reciclar ou destruir.
     */
    private fun atualizarMesDoTopo() {
        val primeiraVisivel = layoutManagerEtapas.findFirstVisibleItemPosition()
        if (primeiraVisivel == RecyclerView.NO_POSITION) return

        val mes = marcadoresDeMes.lastOrNull { it.first <= primeiraVisivel }?.second
            ?: marcadoresDeMes.firstOrNull()?.second
            ?: return

        mostrarMesNoTopo(mes)
    }

    /** Cabeçalho de dia de corrida: "Dom, 08/11" à esquerda e, com várias corridas, quantas são. */
    private fun cabecalhoDia(
        dia: java.time.LocalDate,
        corridas: Int,
        hoje: java.time.LocalDate
    ): android.view.View {
        val linha = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(emPx(8f), emPx(10f), emPx(8f), emPx(6f))
        }

        val titulo = TextView(this).apply {
            val data = linhaDeData(dia, null, "")
            text = if (dia == hoje) "$data · ${getString(R.string.contador_hoje)}" else data
            setTextColor(getColor(R.color.texto_principal))
            textSize = 14f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        linha.addView(titulo)

        if (corridas > 1) {
            linha.addView(
                TextView(this).apply {
                    text = getString(R.string.corridas_no_dia, corridas)
                    setTextColor(getColor(R.color.texto_suave))
                    textSize = 12f
                    typeface = android.graphics.Typeface.DEFAULT_BOLD
                }
            )
        }

        return linha
    }

    /** Cabeçalho de mês, com uma linha fina separando do grupo anterior. */
    private fun cabecalhoMes(data: java.time.LocalDate, primeiro: Boolean): android.view.View {
        // O nome do mês fica na faixa azul; aqui só um respiro e uma linha fina entre os meses.
        val coluna = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        if (!primeiro) {
            coluna.addView(
                android.view.View(this).apply {
                    setBackgroundColor(getColor(R.color.borda_suave))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        emPx(1f).coerceAtLeast(1)
                    ).apply { topMargin = emPx(8f); bottomMargin = emPx(8f) }
                }
            )
        } else {
            coluna.addView(
                android.view.View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        emPx(6f)
                    )
                }
            )
        }

        return coluna
    }

    /** Nome do evento (ex.: "GP da Austrália"), ou vazio quando não há um conhecido. */
    private fun nomeDoEvento(etapa: Etapa): String =
        Idioma.evento(
            this,
            etapa.nomeEvento.ifBlank {
                NomesDeEventos.nome(
                    etapa.categoria, etapa.circuito, etapa.circuitId, etapa.pais
                ).orEmpty()
            }
        )

    /** País ou cidade no idioma do app (em inglês, traduz os nomes em português). */
    private fun lugarExibido(nome: String): String =
        if (Idioma.ingles(this)) TraducaoDeNomes.lugar(nome) else nome

    /** Texto do status; os códigos em português continuam sendo usados só na lógica. */
    private fun textoDoStatus(codigo: String): String =
        when (codigo) {
            "FINALIZADA" -> getString(R.string.status_finalizada)
            "PRÓXIMA" -> getString(R.string.status_proxima)
            "EM ANDAMENTO" -> getString(R.string.status_em_andamento)
            else -> getString(R.string.status_agendada)
        }

    /**
     * "Cidade, País". Sem nome de evento conhecido, mantém só o circuito, como antes, porque
     * nesse caso o país é que aparece como título.
     */
    private fun localDaEtapa(etapa: Etapa, nomeEvento: String): String {
        if (nomeEvento.isBlank()) return lugarExibido(etapa.circuito)

        val cidade = etapa.local.ifBlank { etapa.circuito }
        return "${lugarExibido(cidade)}, ${lugarExibido(etapa.pais)}"
    }

    /**
     * Prepara filtros, associação de sessões e próxima etapa fora da thread da interface.
     * A montagem das Views continua no UI thread, mas a parte de maior varredura não bloqueia
     * animações nem o toque nos filtros.
     */
    private fun mostrarEtapas() {
        // Captura referências no UI thread, mas deixa o cálculo de término por sessão no
        // executor. Essa etapa também era recalculada sincronamente após uma nova coleta.
        val origem = origemDasEtapas()
        val etapasCacheadas = etapasCacheadasSeValidas()
        val etapasBase = if (etapasCacheadas == null) etapasSemFim() else emptyList()
        val filtrosDaLista = filtros
        val sessoesDaLista = sessoes
        val hoje = java.time.LocalDate.now()
        val geracao = ++geracaoPreparacaoLista

        tarefaPreparacaoLista?.cancel(true)
        tarefaPreparacaoLista = ExecutoresDoApp.calculo.submit {
            // Se a preparação visual falhar, o resultado funcional (filtros + horários) já
            // calculado continua disponível para renderizar os cards em modo simplificado.
            var resultadoCalculado: RegrasDeFiltro.ResultadoAplicacao? = null
            var filtrosCalculados = filtrosDaLista
            try {
                val etapas = etapasCacheadas
                    ?: RegrasDeFiltro.comFimPorHorario(etapasBase, sessoesDaLista)
                RegrasDeFiltro.verificarInterrupcao()
                val filtrosPreparados = RegrasDeFiltro.podar(etapas, filtrosDaLista, hoje)
                filtrosCalculados = filtrosPreparados
                RegrasDeFiltro.verificarInterrupcao()
                val resultado = RegrasDeFiltro.aplicarComSessoes(
                    etapas, filtrosPreparados, hoje, sessoesDaLista
                )
                resultadoCalculado = resultado
                RegrasDeFiltro.verificarInterrupcao()
                val proximas = proximasPorCategoria(etapas, hoje)
                RegrasDeFiltro.verificarInterrupcao()
                val preparacaoVisual = prepararLinhasDaLista(resultado, hoje, proximas)
                RegrasDeFiltro.verificarInterrupcao()

                runOnUiThread {
                    if (
                        geracao != geracaoPreparacaoLista ||
                        isFinishing || isDestroyed ||
                        categoriaAtual.isNotEmpty()
                    ) return@runOnUiThread

                    // Não publica resultado calculado com uma mistura de fontes antigas e novas.
                    val origemAtual = origemDasEtapas()
                    if (!origem.indices.all { origem[it] === origemAtual[it] }) {
                        mostrarEtapas()
                        return@runOnUiThread
                    }

                    cacheDeTodasEtapas = etapas
                    origemDoCache = origem
                    tarefaPreparacaoLista = null
                    if (filtros != filtrosPreparados) {
                        filtros = filtrosPreparados
                        atualizarBotaoFiltro()
                        atualizarBarraDeFinalizadas()
                    }
                    renderizarEtapas(resultado, hoje, preparacaoVisual)
                    processarAvisoPendente()
                }
            } catch (e: java.util.concurrent.CancellationException) {
                // Uma preparação substituída por outra não é uma falha.
                Thread.currentThread().interrupt()
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
            } catch (e: Exception) {
                // Future.submit guarda exceções e não as envia ao Logcat. Sem este limite,
                // uma falha em filtros/ordenação/preparação pode deixar a lista vazia sem pista.
                registrarFalha("MainActivity.mostrarEtapas", e)

                val etapasDeSeguranca = etapasCacheadas
                    ?: RegrasDeFiltro.comFimPorHorario(etapasBase, sessoesDaLista)

                // Primeiro reaproveita o resultado real, inclusive a associação das sessões.
                // Isso impede que uma falha apenas visual remova os filtros e os horários da corrida.
                val resultadoDeSeguranca = resultadoCalculado ?: runCatching {
                    RegrasDeFiltro.aplicarComSessoes(
                        etapasDeSeguranca, filtrosCalculados, hoje, sessoesDaLista
                    )
                }.getOrElse { erroDoFiltro ->
                    registrarFalha("MainActivity.fallbackFiltros", erroDoFiltro)
                    // Última proteção: aplica os critérios básicos sem depender do pipeline que falhou.
                    val filtradas = etapasDeSeguranca.filter { etapa ->
                        val categoriaCorresponde = filtrosCalculados.categoria.isBlank() ||
                            Formatacao.normalizar(etapa.categoria) ==
                                Formatacao.normalizar(filtrosCalculados.categoria)
                        val favoritaCorresponde = filtrosCalculados.categoriasFavoritas.isEmpty() ||
                            Formatacao.normalizar(etapa.categoria) in filtrosCalculados.categoriasFavoritas
                        val paisCorresponde = filtrosCalculados.paises.isEmpty() ||
                            etapa.pais in filtrosCalculados.paises
                        val mesCorresponde = filtrosCalculados.meses.isEmpty() ||
                            RegrasDeFiltro.mesesDaEtapa(etapa).any { it in filtrosCalculados.meses }
                        val naoFinalizada = filtrosCalculados.mostrarFinalizadas ||
                            !runCatching { RegrasDeFiltro.finalizada(etapa, hoje) }.getOrDefault(false)
                        categoriaCorresponde && favoritaCorresponde &&
                            paisCorresponde && mesCorresponde && naoFinalizada
                    }
                    RegrasDeFiltro.ResultadoAplicacao(filtradas, emptyMap(), emptyMap())
                }

                val primeiraAtiva = resultadoDeSeguranca.etapas.indexOfFirst {
                    !runCatching { RegrasDeFiltro.finalizada(it, hoje) }.getOrDefault(false)
                }.let { if (it < 0) 0 else it }
                val visualDeSeguranca = PreparacaoVisualDaLista(
                    linhas = resultadoDeSeguranca.etapas.map { LinhaDaLista(it, null) },
                    primeiraAtiva = primeiraAtiva,
                    ancora = 0,
                    marcadoresDeMes = emptyList(),
                    statusPorEtapa = resultadoDeSeguranca.etapas.associateWith { "AGENDADA" }
                )

                runOnUiThread {
                    if (
                        geracao != geracaoPreparacaoLista ||
                        isFinishing || isDestroyed ||
                        categoriaAtual.isNotEmpty()
                    ) return@runOnUiThread

                    val origemAtual = origemDasEtapas()
                    if (!origem.indices.all { origem[it] === origemAtual[it] }) {
                        mostrarEtapas()
                        return@runOnUiThread
                    }

                    tarefaPreparacaoLista = null
                    if (filtros != filtrosCalculados) {
                        filtros = filtrosCalculados
                        atualizarBotaoFiltro()
                        atualizarBarraDeFinalizadas()
                    }
                    renderizarEtapas(resultadoDeSeguranca, hoje, visualDeSeguranca)
                    // Não marca a preparação como concluída: o próximo redesenho tenta reconstruir
                    // cabeçalhos/status completos, sem esconder as etapas já filtradas.
                    listaPrincipalPrecisaAtualizar = true
                }
            }
        }
    }

    /**
     * Prepara a estrutura visual em segundo plano. Só manipula dados; criação de Views,
     * recursos e atualização do RecyclerView permanecem na UI thread.
     */
    private fun prepararLinhasDaLista(
        resultado: RegrasDeFiltro.ResultadoAplicacao,
        hoje: java.time.LocalDate,
        proximas: Map<String, Etapa>
    ): PreparacaoVisualDaLista {
        val etapasOrdenadas = resultado.etapas
        if (etapasOrdenadas.isEmpty()) {
            return PreparacaoVisualDaLista(emptyList(), -1, 0, emptyList(), emptyMap())
        }

        val zonaDaLista = java.time.ZoneId.systemDefault()
        RegrasDeFiltro.verificarInterrupcao()
        val diasDasCorridas = etapasOrdenadas.associateWith { etapa ->
            resultado.ultimasSessoes[etapa]?.atZone(zonaDaLista)?.toLocalDate()
                ?: parseDataSegura(etapa.dataFim)
                ?: parseDataSegura(etapa.dataInicio)
        }
        RegrasDeFiltro.verificarInterrupcao()
        val etapasPorCorrida = etapasOrdenadas.sortedBy { etapa ->
            resultado.ultimasSessoes[etapa]
                ?: diasDasCorridas[etapa]?.atStartOfDay(zonaDaLista)?.toInstant()
                ?: java.time.Instant.MAX
        }
        RegrasDeFiltro.verificarInterrupcao()
        val corridasPorDia = etapasPorCorrida.groupingBy { diasDasCorridas[it] }.eachCount()

        val linhas = ArrayList<LinhaDaLista>()
        var mesAnterior = -1
        var diaAnterior: java.time.LocalDate? = null
        var primeiraAtiva = -1

        for (etapa in etapasPorCorrida) {
            RegrasDeFiltro.verificarInterrupcao()
            val diaItem = diasDasCorridas[etapa]
            if (diaItem != null) {
                val chaveMes = diaItem.year * 12 + diaItem.monthValue
                if (chaveMes != mesAnterior) {
                    linhas.add(LinhaDaLista(null, diaItem))
                    mesAnterior = chaveMes
                }
                if (diaItem != diaAnterior) {
                    linhas.add(LinhaDaLista(null, null, diaItem, corridasPorDia[diaItem] ?: 1))
                    diaAnterior = diaItem
                }
            }

            if (primeiraAtiva < 0 && !RegrasDeFiltro.finalizada(etapa, hoje)) {
                primeiraAtiva = linhas.size
            }
            linhas.add(LinhaDaLista(etapa, null))
        }

        var ancora = if (primeiraAtiva > 0) primeiraAtiva else 0
        while (ancora > 0 && (linhas[ancora].etapa != null || linhas[ancora].dia != null)) {
            RegrasDeFiltro.verificarInterrupcao()
            ancora--
        }
        if (linhas[ancora].etapa != null) ancora = maxOf(primeiraAtiva, 0)

        val marcadores = linhas.mapIndexedNotNull { indice, linha ->
            linha.mes?.let { indice to it }
        }
        val status = HashMap<Etapa, String>(etapasOrdenadas.size)
        for (etapa in etapasOrdenadas) {
            RegrasDeFiltro.verificarInterrupcao()
            status[etapa] = statusEtapa(etapa, hoje, proximas, resultado.primeirasSessoes)
        }
        return PreparacaoVisualDaLista(linhas, primeiraAtiva, ancora, marcadores, status)
    }

    /** Cria as Views dos itens e atualiza o RecyclerView na UI thread. */
    private fun renderizarEtapas(
        resultadoFiltro: RegrasDeFiltro.ResultadoAplicacao,
        hoje: java.time.LocalDate,
        preparacao: PreparacaoVisualDaLista
    ) {
        listaPrincipalPrecisaAtualizar = false
        dataDaUltimaLista = hoje
        instanteDaUltimaLista = System.currentTimeMillis()

        val etapasOrdenadas = resultadoFiltro.etapas
        primeirasSessoesDaLista = resultadoFiltro.primeirasSessoes
        ultimasSessoesDaLista = resultadoFiltro.ultimasSessoes

        if (etapasOrdenadas.isEmpty()) {
            marcadoresDeMes = emptyList()
            posicaoAncoraTopo = 0
            offsetInicialDaAncora = 0
            if (carregandoCalendarios) {
                adaptadorEtapas.substituir(emptyList())
                return
            }

            adaptadorEtapas.substituir(
                listOf(
                    DetalheListaAdapter.Item(criar = { contexto ->
                        TextView(contexto).apply {
                            text = getString(R.string.lista_vazia)
                            setTextColor(getColor(R.color.texto_suave))
                            textSize = 15f
                            gravity = android.view.Gravity.CENTER
                            setPadding(0, emPx(64f), 0, emPx(64f))
                        }
                    })
                )
            )
            return
        }

        val linhas = preparacao.linhas
        val ancora = preparacao.ancora
        posicaoAncoraTopo = ancora
        marcadoresDeMes = preparacao.marcadoresDeMes
        val itens = ArrayList<DetalheListaAdapter.Item>(linhas.size)

        linhas.forEachIndexed { indice, linha ->
            val etapa = linha.etapa
            when {
                etapa != null -> {
                    val status = preparacao.statusPorEtapa[etapa] ?: "AGENDADA"
                    val destaque = indice == preparacao.primeiraAtiva
                    val primeiraSessao = resultadoFiltro.primeirasSessoes[etapa]
                    val ultimaSessao = resultadoFiltro.ultimasSessoes[etapa]
                    itens += DetalheListaAdapter.Item(
                        criar = { contexto ->
                            LayoutInflater.from(contexto).inflate(R.layout.item_etapa, listaEtapas, false)
                        },
                        atualizar = { view -> atualizarCard(view, etapa, status, hoje, destaque) },
                        chave = "etapa:${etapa.categoria}:${etapa.dataInicio}:${etapa.dataFim}:${etapa.circuito}:${etapa.nomeEvento}",
                        conteudo = listOf(etapa, status, hoje, destaque, primeiraSessao, ultimaSessao)
                    )
                }
                linha.dia != null -> {
                    val dia = linha.dia
                    val corridas = linha.corridas
                    itens += DetalheListaAdapter.Item(
                        criar = { _ -> cabecalhoDia(dia, corridas, hoje) },
                        chave = "dia:$dia",
                        conteudo = listOf(corridas, hoje)
                    )
                }
                linha.mes != null -> {
                    val mes = linha.mes
                    val primeiro = indice == 0
                    itens += DetalheListaAdapter.Item(
                        criar = { _ -> cabecalhoMes(mes, primeiro) },
                        chave = "mes:$mes",
                        conteudo = primeiro
                    )
                }
            }
        }

        adaptadorEtapas.substituir(itens)
        layoutManagerEtapas.scrollToPositionWithOffset(ancora, 0)
        listaEtapas.post {
            offsetInicialDaAncora = listaEtapas.computeVerticalScrollOffset()
            atualizarMesDoTopo()
        }
    }

    /** "Sex, 23/10 · 15:30": dia da semana, data e, se houver, o horário da sessão. */
    private fun linhaDeData(
        data: java.time.LocalDate?,
        horario: String?,
        textoOriginal: String
    ): String {
        if (data == null) return textoOriginal

        val linha = "${FormatadorDeData.diaDaSemana(data, Idioma.locale(this))}, " +
            PreferenciasDeData.curta(this, data)

        return if (horario != null) "$linha · $horario" else linha
    }

    /** "HOJE", "3 DIAS", "1 SEMANA", "2 MESES": quanto falta para a etapa começar. */
    private fun textoDaContagem(inicio: java.time.LocalDate, hoje: java.time.LocalDate): String =
        TextoDeContagem.de(this, inicio, hoje)

    /** Atualiza um card já inflado; o RecyclerView pode reaproveitar a mesma View. */
    private fun atualizarCard(
        item: View,
        etapa: Etapa,
        status: String,
        hoje: java.time.LocalDate,
        destaque: Boolean = false
    ) {
        val nomeBase = item.findViewById<TextView>(R.id.itemPais)
        val circuitoBase = item.findViewById<TextView>(R.id.itemCircuito)
        val dataBase = item.findViewById<TextView>(R.id.itemData)
        nomeBase.textSize = 15f
        circuitoBase.textSize = 12f
        dataBase.textSize = 12f
        (dataBase.layoutParams as? LinearLayout.LayoutParams)?.topMargin = emPx(3f)

        // Categoria: selo preenchido na cor dela, acima do nome
        val corItem = corDaCategoria(etapa.categoria)
        val chipCategoria = item.findViewById<TextView>(R.id.itemCategoria)
        chipCategoria.text = Categorias.rotuloDoSelo(etapa.categoria)
        estilizarSeloPreenchido(chipCategoria, corItem, 7f)
        estilizarCard(item, corItem)

        val nomeEvento = nomeDoEvento(etapa)
        item.findViewById<TextView>(R.id.itemPais).text = nomeEvento.ifBlank { lugarExibido(etapa.pais) }
        item.findViewById<TextView>(R.id.itemCircuito).text = localDaEtapa(etapa, nomeEvento)

        // Uma linha só: a corrida (última sessão da etapa), com dia da semana, data e horário no
        // fuso do aparelho. Os treinos ficam para a tela de detalhes. Sem horários conhecidos,
        // valem as datas da etapa (começo e, se houver, fim).
        val zona = java.time.ZoneId.systemDefault()
        val usa24 = Hora.usa24Horas(this)
        val primeira = primeirasSessoesDaLista[etapa]?.atZone(zona)
        val ultima = ultimasSessoesDaLista[etapa]?.atZone(zona)

        val inicioDaEtapa = primeira?.toLocalDate() ?: parseDataSegura(etapa.dataInicio)

        val textoDaData: String
        val dataCompleta: String
        val textoDoFim: String?

        if (ultima != null) {
            val idiomaDoApp = Idioma.locale(this)
            val rotulo = getString(R.string.sessao_corrida)
                .lowercase(idiomaDoApp)
                .replaceFirstChar { it.titlecase(idiomaDoApp) }

            // O dia já está no cabeçalho do grupo: o card mostra só "Corrida · 21:30".
            val horaDaCorrida = Hora.formatar(ultima.hour, ultima.minute, usa24)
            textoDaData = "$rotulo · $horaDaCorrida"
            dataCompleta = linhaDeData(ultima.toLocalDate(), horaDaCorrida, etapa.data)
            textoDoFim = null
        } else {
            textoDaData = linhaDeData(inicioDaEtapa, null, etapa.data)
            dataCompleta = textoDaData

            val fim = parseDataSegura(etapa.dataFim)
            textoDoFim = if (fim != null && inicioDaEtapa != null && fim.isAfter(inicioDaEtapa)) {
                linhaDeData(fim, null, "")
            } else {
                null
            }
        }

        item.findViewById<TextView>(R.id.itemData).text = textoDaData

        // Próxima corrida: nome e horário maiores, para ser a primeira coisa que se lê.
        if (destaque) {
            item.findViewById<TextView>(R.id.itemPais).textSize = 21f
            item.findViewById<TextView>(R.id.itemCircuito).textSize = 14f
            item.findViewById<TextView>(R.id.itemData).apply {
                textSize = 17f
                (layoutParams as? LinearLayout.LayoutParams)?.topMargin = emPx(10f)
            }
        }

        val itemDataFim = item.findViewById<TextView>(R.id.itemDataFim)
        if (textoDoFim != null) {
            itemDataFim.text = textoDoFim
            itemDataFim.visibility = View.VISIBLE
        } else {
            itemDataFim.visibility = View.GONE
        }

        // Quanto falta para começar (a próxima etapa vem preenchida); ao vivo e finalizada têm texto próprio.
        val textoStatus = when (status) {
            "PRÓXIMA", "AGENDADA" ->
                inicioDaEtapa?.let { textoDaContagem(it, hoje) }.orEmpty()
            else -> textoDoStatus(status)
        }

        val itemStatus = item.findViewById<TextView>(R.id.itemStatus)
        if (textoStatus.isEmpty()) {
            itemStatus.visibility = View.GONE
        } else {
            itemStatus.text = textoStatus
            itemStatus.visibility = View.VISIBLE
        }

        // Próxima e em andamento: selo preenchido na cor da categoria
        when (status) {
            "PRÓXIMA", "EM ANDAMENTO" -> {
                estilizarSeloPreenchido(itemStatus, corItem, 8f)
            }
            "FINALIZADA" -> {
                estilizarContorno(itemStatus, getColor(R.color.texto_suave))
            }
            else -> {
                estilizarContorno(itemStatus, getColor(R.color.status_azul))
            }
        }

        // Etapas finalizadas (só aparecem se o usuário pedir nos filtros) ficam apagadas.
        item.alpha = if (status == "FINALIZADA") 0.45f else 1f

        item.contentDescription =
            "${etapa.categoria}, ${nomeEvento.ifBlank { lugarExibido(etapa.pais) }}, " +
                "${localDaEtapa(etapa, nomeEvento)}, $dataCompleta, ${textoDoFim.orEmpty()}, $textoStatus"

        item.setOnClickListener { abrirEtapa(etapa) }
        item.comEfeitoDeToque(escala = 0.97f)
    }

    private fun statusEtapa(
        etapa: Etapa,
        hoje: java.time.LocalDate,
        proximas: Map<String, Etapa>,
        primeirasSessoes: Map<Etapa, java.time.Instant> = primeirasSessoesDaLista
    ): String {
        val inicioEtapa = parseDataSegura(etapa.dataInicio) ?: return "AGENDADA"

        if (RegrasDeFiltro.finalizada(etapa, hoje)) {
            return "FINALIZADA"
        }

        // Em andamento só quando a primeira sessão começa; no primeiro dia, antes disso, ainda
        // é "por vir". Sem horários conhecidos, vale o primeiro dia da etapa.
        val primeira = primeirasSessoes[etapa]
        val comecou = if (primeira != null) {
            !java.time.Instant.now().isBefore(primeira)
        } else {
            !inicioEtapa.isAfter(hoje)
        }

        if (comecou) {
            return "EM ANDAMENTO"
        }

        return if (proximas[etapa.categoria] == etapa) "PRÓXIMA" else "AGENDADA"
    }

    /** A primeira etapa ainda não finalizada de cada categoria, calculada fora da UI thread. */
    private fun proximasPorCategoria(
        etapas: List<Etapa>,
        hoje: java.time.LocalDate
    ): Map<String, Etapa> {
        val proximas = HashMap<String, Etapa>()

        for (etapa in etapas) {
            RegrasDeFiltro.verificarInterrupcao()
            if (etapa.categoria !in proximas && !RegrasDeFiltro.finalizada(etapa, hoje)) {
                proximas[etapa.categoria] = etapa
            }
        }

        return proximas
    }

    private fun abrirCategoria(categoria: String) {
        categoriaAtual = categoria

        setContentView(R.layout.activity_category)
        aplicarInsetsDasBarras()
        definirCorDaJanela(android.graphics.Color.BLACK)
        animarEntrada()

        val titulo = findViewById<TextView>(R.id.categoryTitle)
        val calendario = findViewById<TextView>(R.id.fullCalendarButton)
        val voltar = findViewById<android.view.View>(R.id.backButton)
        val cartaoCategoria = findViewById<LinearLayout>(R.id.categoryInfoCard)
        val rotuloCategoria = findViewById<TextView>(R.id.categoryEyebrow)
        val tituloCalendario = findViewById<TextView>(R.id.calendarSectionTitle)

        titulo.text = when (categoria) {
            "F1" -> getString(R.string.formula_1)
            "F2" -> getString(R.string.formula_2)
            "F3" -> getString(R.string.formula_3)
            "F1 Academy" -> getString(R.string.f1_academy)
            "IndyCar" -> "INDYCAR"
            "MotoGP" -> "MOTOGP"
            "Moto2" -> "MOTO2"
            "Moto3" -> "MOTO3"
            "WEC" -> "WEC"
            "NASCAR Cup Series" -> getString(R.string.nascar_cup)
            "NASCAR O'Reilly Auto Parts Series" -> getString(R.string.nascar_xfinity)
            "NASCAR Craftsman Truck Series" -> getString(R.string.nascar_truck)
            else -> getString(R.string.formula_e)
        }

        val rotuloTemporada = findViewById<TextView>(R.id.categorySeasonLabel)
        val anosTemporada = etapasSemFim()
            .filter { it.categoria == categoria }
            .mapNotNull { parseDataSegura(it.dataInicio)?.year }
            .distinct()
            .sorted()
        val temporadaTexto = when {
            anosTemporada.isEmpty() -> java.time.LocalDate.now().year.toString()
            anosTemporada.size == 1 -> anosTemporada.first().toString()
            else -> anosTemporada.first().toString() + "/" +
                anosTemporada.drop(1).joinToString("/") {
                    (it % 100).toString().padStart(2, '0')
                }
        }
        rotuloTemporada.text = getString(R.string.temporada, temporadaTexto)

        // Todas as categorias usam a identidade visual padrão verde fluorescente.
        val corCategoria = android.graphics.Color.rgb(57, 255, 20)

        findViewById<android.view.View>(R.id.categoryAccentLine)
            .setBackgroundColor(corCategoria)
        rotuloCategoria.setTextColor(corCategoria)
        tituloCalendario.setTextColor(corCategoria)
        cartaoCategoria.background = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.RECTANGLE
            setColor(android.graphics.Color.BLACK)
            cornerRadius = 8f * resources.displayMetrics.density
            setStroke(
                (1 * resources.displayMetrics.density).toInt().coerceAtLeast(1),
                android.graphics.Color.argb(
                    150,
                    android.graphics.Color.red(corCategoria),
                    android.graphics.Color.green(corCategoria),
                    android.graphics.Color.blue(corCategoria)
                )
            )
        }
        calendario.setTextColor(corCategoria)
        calendario.background = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.RECTANGLE
            setColor(android.graphics.Color.BLACK)
            cornerRadius = 8f * resources.displayMetrics.density
            setStroke(
                (2 * resources.displayMetrics.density).toInt().coerceAtLeast(1),
                corCategoria
            )
        }

        voltar.setOnClickListener {
            categoriaAtual = ""
            mostrarMenu()
            overridePendingTransition(
                R.anim.slide_in_left,
                R.anim.slide_out_right
            )
        }

        calendario.setOnClickListener {
            when (categoriaAtual) {
                "F1" -> {
                    NavegacaoInterna.abrir(this, Intent(this, F1CalendarActivity::class.java))
                }

                "F2" -> {
                    NavegacaoInterna.abrir(this, Intent(this, F2CalendarActivity::class.java))
                }

                "F3" -> {
                    NavegacaoInterna.abrir(this, Intent(this, F3CalendarActivity::class.java))
                }

                "F1 Academy" -> {
                    NavegacaoInterna.abrir(this, Intent(this, F1AcademyCalendarActivity::class.java))
                }

                "Formula E" -> {
                    NavegacaoInterna.abrir(this, Intent(this, FormulaECalendarActivity::class.java))
                }

                "IndyCar" -> {
                    NavegacaoInterna.abrir(this, Intent(this, IndyCarCalendarActivity::class.java))
                }

                "MotoGP", "Moto2", "Moto3", "WEC" -> {
                    NavegacaoInterna.abrir(this, 
                        Intent(this, MotoCalendarActivity::class.java)
                            .putExtra(ClasseMoto.EXTRA, categoriaAtual)
                    )
                }

                "NASCAR Cup Series" -> abrirCalendarioNascar(NascarCupCalendarActivity::class.java)
                "NASCAR O'Reilly Auto Parts Series" -> abrirCalendarioNascar(NascarXfinityCalendarActivity::class.java)
                "NASCAR Craftsman Truck Series" -> abrirCalendarioNascar(NascarTruckCalendarActivity::class.java)

                else -> {
                    // Categoria sem calendário.
                }
            }
        }
    }

    private fun abrirCalendarioNascar(tela: Class<out android.app.Activity>) {
        NavegacaoInterna.abrir(this, Intent(this, tela))
    }

    private fun abrirEventoNascarPelaEtapa(
        etapa: Etapa,
        calendario: CalendarioFormulaJunior,
        tela: Class<out android.app.Activity>,
        nomeSessao: String? = null,
        inicioMs: Long = 0L
    ) {
        carregarEtapaEmSegundoPlano(etapa.categoria, {
            val eventos = calendario.carregar(applicationContext)
                .filter { it.circuito.equals(etapa.circuito, ignoreCase = true) }
            eventos.firstOrNull { mesmaData(it.inicio, etapa) } ?: eventos.firstOrNull()
        }) { evento ->
            if (evento == null) {
                abrirCategoria(etapa.categoria)
            } else {
                NavegacaoInterna.abrir(
                    this,
                    Intent(this, tela)
                        .putExtra("ETAPA", evento.etapa)
                        .comAvisoSessao(nomeSessao, inicioMs)
                )
            }
        }
    }

    private fun abrirEventoF1PelaEtapa(etapa: Etapa, nomeSessao: String?, inicioMs: Long) {
        val dataCorrida = fimDaEtapa(etapa).toString()
        val localizacao = JSONObject().apply {
            put("locality", etapa.circuito)
            put("country", etapa.pais)
        }
        val circuito = JSONObject().apply {
            put("circuitId", etapa.circuitId)
            put("circuitName", etapa.circuito)
            put("Location", localizacao)
        }
        val corrida = JSONObject().apply {
            put("season", dataCorrida.take(4))
            put("raceName", etapa.circuito + " Grand Prix")
            put("date", dataCorrida)
            put("Circuit", circuito)
        }

        val intent = Intent(this, F1Activity::class.java)
        intent.putExtra("CIRCUIT_ID_F1", etapa.circuitId)
        intent.putExtra("RACE", corrida.toString())
        intent.comAvisoSessao(nomeSessao, inicioMs)
        NavegacaoInterna.abrir(this, intent)
    }

    /** O início do evento (dd/MM/yyyy) é o mesmo da etapa (yyyy-MM-dd)? Desempata circuitos repetidos. */
    private fun mesmaData(inicio: String, etapa: Etapa): Boolean =
        runCatching {
            java.time.LocalDate.parse(inicio, DateTimeFormatter.ofPattern("dd/MM/uuuu")).toString() == etapa.dataInicio
        }.getOrDefault(false)

    private fun abrirEventoF2PelaEtapa(etapa: Etapa, nomeSessao: String?, inicioMs: Long) {
        carregarEtapaEmSegundoPlano("F2", {
            val doCircuito = F2CalendarJson.carregar(applicationContext)
                .filter { it.circuito.equals(etapa.circuito, ignoreCase = true) }
            doCircuito.firstOrNull { mesmaData(it.inicio, etapa) } ?: doCircuito.firstOrNull()
        }) { encontrado ->
            if (encontrado != null) {
                abrirEventoF2Item(encontrado, nomeSessao, inicioMs)
            } else {
                abrirCategoria("F2")
            }
        }
    }

    private fun abrirEventoF2Item(evento: F2Event, nomeSessao: String?, inicioMs: Long) {
        val intent = Intent(this, F2Activity::class.java)
        intent.putExtra("ETAPA", evento.etapa)
        intent.comAvisoSessao(nomeSessao, inicioMs)
        NavegacaoInterna.abrir(this, intent)
    }

    private fun abrirEventoMotoPelaEtapa(etapa: Etapa, nomeSessao: String?, inicioMs: Long) {
        val classe = ClasseMoto.porRotulo(etapa.categoria) ?: return

        carregarEtapaEmSegundoPlano(classe.rotulo, {
            val doCircuito = MotoCalendarJson.carregar(applicationContext, classe)
                .filter { it.circuito.equals(etapa.circuito, ignoreCase = true) }
            doCircuito.firstOrNull { mesmaData(it.inicio, etapa) } ?: doCircuito.firstOrNull()
        }) { encontrado ->
            if (encontrado != null) {
                val intent = Intent(this, MotoActivity::class.java)
                intent.putExtra(ClasseMoto.EXTRA, classe.rotulo)
                intent.putExtra("ETAPA", encontrado.etapa)
                intent.comAvisoSessao(nomeSessao, inicioMs)
                NavegacaoInterna.abrir(this, intent)
            } else {
                abrirCategoria(classe.rotulo)
            }
        }
    }

    private fun abrirEventoF3PelaEtapa(etapa: Etapa, nomeSessao: String?, inicioMs: Long) {
        carregarEtapaEmSegundoPlano("F3", {
            val doCircuito = F3CalendarJson.carregar(applicationContext)
                .filter { it.circuito.equals(etapa.circuito, ignoreCase = true) }
            doCircuito.firstOrNull { mesmaData(it.inicio, etapa) } ?: doCircuito.firstOrNull()
        }) { encontrado ->
            if (encontrado != null) {
                abrirEventoF3Item(encontrado, nomeSessao, inicioMs)
            } else {
                abrirCategoria("F3")
            }
        }
    }

    private fun abrirEventoF1AcademyPelaEtapa(etapa: Etapa, nomeSessao: String?, inicioMs: Long) {
        carregarEtapaEmSegundoPlano("F1 Academy", {
            val doCircuito = F1AcademyCalendarJson.carregar(applicationContext)
                .filter { it.circuito.equals(etapa.circuito, ignoreCase = true) }
            doCircuito.firstOrNull { mesmaData(it.inicio, etapa) } ?: doCircuito.firstOrNull()
        }) { encontrado ->
            if (encontrado != null) {
                val intent = Intent(this, F1AcademyActivity::class.java)
                intent.putExtra("ETAPA", encontrado.etapa)
                intent.comAvisoSessao(nomeSessao, inicioMs)
                NavegacaoInterna.abrir(this, intent)
            } else {
                abrirCategoria("F1 Academy")
            }
        }
    }

    private fun abrirEventoF3Item(evento: F3Event, nomeSessao: String?, inicioMs: Long) {
        val intent = Intent(this, F3Activity::class.java)
        intent.putExtra("ETAPA", evento.etapa)
        intent.comAvisoSessao(nomeSessao, inicioMs)
        NavegacaoInterna.abrir(this, intent)
    }

    private fun abrirEventoFormulaEPelaEtapa(etapa: Etapa, nomeSessao: String?, inicioMs: Long) {
        carregarEtapaEmSegundoPlano("Formula E", {
            val doCircuito = FormulaECalendarJson.carregar(applicationContext)
                .filter { it.circuito.equals(etapa.circuito, ignoreCase = true) }
            doCircuito.firstOrNull { mesmaData(it.inicio, etapa) } ?: doCircuito.firstOrNull()
        }) { encontrado ->
            if (encontrado != null) {
                abrirEventoFormulaEItem(encontrado, nomeSessao, inicioMs)
            } else {
                abrirCategoria("Formula E")
            }
        }
    }

    private fun abrirEventoFormulaEItem(evento: FormulaEEvent, nomeSessao: String?, inicioMs: Long) {
        val intent = Intent(this, FormulaEActivity::class.java)
        intent.putExtra("ETAPA", evento.etapa)
        intent.comAvisoSessao(nomeSessao, inicioMs)
        NavegacaoInterna.abrir(this, intent)
    }

    private fun abrirEventoIndyCarPelaEtapa(etapa: Etapa, nomeSessao: String?, inicioMs: Long) {
        carregarEtapaEmSegundoPlano("IndyCar", {
            val eventos = IndyCarCalendarJson.carregar(applicationContext)
            val formato = DateTimeFormatter.ofPattern("dd/MM/yyyy")
            var encontrado: IndyCarEvent? = null

            for (item in eventos) {
                try {
                    val inicioIso = java.time.LocalDate.parse(item.inicio, formato).toString()
                    if (
                        item.circuito.equals(etapa.circuito, ignoreCase = true) &&
                        inicioIso == etapa.dataInicio
                    ) {
                        encontrado = item
                        break
                    }
                } catch (e: Exception) {
                    registrarDescarte("MainActivity.abrirEventoIndyCarPelaEtapa", e)
                }
            }

            encontrado ?: eventos.firstOrNull {
                it.circuito.equals(etapa.circuito, ignoreCase = true)
            }
        }) { encontrado ->
            if (encontrado != null) {
                abrirEventoIndyCarItem(encontrado, nomeSessao, inicioMs)
            } else {
                abrirCategoria("IndyCar")
            }
        }
    }

    private fun abrirEventoIndyCarItem(evento: IndyCarEvent, nomeSessao: String?, inicioMs: Long) {
        val intent = Intent(this, IndyCarActivity::class.java)
        intent.putExtra("ETAPA", evento.etapa)
        intent.comAvisoSessao(nomeSessao, inicioMs)
        NavegacaoInterna.abrir(this, intent)
    }
}