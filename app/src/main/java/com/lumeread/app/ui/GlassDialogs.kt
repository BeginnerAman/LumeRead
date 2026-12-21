package com.lumeread.app.ui

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.LayoutInflater
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.lumeread.app.R
import com.lumeread.app.databinding.DialogGlassConfirmBinding
import com.lumeread.app.databinding.DialogGlassInputBinding
import com.lumeread.app.databinding.DialogGlassListBinding
import com.lumeread.app.databinding.DialogGlassMultiPickBinding
import com.lumeread.app.databinding.ItemPickDocBinding
import com.lumeread.app.model.DocFormatters
import com.lumeread.app.model.DocItem

object GlassDialogs {

    private fun styleDialog(dialog: Dialog, context: Context) {
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            val margin = (24 * context.resources.displayMetrics.density).toInt()
            val width = (context.resources.displayMetrics.widthPixels - margin * 2)
                .coerceAtMost((440 * context.resources.displayMetrics.density).toInt())
            setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.CENTER)
        }
    }

    fun confirm(
        context: Context,
        title: String,
        message: String,
        confirmText: String = "Confirm",
        isDestructive: Boolean = false,
        onConfirm: () -> Unit
    ) {
        val binding = DialogGlassConfirmBinding.inflate(LayoutInflater.from(context))
        val dialog = Dialog(context, R.style.Theme_LumeRead_GlassDialog)
        dialog.setContentView(binding.root)
        styleDialog(dialog, context)

        binding.tvTitle.text = title
        binding.tvMessage.text = message
        binding.btnConfirm.text = confirmText
        if (isDestructive) {
            binding.btnConfirm.setBackgroundResource(R.drawable.bg_type_pdf)
            binding.btnConfirm.setTextColor(ContextCompat.getColor(context, R.color.accent_red))
        }
        binding.btnCancel.setOnClickListener { dialog.dismiss() }
        binding.btnConfirm.setOnClickListener {
            dialog.dismiss()
            onConfirm()
        }
        dialog.show()
    }

    fun input(
        context: Context,
        title: String,
        hint: String,
        initialText: String = "",
        saveText: String = "Save",
        onSave: (String) -> Unit
    ) {
        val binding = DialogGlassInputBinding.inflate(LayoutInflater.from(context))
        val dialog = Dialog(context, R.style.Theme_LumeRead_GlassDialog)
        dialog.setContentView(binding.root)
        styleDialog(dialog, context)

        binding.tvTitle.text = title
        binding.etInput.hint = hint
        binding.etInput.setText(initialText)
        binding.etInput.setSelection(initialText.length)
        binding.btnSave.text = saveText

        binding.btnCancel.setOnClickListener { dialog.dismiss() }
        binding.btnSave.setOnClickListener {
            val value = binding.etInput.text?.toString()?.trim().orEmpty()
            if (value.isNotEmpty()) {
                dialog.dismiss()
                onSave(value)
            }
        }
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dialog.show()
    }

    data class Option(
        val label: String,
        val isSelected: Boolean = false,
        val isDestructive: Boolean = false,
        val onClick: () -> Unit
    )

    fun list(context: Context, title: String, options: List<Option>) {
        val binding = DialogGlassListBinding.inflate(LayoutInflater.from(context))
        val dialog = Dialog(context, R.style.Theme_LumeRead_GlassDialog)
        dialog.setContentView(binding.root)
        styleDialog(dialog, context)

        binding.tvTitle.text = title
        val density = context.resources.displayMetrics.density
        val padH = (14 * density).toInt()
        val padV = (12 * density).toInt()

        for (opt in options) {
            val tv = TextView(context).apply {
                text = if (opt.isSelected) "✓  ${opt.label}" else opt.label
                textSize = 14f
                setPadding(padH, padV, padH, padV)
                setBackgroundResource(R.drawable.bg_ripple_rounded)
                setTextColor(
                    when {
                        opt.isDestructive -> ContextCompat.getColor(context, R.color.accent_red)
                        opt.isSelected -> ContextCompat.getColor(context, R.color.accent_blue)
                        else -> ContextCompat.getColor(context, R.color.text_primary)
                    }
                )
                layoutParams = ViewGroup.MarginLayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (2 * density).toInt() }
                setOnClickListener {
                    dialog.dismiss()
                    opt.onClick()
                }
            }
            binding.optionsContainer.addView(tv)
        }
        dialog.show()
    }

    fun multiPick(
        context: Context,
        title: String,
        docs: List<DocItem>,
        preselectedKeys: Set<String> = emptySet(),
        doneText: String = "Save",
        secondaryActionText: String? = null,
        onSecondaryAction: (() -> Unit)? = null,
        onDone: (Set<String>) -> Unit
    ) {
        val binding = DialogGlassMultiPickBinding.inflate(LayoutInflater.from(context))
        val dialog = Dialog(context, R.style.Theme_LumeRead_GlassDialog)
        dialog.setContentView(binding.root)
        styleDialog(dialog, context)

        binding.tvTitle.text = title
        binding.btnDone.text = doneText

        if (!secondaryActionText.isNullOrBlank() && onSecondaryAction != null) {
            binding.btnSecondary.visibility = android.view.View.VISIBLE
            binding.btnSecondary.text = secondaryActionText
            binding.btnSecondary.setOnClickListener {
                dialog.dismiss()
                onSecondaryAction()
            }
        } else {
            binding.btnSecondary.visibility = android.view.View.GONE
        }

        val selected = preselectedKeys.toMutableSet()
        val adapter = PickAdapter(selected)
        binding.rvPickDocs.layoutManager = LinearLayoutManager(context)
        binding.rvPickDocs.adapter = adapter
        adapter.submitList(docs)

        binding.btnCancel.setOnClickListener { dialog.dismiss() }
        binding.btnDone.setOnClickListener {
            dialog.dismiss()
            onDone(selected.toSet())
        }
        dialog.show()
    }

    private class PickAdapter(
        private val selected: MutableSet<String>
    ) : ListAdapter<DocItem, PickAdapter.VH>(Diff) {

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val binding = ItemPickDocBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            return VH(binding)
        }

        override fun onBindViewHolder(holder: VH, position: Int) = holder.bind(getItem(position))

        inner class VH(private val binding: ItemPickDocBinding) : RecyclerView.ViewHolder(binding.root) {
            fun bind(item: DocItem) {
                binding.tvPickName.text = item.displayName
                binding.tvPickMeta.text = "${item.type.label} • ${DocFormatters.formatSize(item.sizeBytes)}"
                val checked = selected.contains(item.key)
                if (checked) {
                    binding.ivCheck.setBackgroundResource(R.drawable.bg_check_circle_on)
                    binding.ivCheck.setImageResource(R.drawable.ic_check)
                } else {
                    binding.ivCheck.setBackgroundResource(R.drawable.bg_check_circle_off)
                    binding.ivCheck.setImageDrawable(null)
                }
                binding.root.setOnClickListener {
                    if (selected.contains(item.key)) selected.remove(item.key) else selected.add(item.key)
                    notifyItemChanged(bindingAdapterPosition)
                }
            }
        }

        private object Diff : DiffUtil.ItemCallback<DocItem>() {
            override fun areItemsTheSame(a: DocItem, b: DocItem) = a.key == b.key
            override fun areContentsTheSame(a: DocItem, b: DocItem) = a == b
        }
    }
}
