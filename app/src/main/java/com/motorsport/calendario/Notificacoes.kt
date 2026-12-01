package com.motorsport.calendario

import android.Manifest
import android.app.AlarmManager
import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import kotlin.math.abs

/** Canal, permissão e exibição das notificações do app. */
internal object Notificacoes {

    const val CANAL_AVISOS = "avisos_sessoes"
    const val CODIGO_PEDIDO_PERMISSAO = 4101

    private const val CODIGO_TESTE = 1

    private const val ARQUIVO_PERMISSAO = "permissao_notificacoes"
    private const val CHAVE_JA_PEDIU = "ja_pediu"

    private const val ARQUIVO_AVISOS_EXIBIDOS = "avisos_sessoes_exibidos"
    private const val PREFIXO_ULTIMO_AVISO = "sessao:"
    private const val INTERVALO_ANTI_DUPLICIDADE_MS = 2 * 60 * 1000L
    private const val RETENCAO_AVISOS_MS = 24 * 60 * 60 * 1000L

    /** Falso se o usuário (ou o Android 13+, antes do primeiro pedido) bloqueou as notificações. */
    fun permitidas(context: Context): Boolean =
        NotificationManagerCompat.from(context.applicationContext).areNotificationsEnabled()

    /**
     * Evita que alarmes atrasados ou entregues juntos mostrem várias notificações da mesma sessão.
     * A gravação é sincronizada e persistente para cobrir receptores executados em paralelo.
     * Alertas legítimos da mesma sessão continuam permitidos quando chegam em momentos distintos.
     */
    @Synchronized
    internal fun podeExibirAvisoDaSessao(
        context: Context,
        categoria: String,
        local: String,
        nomeSessao: String,
        inicioMs: Long,
        agoraMs: Long = System.currentTimeMillis()
    ): Boolean {
        if (inicioMs <= 0L || nomeSessao.isBlank()) return false

        val chave = PREFIXO_ULTIMO_AVISO + listOf(
            Formatacao.normalizar(categoria),
            Formatacao.normalizar(local),
            Formatacao.normalizar(nomeSessao),
            inicioMs.toString()
        ).joinToString("|")

        val preferencias = context.applicationContext.getSharedPreferences(
            ARQUIVO_AVISOS_EXIBIDOS,
            Context.MODE_PRIVATE
        )
        val ultimoAviso = preferencias.getLong(chave, 0L)

        if (ultimoAviso > 0L && abs(agoraMs - ultimoAviso) < INTERVALO_ANTI_DUPLICIDADE_MS) {
            return false
        }

        val editor = preferencias.edit()
        preferencias.all.forEach { (chaveSalva, valor) ->
            if (chaveSalva.startsWith(PREFIXO_ULTIMO_AVISO) &&
                valor is Long &&
                agoraMs - valor > RETENCAO_AVISOS_MS
            ) {
                editor.remove(chaveSalva)
            }
        }

        // Grava por último para que a limpeza nunca remova o registro que acabou de ser atualizado.
        return editor.putLong(chave, agoraMs).commit()
    }

    /** A partir do Android 13 é preciso pedir permissão em tempo de uso. */
    fun precisaPedirPermissao(context: Context): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED

    /**
     * Android 12/12L exige acesso especial a alarmes exatos. A partir do Android 13,
     * este app usa USE_EXACT_ALARM, concedida na instalação para apps de calendário.
     */
    fun precisaPermissaoAlarmeExato(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            Build.VERSION.SDK_INT > Build.VERSION_CODES.S_V2
        ) return false

