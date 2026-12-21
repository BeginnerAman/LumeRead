package com.lumeread.app.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.lumeread.app.R
import com.lumeread.app.databinding.ItemDateHeaderBinding
import com.lumeread.app.databinding.ItemDocBinding
import com.lumeread.app.model.DocFormatters
import com.lumeread.app.model.DocItem
import com.lumeread.app.model.DocListRow
import com.lumeread.app.model.DocType

class DocListAdapter(
    private val onOpenDoc: (DocItem) -> Unit,
    private val onMoreClick: (DocItem) -> Unit,
    private val onEnterSelection: (DocItem) -> Unit,
    private val onToggleSelect: (DocItem) -> Unit
) : ListAdapter<DocListRow, RecyclerView.ViewHolder>(DiffCallback) {

    var selectionMode: Boolean = false
        private set

    private var selectedKeys: Set<String> = emptySet()

    fun updateSelection(active: Boolean, keys: Set<String>) {
        selectionMode = active
        selectedKeys = keys
        notifyItemRangeChanged(0, itemCount, PAYLOAD_SELECTION)
    }

    override fun getItemViewType(position: Int): Int = when (getItem(position)) {
        is DocListRow.DateHeader -> TYPE_HEADER
        is DocListRow.DocEntry -> TYPE_DOC
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            TYPE_HEADER -> HeaderVH(ItemDateHeaderBinding.inflate(inflater, parent, false))
            else -> DocVH(ItemDocBinding.inflate(inflater, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = getItem(position)) {
            is DocListRow.DateHeader -> (holder as HeaderVH).bind(row)
            is DocListRow.DocEntry -> (holder as DocVH).bind(row)
        }
    }

    override fun onBindViewHolder(
        holder: RecyclerView.ViewHolder,
        position: Int,
        payloads: MutableList<Any>
    ) {
        if (payloads.contains(PAYLOAD_SELECTION) && holder is DocVH) {
            val row = getItem(position) as? DocListRow.DocEntry ?: return
            holder.bindSelection(row.item)
        } else {
            super.onBindViewHolder(holder, position, payloads)
        }
    }

    class HeaderVH(private val binding: ItemDateHeaderBinding) :
        RecyclerView.ViewHolder(binding.root) {
        fun bind(row: DocListRow.DateHeader) {
            binding.tvDateHeader.text = row.label
            binding.tvDateCount.text = row.count.toString()
        }
    }

    inner class DocVH(private val binding: ItemDocBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(row: DocListRow.DocEntry) {
            val ctx = binding.root.context
            val item = row.item

            binding.tvDocName.text = item.displayName
            binding.ivPin.visibility = if (item.isPinned) View.VISIBLE else View.GONE

            binding.tvTypeBadge.text = item.type.label
            val (badgeBg, badgeColor) = when (item.type) {
                DocType.PDF -> R.drawable.bg_type_pdf to R.color.accent_red
                DocType.MD -> R.drawable.bg_type_md to R.color.accent_purple
                DocType.TXT -> R.drawable.bg_type_txt to R.color.accent_teal
                DocType.ZIP -> R.drawable.bg_type_zip to R.color.accent_amber
            }
            binding.tvTypeBadge.setBackgroundResource(badgeBg)
            binding.tvTypeBadge.setTextColor(ContextCompat.getColor(ctx, badgeColor))

            val dateStr = DocFormatters.formatShortDate(item.dateModifiedMillis)
            val sizeStr = DocFormatters.formatSize(item.sizeBytes)
            binding.tvDocMeta.text = "$dateStr • $sizeStr"

            if (row.visibleCategory.isNullOrBlank()) {
                binding.tvCategoryBadge.visibility = View.GONE
            } else {
                binding.tvCategoryBadge.visibility = View.VISIBLE
                binding.tvCategoryBadge.text = row.visibleCategory
            }

            val prog = DocFormatters.progressLabel(item.type, row.progress)
            if (prog != null) {
                binding.progressRow.visibility = View.VISIBLE
                binding.progressReading.progress = prog.first
                binding.tvProgressLabel.text = prog.second
            } else {
                binding.progressRow.visibility = View.GONE
            }

            bindSelection(item)

            binding.root.setOnClickListener {
                if (selectionMode) onToggleSelect(item) else onOpenDoc(item)
            }
            binding.root.setOnLongClickListener {
                if (!selectionMode) onEnterSelection(item) else onToggleSelect(item)
                true
            }
            binding.btnMore.setOnClickListener { onMoreClick(item) }
        }

        fun bindSelection(item: DocItem) {
            if (selectionMode) {
                binding.btnMore.visibility = View.GONE
                binding.ivSelectCheck.visibility = View.VISIBLE
                val checked = selectedKeys.contains(item.key)
                if (checked) {
                    binding.ivSelectCheck.setBackgroundResource(R.drawable.bg_check_circle_on)
                    binding.ivSelectCheck.setImageResource(R.drawable.ic_check)
                } else {
                    binding.ivSelectCheck.setBackgroundResource(R.drawable.bg_check_circle_off)
                    binding.ivSelectCheck.setImageDrawable(null)
                }
            } else {
                binding.ivSelectCheck.visibility = View.GONE
                binding.btnMore.visibility = View.VISIBLE
            }
        }
    }

    private object DiffCallback : DiffUtil.ItemCallback<DocListRow>() {
        override fun areItemsTheSame(oldItem: DocListRow, newItem: DocListRow): Boolean = when {
            oldItem is DocListRow.DateHeader && newItem is DocListRow.DateHeader ->
                oldItem.label == newItem.label
            oldItem is DocListRow.DocEntry && newItem is DocListRow.DocEntry ->
                oldItem.item.key == newItem.item.key
            else -> false
        }

        override fun areContentsTheSame(oldItem: DocListRow, newItem: DocListRow) = oldItem == newItem
    }

    companion object {
        const val TYPE_HEADER = 0
        const val TYPE_DOC = 1
        private const val PAYLOAD_SELECTION = "selection"
    }
}
