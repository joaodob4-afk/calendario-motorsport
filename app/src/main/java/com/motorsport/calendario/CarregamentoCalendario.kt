package com.motorsport.calendario

import android.util.Log
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ProgressBar
import androidx.appcompat.app.AppCompatActivity

/** Executa leituras de calendário no pool limitado de I/O, sem criar uma thread por tela. */
internal object CarregamentoCalendario {
    fun <T> executar(
        activity: AppCompatActivity,
        carregar: () -> T,
        aoConcluir: (Result<T>) -> Unit
    ) {
        val tela = FrameLayout(activity).apply {
            setBackgroundColor(activity.getColor(R.color.fundo_tela))
            addView(
                ProgressBar(activity),
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER
                )
            )
        }
        activity.setContentView(tela)

        ExecutoresDoApp.io.execute {
            val resultado = runCatching(carregar)
            resultado.exceptionOrNull()?.let {
                Log.e("CarregamentoCalendario", "Falha ao ler calendário local", it)
            }
            activity.runOnUiThread {
                if (!activity.isFinishing && !activity.isDestroyed) {
                    aoConcluir(resultado)
                }
            }
        }
    }
}
