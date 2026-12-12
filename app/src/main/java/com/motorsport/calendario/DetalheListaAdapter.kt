package com.motorsport.calendario

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.recyclerview.widget.RecyclerView

/**
 * Adaptador genérico de linhas virtualizadas. As Views só são criadas quando entram na área
 * visível, tanto na lista principal quanto nas telas de detalhes.
 */
internal class DetalheListaAdapter : RecyclerView.Adapter<DetalheListaAdapter.ItemHolder>() {

    data class Item(
        val criar: (Context) -> View,
        val margemSuperiorDp: Int = 0,
        val margemInferiorDp: Int = 0
    )

    class ItemHolder(val container: FrameLayout) : RecyclerView.ViewHolder(container)

    private var itens: List<Item> = emptyList()

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ItemHolder {
        val container = FrameLayout(parent.context).apply {
            // Não depender dos parâmetros padrão do LayoutManager: cada linha deve ocupar
            // toda a largura útil do RecyclerView, inclusive os cards da página principal.
            layoutParams = RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        return ItemHolder(container)
    }

    override fun onBindViewHolder(holder: ItemHolder, position: Int) {
        val item = itens[position]
        val container = holder.container
        container.removeAllViews()

        val view = item.criar(container.context)
        (view.parent as? ViewGroup)?.removeView(view)

        val densidade = container.resources.displayMetrics.density
        container.addView(
            view,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = (item.margemSuperiorDp * densidade).toInt()
                bottomMargin = (item.margemInferiorDp * densidade).toInt()
            }
        )
    }

    override fun getItemCount(): Int = itens.size

    override fun onViewRecycled(holder: ItemHolder) {
        holder.container.removeAllViews()
        super.onViewRecycled(holder)
    }

    fun substituir(novosItens: List<Item>) {
        itens = novosItens.toList()
        notifyDataSetChanged()
    }
}
