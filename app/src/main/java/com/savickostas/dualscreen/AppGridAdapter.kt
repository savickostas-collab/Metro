package com.savickostas.dualscreen

import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.core.graphics.ColorUtils
import androidx.recyclerview.widget.RecyclerView

/**
 * The bottom-screen icon grid. First tap selects an app (shown on the top screen),
 * tapping the selected app again opens it. Long-press opens the app's info page.
 */
class AppGridAdapter(
    private val onTap: (AppEntry) -> Unit,
    private val onLongPress: (AppEntry) -> Unit,
) : RecyclerView.Adapter<AppGridAdapter.Holder>() {

    var apps: List<AppEntry> = emptyList()
        set(value) { field = value; notifyDataSetChanged() }

    var selectedKey: String? = null
        set(value) {
            val old = field
            field = value
            apps.indexOfFirst { it.key == old }.takeIf { it >= 0 }?.let { notifyItemChanged(it) }
            apps.indexOfFirst { it.key == value }.takeIf { it >= 0 }?.let { notifyItemChanged(it) }
        }

    var tileSize: Int = 0
        set(value) { if (field != value) { field = value; notifyDataSetChanged() } }

    var theme: DsTheme = Themes.all.first()
        set(value) { field = value; notifyDataSetChanged() }

    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val tile: FrameLayout = view.findViewById(R.id.tile)
        val icon: ImageView = view.findViewById(R.id.icon)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_app, parent, false))

    override fun getItemCount() = apps.size

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val app = apps[position]
        val selected = app.key == selectedKey
        val density = holder.itemView.resources.displayMetrics.density

        holder.itemView.layoutParams = holder.itemView.layoutParams.apply {
            width = tileSize
            height = tileSize
        }

        val gap = (tileSize * 0.09f).toInt()
        (holder.tile.layoutParams as FrameLayout.LayoutParams).setMargins(gap, gap, gap, gap)

        holder.tile.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(theme.tile, ColorUtils.blendARGB(theme.tile, theme.tileStroke, 0.35f)),
        ).apply {
            cornerRadius = tileSize * 0.2f
            if (selected) setStroke((3 * density).toInt(), theme.accent)
        }
        holder.tile.elevation = (if (selected) 8f else 3f) * density
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            holder.tile.outlineSpotShadowColor = if (selected) theme.accent else 0xFF000000.toInt()
            holder.tile.outlineAmbientShadowColor = if (selected) theme.accent else 0xFF000000.toInt()
        }

        val pad = (tileSize * 0.12f).toInt()
        holder.icon.setPadding(pad, pad, pad, pad)
        holder.icon.setImageDrawable(app.icon)
        holder.icon.contentDescription = app.label

        val scale = if (selected) 1.06f else 1f
        holder.tile.animate().scaleX(scale).scaleY(scale).setDuration(120).start()

        holder.itemView.setOnClickListener { onTap(app) }
        holder.itemView.setOnLongClickListener { onLongPress(app); true }
    }
}
