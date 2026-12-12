package com.motorsport.calendario

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.time.Instant
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Agenda no Android um alarme para cada sessão próxima, de acordo com a escolha feita
 * em [PreferenciasDeAviso]. Cada chamada de [reagendar] substitui os alarmes das categorias
 * lidas corretamente e mantém a fila anterior apenas das categorias que falharam.
 */
internal object AgendadorDeAvisos {

    const val ACAO_AVISO = "com.motorsport.calendario.AVISO_SESSAO"
    const val EXTRA_CATEGORIA = "categoria"
    const val EXTRA_LOCAL = "local"
    const val EXTRA_NOME = "nome"
    const val EXTRA_EVENTO = "evento"
    const val EXTRA_INICIO_MS = "inicio_ms"
    const val EXTRA_CODIGO = "codigo"
    const val EXTRA_NA_HORA = "na_hora_de_comecar"
    const val EXTRA_ABRIR_AVISO = "abrir_aviso_sessao"

    private const val ARQUIVO = "avisos_agendados"
    private const val CHAVE_CODIGOS = "codigos"
    private const val CHAVE_CODIGOS_POR_CATEGORIA = "codigos_por_categoria"

    private val trava = Any()

    /** Verdadeiro enquanto há um reagendamento esperando para rodar. */
    private val agendamentoPendente = AtomicBoolean(false)
    private val handlerDebounce = Handler(Looper.getMainLooper())

    /** Espera que junta chamadas seguidas (vários calendários terminam de baixar juntos). */
    private const val ESPERA_PARA_JUNTAR_CHAMADAS_MS = 1500L

    /**
     * Para chamar de telas: lê os calendários fora da thread principal. Chamadas seguidas
     * viram uma só, feita depois de uma pequena espera e já com os dados mais novos.
     */
    fun reagendarEmSegundoPlano(context: Context) {
        if (!agendamentoPendente.compareAndSet(false, true)) return

        val app = context.applicationContext

        // O Handler faz o debounce sem manter uma thread parada durante a espera.
        handlerDebounce.postDelayed({
            // Libera antes de enfileirar: um pedido que chegar durante o trabalho agenda outra rodada.
            agendamentoPendente.set(false)
            try {
                ExecutoresDoApp.io.execute {
                    try {
                        reagendar(app)
                    } catch (e: Exception) {
                        registrarFalha("AgendadorDeAvisos.reagendar", e)
                    }
                }
            } catch (e: Exception) {
                agendamentoPendente.set(false)
                registrarFalha("AgendadorDeAvisos.enfileirar", e)
            }
        }, ESPERA_PARA_JUNTAR_CHAMADAS_MS)
    }

    fun reagendar(context: Context) {
        synchronized(trava) {
            val app = context.applicationContext
            val alarmes = app.getSystemService(Context.ALARM_SERVICE) as AlarmManager

            // Não apague a fila atual antes de conseguir montar a nova. Se a leitura dos
            // calendários ou o cálculo falhar, os alarmes já registrados continuam válidos.
            val codigosAnteriores = lerCodigos(app)
            val codigosAnterioresPorCategoria = lerCodigosPorCategoria(app)
            val codigosMapeados = codigosAnterioresPorCategoria.values.flatten().toSet()
            val codigosLegados = codigosAnteriores - codigosMapeados

            val minutos = PreferenciasDeAviso.minutosSelecionados(app)
            val naHora = PreferenciasDeAviso.avisarNaHora(app)

            // Sem nenhuma antecedência e sem o aviso da hora de começar, não há o que agendar.
            if ((minutos.isEmpty() && !naHora) || !Notificacoes.permitidas(app)) {
                cancelarCodigos(app, alarmes, codigosAnteriores)
                guardarCodigos(app, FilaDeCodigosDeAviso(emptyMap()))
                return
            }

            val coleta = ColetorDeSessoes.coletarComResultado(app)
            if (coleta.houveFalha) {
                // A fila antiga será mantida somente para as categorias que falharam.
                registrarFalha(
                    "AgendadorDeAvisos.coletaIncompleta",
                    IllegalStateException(
                        "Falha ao ler: ${coleta.categoriasComFalha.joinToString()}"
                    )
                )
            }

            val agora = Instant.now()

            val avisos = PlanoDeAvisos.comAlarmeNoFuturo(
                PlanoDeAvisos.calcularTodos(
                    coleta.sessoes,
                    agora,
                    minutos,
                    avisarNaHora = naHora,
                    modoDaCategoria = { PreferenciasDeAviso.modoDaCategoria(app, it) }
                ),
                agora
            )

            val agendadosPorCategoria = mutableMapOf<String, MutableSet<String>>()
            val categoriasComFalha = coleta.categoriasComFalha.toMutableSet()

            // Primeiro registre a nova fila. Só depois remova os alarmes antigos; assim uma
            // falha pontual do AlarmManager não deixa o app sem nenhum aviso futuro.
            for (aviso in avisos) {
                val sessao = aviso.sessao
                val intent = intentBase(app)
                    .putExtra(EXTRA_CATEGORIA, sessao.categoria)
                    .putExtra(EXTRA_LOCAL, sessao.local)
                    .putExtra(EXTRA_NOME, sessao.nome)
                    .putExtra(EXTRA_EVENTO, sessao.evento)
                    .putExtra(EXTRA_INICIO_MS, sessao.inicio.toInstant().toEpochMilli())
                    // Id da notificação = id do alarme: cada aviso (1h, 30 min, início...) vira uma
                    // notificação própria, em vez de substituir a anterior da mesma sessão.
                    .putExtra(EXTRA_CODIGO, aviso.codigoDoAlarme)
                    .putExtra(EXTRA_NA_HORA, aviso.naHoraDeComecar)

                val pendente = PendingIntent.getBroadcast(
                    app,
                    aviso.codigoDoAlarme,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )

                try {
                    agendarAlarme(alarmes, PlanoDeAvisos.momentoDoAlarme(aviso).toEpochMilli(), pendente)
                    agendadosPorCategoria
                        .getOrPut(sessao.categoria) { mutableSetOf() }
                        .add(aviso.codigoDoAlarme.toString())
                } catch (e: Exception) {
                    categoriasComFalha.add(sessao.categoria)
                    registrarFalha("AgendadorDeAvisos.agendar", e)
                }
            }

            val novaFila = ReconciliadorDeAlarmes.reconciliar(
                codigosAnterioresPorCategoria,
                codigosLegados,
                agendadosPorCategoria.mapValues { it.value.toSet() },
                categoriasComFalha
            )
            cancelarCodigos(app, alarmes, codigosAnteriores - novaFila.todos)
            guardarCodigos(app, novaFila)
        }
    }

