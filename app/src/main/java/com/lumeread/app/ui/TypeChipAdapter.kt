package com.lumeread.app.ui

import android.graphics.Color
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.lumeread.app.R
import com.lumeread.app.databinding.ItemTypeChipBinding
import com.lumeread.app.model.DocType
import com.lumeread.app.model.TypeFilterChip

class TypeChipAdapter(
    private val onSelect: (DocType?) -> Unit
) : ListAdapter<TypeFilterChip, TypeChipAdapter.VH>(Diff) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        return VH(ItemTypeChipBinding.inflate(LayoutInflater.from(parent.context), parent, false))
    }

    override fun onBindViewHolder(holder: VH, position: Int) = holder.bind(getItem(position))

    inner class VH(private val binding: ItemTypeChipBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(chip: TypeFilterChip) {
            binding.tvTypeChip.text = if (chip.count > 0) "${chip.label} ${chip.count}" else chip.label
            if (chip.isSelected) {
                binding.tvTypeChip.setBackgroundResource(R.drawable.bg_glass_chip_active)
                binding.tvTypeChip.setTextColor(Color.WHITE)
            } else {
                binding.tvTypeChip.setBackgroundResource(R.drawable.bg_glass_chip_inactive)
                binding.tvTypeChip.setTextColor(
                    ContextCompat.getColor(binding.root.context, R.color.text_secondary)
                )
            }
            binding.tvTypeChip.setOnClickListener { onSelect(chip.type) }
        }
    }

    private object Diff : DiffUtil.ItemCallback<TypeFilterChip>() {
        override fun areItemsTheSame(a: TypeFilterChip, b: TypeFilterChip) = a.type == b.type
        override fun areContentsTheSame(a: TypeFilterChip, b: TypeFilterChip) = a == b
    }
}
