package com.muhammednawar.keydroid.ui

import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable
import android.text.format.DateUtils
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.muhammednawar.keydroid.R
import com.muhammednawar.keydroid.data.ClipClassifier
import com.muhammednawar.keydroid.data.ClipItem
import com.muhammednawar.keydroid.databinding.ItemClipBinding

class ClipAdapter(
    private val onCopy: (ClipItem) -> Unit,
    private val onOpenDetail: (ClipItem) -> Unit,
    private val onOpenLink: (String) -> Unit,
    private val onTogglePin: (ClipItem) -> Unit,
    private val onDelete: (ClipItem) -> Unit
) : ListAdapter<ClipItem, ClipAdapter.ClipViewHolder>(DIFF) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ClipViewHolder {
        val binding = ItemClipBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return ClipViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ClipViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class ClipViewHolder(
        private val binding: ItemClipBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: ClipItem) {
            val ctx = binding.root.context
            val isDark = (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
            val dp = ctx.resources.displayMetrics.density

            binding.tvCategoryBadge.text = item.category.label
            binding.tvCategoryBadge.setTextColor(item.category.badgeTextColor(isDark))
            binding.tvCategoryBadge.background = GradientDrawable().apply {
                setColor(item.category.badgeBgColor(isDark))
                cornerRadius = 7f * dp
            }

            binding.tvTimestamp.text = DateUtils.getRelativeTimeSpanString(
                item.updatedAt,
                System.currentTimeMillis(),
                DateUtils.MINUTE_IN_MILLIS,
                DateUtils.FORMAT_ABBREV_RELATIVE
            )

            binding.tvContent.text = item.content

            val pinColor = ContextCompat.getColor(
                ctx,
                if (item.pinned) R.color.ios_orange else R.color.ios_text_secondary
            )
            binding.btnPin.setColorFilter(pinColor)

            val url = ClipClassifier.extractFirstUrl(item.content)
            if (url != null) {
                binding.btnOpenLink.visibility = View.VISIBLE
                binding.btnOpenLink.setOnClickListener { onOpenLink(url) }
            } else {
                binding.btnOpenLink.visibility = View.GONE
                binding.btnOpenLink.setOnClickListener(null)
            }

            binding.root.setOnClickListener { onCopy(item) }
            binding.root.setOnLongClickListener {
                onOpenDetail(item)
                true
            }
            binding.btnCopy.setOnClickListener { onCopy(item) }
            binding.btnPin.setOnClickListener { onTogglePin(item) }
            binding.btnDelete.setOnClickListener { onDelete(item) }
        }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<ClipItem>() {
            override fun areItemsTheSame(oldItem: ClipItem, newItem: ClipItem): Boolean =
                oldItem.id == newItem.id

            override fun areContentsTheSame(oldItem: ClipItem, newItem: ClipItem): Boolean =
                oldItem == newItem
        }
    }
}
