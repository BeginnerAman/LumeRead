package com.lumeread.app.ui

import android.graphics.Color
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.lumeread.app.R
import com.lumeread.app.databinding.ItemCategoryChipBinding
import com.lumeread.app.model.CategoryChip

class CategoryChipAdapter(
    private val onSelect: (String) -> Unit,
    private val onLongClick: (String) -> Unit,
    private val onAddNew: () -> Unit
) : ListAdapter<CategoryChip, CategoryChipAdapter.VH>(Diff) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        return VH(ItemCategoryChipBinding.inflate(LayoutInflater.from(parent.context), parent, false))
    }

    override fun onBindViewHolder(holder: VH, position: Int) = holder.bind(getItem(position))

    inner class VH(private val binding: ItemCategoryChipBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(chip: CategoryChip) {
            val ctx = binding.root.context
            when (chip) {
                is CategoryChip.Filter -> {
                    binding.tvChip.text = if (chip.count > 0) "${chip.name} (${chip.count})" else chip.name
                    if (chip.isSelected) {
                        binding.tvChip.setBackgroundResource(R.drawable.bg_glass_chip_active)
                        binding.tvChip.setTextColor(Color.WHITE)
                    } else {
                        binding.tvChip.setBackgroundResource(R.drawable.bg_glass_chip_inactive)
                        binding.tvChip.setTextColor(ContextCompat.getColor(ctx, R.color.text_primary))
                    }
                    binding.tvChip.setOnClickListener { onSelect(chip.name) }
                    binding.tvChip.setOnLongClickListener {
                        onLongClick(chip.name)
                        true
                    }
                }
                CategoryChip.AddNew -> {
                    binding.tvChip.text = "+ Category"
                    binding.tvChip.setBackgroundResource(R.drawable.bg_glass_chip_inactive)
                    binding.tvChip.setTextColor(ContextCompat.getColor(ctx, R.color.accent_blue))
                    binding.tvChip.setOnClickListener { onAddNew() }
                    binding.tvChip.setOnLongClickListener(null)
                }
            }
        }
    }

    private object Diff : DiffUtil.ItemCallback<CategoryChip>() {
        override fun areItemsTheSame(a: CategoryChip, b: CategoryChip): Boolean = when {
            a is CategoryChip.Filter && b is CategoryChip.Filter -> a.name == b.name
            a is CategoryChip.AddNew && b is CategoryChip.AddNew -> true
            else -> false
        }

        override fun areContentsTheSame(a: CategoryChip, b: CategoryChip) = a == b
    }
}
