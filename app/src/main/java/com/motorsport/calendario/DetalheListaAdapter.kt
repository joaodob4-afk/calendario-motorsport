package com.motorsport.calendario

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.recyclerview.widget.RecyclerView

/**
 * Adaptador simples e previsível para a lista principal.
 *
 * Cada atualização substitui a lista inteira e solicita uma nova vinculação dos itens.
 * As Views continuam sendo criadas sob demanda pelo RecyclerView, mas não são reaproveitadas
 * entre conteúdos diferentes. Isso evita manter cards com estado visual antigo após filtros
 * ou recargas de calendários.
 */
internal class DetalheListaAdapter : RecyclerView.Adapter<DetalheListaAdapter.ItemHolder>() {

    data class Item(
        val criar: (Context) -> View,
        val margemSuperiorDp: Int = 0,
        val margemInferiorDp: Int = 0,
        val chave: Any? = null,
        val conteudo: Any? = null,
        val atualizar: ((View) -> Unit)? = null
    )

    class ItemHolder(val container: FrameLayout) : RecyclerView.ViewHolder(container)

    private var itens: List<Item> = emptyList()

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ItemHolder {
        val container = FrameLayout(parent.context).apply {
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
        val densidade = container.resources.displayMetrics.density

        container.removeAllViews()
        val view = item.criar(container.context)
        (view.parent as? ViewGroup)?.removeView(view)
        item.atualizar?.invoke(view)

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
