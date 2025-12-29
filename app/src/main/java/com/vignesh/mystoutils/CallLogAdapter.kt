package com.vignesh.mystoutils

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class CallLogItem(val number: String, val name: String?, val date: Long)

class CallLogAdapter(private val onClick: (String) -> Unit) :
    RecyclerView.Adapter<CallLogAdapter.ViewHolder>() {

    private val items = mutableListOf<CallLogItem>()
    private val dateFormat = SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault())

    fun submitList(newItems: List<CallLogItem>) {
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_call_log, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val item = items[position]
        holder.bind(item)
    }

    override fun getItemCount() = items.size

    inner class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val tvNumber: TextView = itemView.findViewById(R.id.tvNumber)
        private val tvDate: TextView = itemView.findViewById(R.id.tvDate)

        fun bind(item: CallLogItem) {
            if (!item.name.isNullOrEmpty()) {
                tvNumber.text = item.name
                tvDate.text = "${item.number} • ${dateFormat.format(Date(item.date))}"
            } else {
                tvNumber.text = item.number
                tvDate.text = dateFormat.format(Date(item.date))
            }
            itemView.setOnClickListener { onClick(item.number) }
        }
    }
}
