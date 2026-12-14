package com.motorsport.calendario

import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.ThreadFactory
import java.util.concurrent.atomic.AtomicInteger

/**
 * Pool compartilhado para leitura de calendários e operações de rede.
 *
 * Limita a quantidade de threads de I/O concorrentes: várias fontes podem atualizar
 * juntas sem criar uma thread independente para cada calendário.
 */
internal object ExecutoresDoApp {
    private val sequencia = AtomicInteger(1)

    val io = Executors.newFixedThreadPool(
        3,
        ThreadFactory { tarefa ->
            Thread(tarefa, "motorsport-io-${sequencia.getAndIncrement()}").apply {
                priority = Thread.NORM_PRIORITY
            }
        }
    )

    /**
     * Cálculos puros da interface (filtros, associação de sessões e ordenação).
     * Separado do pool de I/O para downloads simultâneos não atrasarem a resposta dos filtros.
     */
    private val calculo = Executors.newSingleThreadExecutor { tarefa ->
        Thread(tarefa, "motorsport-calculo").apply {
            priority = Thread.NORM_PRIORITY
        }
    }

    fun executarCalculo(tarefa: () -> Unit): Future<*> =
        calculo.submit(Runnable {
            try {
                tarefa()
            } finally {
                Thread.interrupted()
            }
        })
}
