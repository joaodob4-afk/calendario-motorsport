package com.motorsport.calendario

import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

/** Configuração compartilhada das listas de etapas virtualizadas das categorias. */
internal object ListaDeCalendario {
    fun criar(activity: AppCompatActivity, adapter: DetalheListaAdapter): RecyclerView {
        val padding = (20 * activity.resources.displayMetrics.density).toInt()
        return RecyclerView(activity).apply {
            layoutManager = LinearLayoutManager(activity)
            this.adapter = adapter
            setPadding(padding, padding, padding, padding)
            clipToPadding = false
            itemAnimator = null
            setBackgroundColor(activity.getColor(R.color.fundo_tela))
        }
    }
}
