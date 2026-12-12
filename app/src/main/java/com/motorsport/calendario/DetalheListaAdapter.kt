package com.motorsport.calendario

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView

/**
 * Adaptador de linhas virtualizadas. Linhas simples continuam usando fábricas sob demanda;
 * itens que fornecem um atualizador podem reutilizar a View entre diferentes posições.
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

    class ItemHolder(
        val container: FrameLayout,
        val reutilizavel: Boolean
    ) : RecyclerView.ViewHolder(container)

    private companion object {
        const val TIPO_GENERICO = 0
        const val TIPO_REUTILIZAVEL = 1
    }

    private var itens: List<Item> = emptyList()
    private var fabricaReutilizavel: Item? = null

    override fun getItemViewType(position: Int): Int =
        if (itens[position].atualizar != null) TIPO_REUTILIZAVEL else TIPO_GENERICO

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ItemHolder {
        val container = FrameLayout(parent.context).apply {
            layoutParams = RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        val reutilizavel = viewType == TIPO_REUTILIZAVEL
        if (reutilizavel) {
            val item = checkNotNull(fabricaReutilizavel) {
                "A fábrica do item reutilizável precisa existir antes da criação do ViewHolder."
            }
            val view = item.criar(parent.context)
            container.addView(
                view,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }
        return ItemHolder(container, reutilizavel)
    }

    override fun onBindViewHolder(holder: ItemHolder, position: Int) {
        val item = itens[position]
        val container = holder.container
        val densidade = container.resources.displayMetrics.density

        if (holder.reutilizavel) {
            val view = checkNotNull(container.getChildAt(0))
            val atualizar = checkNotNull(item.atualizar)
            atualizar(view)
            (view.layoutParams as? FrameLayout.LayoutParams)?.let { params ->
                params.topMargin = (item.margemSuperiorDp * densidade).toInt()
                params.bottomMargin = (item.margemInferiorDp * densidade).toInt()
                view.layoutParams = params
            }
            return
        }

        container.removeAllViews()
        val view = item.criar(container.context)
        (view.parent as? ViewGroup)?.removeView(view)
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
        if (!holder.reutilizavel) holder.container.removeAllViews()
        super.onViewRecycled(holder)
    }

    fun substituir(novosItens: List<Item>) {
        val novos = novosItens.toList()
        val anteriores = itens
        fabricaReutilizavel = novos.firstOrNull { it.atualizar != null }
        itens = novos

        val diferencas = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
            override fun getOldListSize(): Int = anteriores.size
            override fun getNewListSize(): Int = novos.size

            override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
                val antigo = anteriores[oldItemPosition]
                val novo = novos[newItemPosition]
                return if (antigo.chave != null && novo.chave != null) {
                    antigo.chave == novo.chave
                } else {
                    antigo === novo
                }
            }

            override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
                val antigo = anteriores[oldItemPosition]
                val novo = novos[newItemPosition]
                return antigo.chave != null && novo.chave != null &&
                    antigo.conteudo == novo.conteudo &&
                    antigo.margemSuperiorDp == novo.margemSuperiorDp &&
                    antigo.margemInferiorDp == novo.margemInferiorDp
            }
        })
        diferencas.dispatchUpdatesTo(this)
    }
}