        val alarmes = context.getSystemService(AlarmManager::class.java) ?: return false
        return !alarmes.canScheduleExactAlarms()
    }

    /** Abre diretamente a tela do acesso especial a alarmes exatos do app. */
    fun abrirConfiguracoesAlarmeExato(activity: Activity) {
        val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM)
            .setData(Uri.parse("package:${activity.packageName}"))
        try {
            activity.startActivity(intent)
        } catch (e: Exception) {
            registrarFalha("Notificacoes.abrirConfiguracoesAlarmeExato", e)
            abrirConfiguracoes(activity)
        }
    }

    /**
     * Pede a permissão. Depois que o usuário nega duas vezes, o Android deixa de mostrar a
     * caixa de pedido e o toque não faria nada; nesse caso abrimos as configurações do app.
     */
    fun pedirPermissao(activity: Activity) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return

        val arquivo = activity.getSharedPreferences(ARQUIVO_PERMISSAO, Context.MODE_PRIVATE)
        val jaPediu = arquivo.getBoolean(CHAVE_JA_PEDIU, false)

        val negadoParaSempre = jaPediu &&
            !activity.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)

        if (negadoParaSempre) {
            abrirConfiguracoes(activity)
            return
        }

        arquivo.edit().putBoolean(CHAVE_JA_PEDIU, true).apply()

        activity.requestPermissions(
            arrayOf(Manifest.permission.POST_NOTIFICATIONS),
            CODIGO_PEDIDO_PERMISSAO
        )
    }

    /** Abre a tela de notificações do app, para quem negou a permissão. */
    fun abrirConfiguracoes(activity: Activity) {
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, activity.packageName)
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                .setData(Uri.parse("package:${activity.packageName}"))
        }

        try {
            activity.startActivity(intent)
        } catch (e: Exception) {
            registrarFalha("Notificacoes.abrirConfiguracoes", e)
        }
    }

    /**
     * Abre a lista de apps sem restrição de bateria. Em vários aparelhos (Xiaomi, Samsung,
     * Huawei, Motorola...) a economia de bateria encerra o app e apaga os alarmes.
     */
    fun abrirConfiguracoesDeBateria(activity: Activity) {
        val tentativas = listOf(
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                .setData(Uri.parse("package:${activity.packageName}"))
        )

        for (intent in tentativas) {
            try {
                activity.startActivity(intent)
                return
            } catch (e: Exception) {
                registrarFalha("Notificacoes.abrirConfiguracoesDeBateria", e)
            }
        }
    }

    private fun criarCanal(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return

        val canal = NotificationChannel(
            CANAL_AVISOS,
            context.getString(R.string.canal_nome),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = context.getString(R.string.canal_descricao)
        }

        context.getSystemService(NotificationManager::class.java)
            ?.createNotificationChannel(canal)
    }

    fun mostrar(
        context: Context,
        codigo: Int,
        titulo: String,
        texto: String,
        categoria: String? = null,
        local: String? = null,
        evento: String? = null,
        nomeSessao: String? = null,
        inicioMs: Long = 0L
    ) {
        val app = context.applicationContext
        if (!permitidas(app)) return

        criarCanal(app)

        val destino = Intent(app, MainActivity::class.java).apply {
            action = "${app.packageName}.ABRIR_AVISO.$codigo"
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP

            if (!categoria.isNullOrBlank() && inicioMs > 0L) {
                putExtra(AgendadorDeAvisos.EXTRA_ABRIR_AVISO, true)
                putExtra(AgendadorDeAvisos.EXTRA_CATEGORIA, categoria)
                putExtra(AgendadorDeAvisos.EXTRA_LOCAL, local.orEmpty())
                putExtra(AgendadorDeAvisos.EXTRA_EVENTO, evento.orEmpty())
                putExtra(AgendadorDeAvisos.EXTRA_NOME, nomeSessao.orEmpty())
                putExtra(AgendadorDeAvisos.EXTRA_INICIO_MS, inicioMs)
            }
        }

        // Request code e action exclusivos impedem que uma sessão substitua o destino de outra.
        val abrirApp = PendingIntent.getActivity(
            app,
            codigo,
            destino,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notificacao = NotificationCompat.Builder(app, CANAL_AVISOS)
            .setSmallIcon(R.drawable.ic_notificacao)
            .setContentTitle(titulo)
            .setContentText(texto)
            .setStyle(NotificationCompat.BigTextStyle().bigText(texto))
            .setColor(app.getColor(R.color.acento))
            .setCategory(NotificationCompat.CATEGORY_EVENT)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(abrirApp)
            .build()

        try {
            NotificationManagerCompat.from(app).notify(codigo, notificacao)
        } catch (e: SecurityException) {
            registrarFalha("Notificacoes.mostrar", e)
        }
    }

    /** Notificação de exemplo, para o usuário conferir que os avisos chegam. */
    fun mostrarTeste(context: Context) {
        mostrar(
            context,
            CODIGO_TESTE,
            context.getString(R.string.teste_titulo),
            context.getString(R.string.teste_texto)
        )
    }
}
