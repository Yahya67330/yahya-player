package app.yahya.player

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

class ChannelAdapter(
    private val onClick: (Channel) -> Unit
) : RecyclerView.Adapter<ChannelAdapter.VH>() {

    private val all = ArrayList<Channel>()
    private val shown = ArrayList<Channel>()

    fun submit(list: List<Channel>) {
        all.clear()
        all.addAll(list)
        shown.clear()
        shown.addAll(list)
        notifyDataSetChanged()
    }

    fun filter(query: String) {
        val q = query.trim().lowercase()
        shown.clear()
        if (q.isEmpty()) {
            shown.addAll(all)
        } else {
            for (c in all) {
                if (c.name.lowercase().contains(q) || c.group.lowercase().contains(q)) {
                    shown.add(c)
                }
            }
        }
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_channel, parent, false)
        return VH(v)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val c = shown[position]
        holder.name.text = c.name
        if (c.group.isNotEmpty()) {
            holder.group.visibility = View.VISIBLE
            holder.group.text = c.group
        } else {
            holder.group.visibility = View.GONE
        }
        holder.itemView.setOnClickListener { onClick(c) }
    }

    override fun getItemCount(): Int = shown.size

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val name: TextView = v.findViewById(R.id.channelName)
        val group: TextView = v.findViewById(R.id.channelGroup)
    }
}
