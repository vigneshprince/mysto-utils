package com.vignesh.mystoutils

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import java.io.File
import java.text.DecimalFormat

class FileExplorerAdapter(
    private val onFileClick: (File) -> Unit,
    private val onActionClick: (File) -> Unit,
    private val onFavoriteClick: (File) -> Unit,
    private val isFavorite: (File) -> Boolean,
    private val onFileLongClick: (File) -> Unit = {}
) : RecyclerView.Adapter<FileExplorerAdapter.ViewHolder>() {

    private val files = mutableListOf<File>()

    fun submitList(newFiles: List<File>) {
        files.clear()
        files.addAll(newFiles)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_file, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(files[position])
    }

    override fun getItemCount() = files.size

    inner class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val ivIcon: ImageView = itemView.findViewById(R.id.ivIcon)
        private val tvFileName: TextView = itemView.findViewById(R.id.tvFileName)
        private val tvFileMeta: TextView = itemView.findViewById(R.id.tvFileMeta)
        private val btnAction: ImageButton = itemView.findViewById(R.id.btnAction)
        private val btnFavorite: ImageButton = itemView.findViewById(R.id.btnFavorite)

        fun bind(file: File) {
            tvFileName.text = file.name
            
            if (file.isDirectory) {
                ivIcon.setImageResource(android.R.drawable.ic_menu_compass)
                tvFileMeta.text = "Folder"
                btnAction.visibility = View.GONE
                
                // Show favorite button for folders
                btnFavorite.visibility = View.VISIBLE
                if (isFavorite(file)) {
                    btnFavorite.setImageResource(android.R.drawable.star_on)
                } else {
                    btnFavorite.setImageResource(android.R.drawable.star_off)
                }
                
                btnFavorite.setOnClickListener { 
                    onFavoriteClick(file)
                    notifyItemChanged(adapterPosition)
                }
                
            } else {
                ivIcon.setImageResource(android.R.drawable.ic_menu_gallery)
                tvFileMeta.text = getFileSize(file.length())
                
                btnAction.visibility = View.VISIBLE
                btnAction.setImageResource(android.R.drawable.ic_menu_share)
                
                btnFavorite.visibility = View.GONE
            }

            itemView.setOnClickListener { onFileClick(file) }
            itemView.setOnLongClickListener { 
                onFileLongClick(file)
                true
            }
            btnAction.setOnClickListener { onActionClick(file) }
        }

        private fun getFileSize(size: Long): String {
            if (size <= 0) return "0 B"
            val units = arrayOf("B", "KB", "MB", "GB", "TB")
            val digitGroups = (Math.log10(size.toDouble()) / Math.log10(1024.0)).toInt()
            return DecimalFormat("#,##0.#").format(size / Math.pow(1024.0, digitGroups.toDouble())) + " " + units[digitGroups]
        }
    }
}