    /**
     * Alarme exato e que dispara mesmo em modo de economia (Doze). Se o Android não permitir
     * alarmes exatos (Android 12/12L com a permissão desligada), cai para o alarme comum.
     */
    private fun agendarAlarme(alarmes: AlarmManager, quandoMs: Long, pendente: PendingIntent) {
        val exatoPermitido = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            alarmes.canScheduleExactAlarms()

        if (exatoPermitido) {
            try {
                alarmes.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, quandoMs, pendente)
                return
            } catch (e: SecurityException) {
                registrarFalha("AgendadorDeAvisos.alarmeExato", e)
            }
        }

        alarmes.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, quandoMs, pendente)
    }

    private fun intentBase(context: Context): Intent =
        Intent(context, AvisoReceiver::class.java).setAction(ACAO_AVISO)

    private fun cancelarCodigos(context: Context, alarmes: AlarmManager, codigos: Set<String>) {
        for (codigo in codigos) {
            val numero = codigo.toIntOrNull() ?: continue

            val pendente = PendingIntent.getBroadcast(
                context,
                numero,
                intentBase(context),
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
            ) ?: continue

            alarmes.cancel(pendente)
            pendente.cancel()
        }
    }

    private fun lerCodigos(context: Context): Set<String> =
        context.getSharedPreferences(ARQUIVO, Context.MODE_PRIVATE)
            .getStringSet(CHAVE_CODIGOS, emptySet())
            .orEmpty()
            .toSet()

    private fun lerCodigosPorCategoria(context: Context): Map<String, Set<String>> {
        val registros = context.getSharedPreferences(ARQUIVO, Context.MODE_PRIVATE)
            .getStringSet(CHAVE_CODIGOS_POR_CATEGORIA, emptySet())
            .orEmpty()
        val resultado = mutableMapOf<String, MutableSet<String>>()
        for (registro in registros) {
            val separador = registro.lastIndexOf('|')
            if (separador <= 0 || separador == registro.lastIndex) continue
            val categoria = registro.substring(0, separador)
            val codigo = registro.substring(separador + 1)
            resultado.getOrPut(categoria) { mutableSetOf() }.add(codigo)
        }
        return resultado.mapValues { it.value.toSet() }
    }

    private fun guardarCodigos(context: Context, fila: FilaDeCodigosDeAviso) {
        val registros = fila.porCategoria.flatMap { (categoria, codigos) ->
            codigos.map { "$categoria|$it" }
        }.toSet()
        context.getSharedPreferences(ARQUIVO, Context.MODE_PRIVATE)
            .edit()
            .putStringSet(CHAVE_CODIGOS, fila.todos)
            .putStringSet(CHAVE_CODIGOS_POR_CATEGORIA, registros)
            .apply()
    }
}