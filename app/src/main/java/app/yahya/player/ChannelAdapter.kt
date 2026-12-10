package app.yahya.player

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import coil.load

class ChannelAdapter(
    private val isFav: (Channel) -> Boolean,
    private val onClick: (Channel) -> Unit,
    private val onToggleFav: (Channel) -> Unit,
    private val onDoubleClick: (Channel) -> Unit = {}
) : RecyclerView.Adapter<ChannelAdapter.VH>() {

    private val shown = ArrayList<Channel>()
    private var lastClickTime = 0L
    private var lastClickPos = -1

    fun submit(list: List<Channel>) {
        shown.clear()
        shown.addAll(list)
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

        if (c.logo.isNotEmpty()) {
            holder.logo.load(c.logo) {
                placeholder(R.drawable.ic_logo_placeholder)
                error(R.drawable.ic_logo_placeholder)
                crossfade(true)
            }
        } else {
            holder.logo.setImageResource(R.drawable.ic_logo_placeholder)
        }

        holder.star.visibility = if (isFav(c)) View.VISIBLE else View.GONE

        holder.itemView.setOnClickListener {
            val now = System.currentTimeMillis()
            val pos = holder.bindingAdapterPosition
            if (pos == lastClickPos && now - lastClickTime < 350) {
                lastClickTime = 0L
                lastClickPos = -1
                onDoubleClick(c)
            } else {
                lastClickTime = now
                lastClickPos = pos
                onClick(c)
            }
        }
        holder.itemView.setOnLongClickListener {
            onToggleFav(c)
            notifyItemChanged(holder.bindingAdapterPosition)
            true
        }
    }

    override fun getItemCount(): Int = shown.size

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val logo: ImageView = v.findViewById(R.id.channelLogo)
        val name: TextView = v.findViewById(R.id.channelName)
        val group: TextView = v.findViewById(R.id.channelGroup)
        val star: TextView = v.findViewById(R.id.channelStar)
    }
}
