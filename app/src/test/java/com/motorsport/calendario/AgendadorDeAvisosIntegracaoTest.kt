package com.motorsport.calendario

import android.app.AlarmManager
import android.content.Context
import android.os.Build
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import java.time.Instant

/**
 * Exercita o agendador contra o AlarmManager do Android simulado pelo Robolectric.
 * Os testes puros do plano/reconciliador não cobrem a criação e substituição de PendingIntents.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class AgendadorDeAvisosIntegracaoTest {

    private val context: Context
        get() = RuntimeEnvironment.getApplication()

    private val alarmManager: AlarmManager
        get() = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    @Before
    fun preparar() {
        val instanteDesejado = Instant.parse("2026-01-01T00:00:00Z").toEpochMilli()
        val instanteAtual = ShadowSystemClock.currentTimeMillis()
        if (instanteDesejado > instanteAtual) {
            ShadowSystemClock.advanceBy(Duration.ofMillis(instanteDesejado - instanteAtual))
        }
        context.getSharedPreferences("avisos_agendados", Context.MODE_PRIVATE)
            .edit().clear().commit()
        context.getSharedPreferences("preferencias", Context.MODE_PRIVATE)
            .edit().clear().commit()
        PreferenciasDeAviso.definirSelecionados(context, listOf(30))
        PreferenciasDeAviso.definirAvisarNaHora(context, true)
    }

    @Test
    fun registraAlarmesReaisNoAlarmManagerParaAsProximasSessoes() {
        AgendadorDeAvisos.reagendar(context)

        val alarmes = shadowOf(alarmManager).scheduledAlarms
        val codigosSalvos = context.getSharedPreferences("avisos_agendados", Context.MODE_PRIVATE)
            .getStringSet("codigos", emptySet())
            .orEmpty()

        assertFalse("o calendário embutido deve fornecer sessões futuras", alarmes.isEmpty())
        assertEquals("cada alarme registrado deve estar persistido", alarmes.size, codigosSalvos.size)
        assertTrue(alarmes.all { it.type == AlarmManager.RTC_WAKEUP })
    }

    @Test
    fun reagendarSubstituiPendingIntentsSemDuplicarAlarmes() {
        AgendadorDeAvisos.reagendar(context)
        val quantidadeInicial = shadowOf(alarmManager).scheduledAlarms.size

        AgendadorDeAvisos.reagendar(context)
        val quantidadeFinal = shadowOf(alarmManager).scheduledAlarms.size

        assertTrue("deve haver alarmes agendados", quantidadeInicial > 0)
        assertEquals(quantidadeInicial, quantidadeFinal)
    }

    @Test
    fun desligarAvisosCancelaOsAlarmesQueEstavamRegistrados() {
        AgendadorDeAvisos.reagendar(context)
        assertTrue(shadowOf(alarmManager).scheduledAlarms.isNotEmpty())

        PreferenciasDeAviso.definirSelecionados(context, emptyList())
        PreferenciasDeAviso.definirAvisarNaHora(context, false)
        AgendadorDeAvisos.reagendar(context)

        assertTrue(shadowOf(alarmManager).scheduledAlarms.isEmpty())
        assertTrue(
            context.getSharedPreferences("avisos_agendados", Context.MODE_PRIVATE)
                .getStringSet("codigos", emptySet())
                .orEmpty()
                .isEmpty()
        )
    }
}
