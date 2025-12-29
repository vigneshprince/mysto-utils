package com.vignesh.mystoutils

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import java.io.File

class FavoritesAdapter(
    private val onFavoriteClick: (File) -> Unit,
    private val onLongClick: (File) -> Unit
) : RecyclerView.Adapter<FavoritesAdapter.ViewHolder>() {

    private val favorites = mutableListOf<File>()

    fun submitList(newFavorites: List<File>) {
        favorites.clear()
        favorites.addAll(newFavorites)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_favorite, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(favorites[position])
    }

    override fun getItemCount() = favorites.size

    inner class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val tvFavName: TextView = itemView.findViewById(R.id.tvFavName)

        fun bind(file: File) {
            tvFavName.text = file.name.takeIf { it.isNotEmpty() } ?: "Root"
            
            itemView.setOnClickListener { onFavoriteClick(file) }
            itemView.setOnLongClickListener { 
                onLongClick(file)
                true 
            }
        }
    }
}
