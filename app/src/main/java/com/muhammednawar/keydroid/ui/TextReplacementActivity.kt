package com.muhammednawar.keydroid.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.muhammednawar.keydroid.KeydroidApp
import com.muhammednawar.keydroid.data.ClipDatabase
import com.muhammednawar.keydroid.data.TextReplacementItem
import com.muhammednawar.keydroid.databinding.ActivityTextReplacementBinding
import com.muhammednawar.keydroid.databinding.ItemTextReplacementBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class TextReplacementActivity : AppCompatActivity() {

    private lateinit var binding: ActivityTextReplacementBinding
    private lateinit var db: ClipDatabase
    private lateinit var adapter: ReplacementAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityTextReplacementBinding.inflate(layoutInflater)
        setContentView(binding.root)

        db = (application as KeydroidApp).database

        binding.btnBack.setOnClickListener { finish() }
        binding.btnAddReplacement.setOnClickListener { showEditorDialog(null) }

        adapter = ReplacementAdapter(
            onEdit = { showEditorDialog(it) },
            onDelete = { item ->
                lifecycleScope.launch(Dispatchers.IO) {
                    db.deleteReplacement(item.id)
                    withContext(Dispatchers.Main) { reload() }
                }
            }
        )

        binding.recyclerReplacements.layoutManager = LinearLayoutManager(this)
        binding.recyclerReplacements.adapter = adapter

        reload()
    }

    private fun reload() {
        lifecycleScope.launch {
            val items = withContext(Dispatchers.IO) { db.getAllReplacements() }
            adapter.submit(items)
        }
    }

    private fun showEditorDialog(existing: TextReplacementItem?) {
        val dp = resources.displayMetrics.density
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * dp).toInt(), (12 * dp).toInt(), (20 * dp).toInt(), (4 * dp).toInt())
        }

        val etPhrase = EditText(this).apply {
            hint = "العبارة الكاملة (مثال: السلام عليكم ورحمة الله)"
            setText(existing?.phrase.orEmpty())
        }
        val etShortcut = EditText(this).apply {
            hint = "الاختصار بدون مسافات (مثال: سل أو omw)"
            setText(existing?.shortcut.orEmpty())
        }

        container.addView(etPhrase)
        container.addView(etShortcut)

        MaterialAlertDialogBuilder(this)
            .setTitle(if (existing == null) "إضافة اختصار جديد" else "تعديل الاختصار")
            .setView(container)
            .setPositiveButton("حفظ") { _, _ ->
                val phrase = etPhrase.text.toString().trim()
                val shortcut = etShortcut.text.toString().trim()
                if (phrase.isEmpty() || shortcut.isEmpty() || shortcut.contains(' ')) {
                    Toast.makeText(this, "أدخل عبارة صحيحة واختصار بدون مسافات", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                lifecycleScope.launch(Dispatchers.IO) {
                    db.upsertReplacement(shortcut, phrase, existing?.id)
                    withContext(Dispatchers.Main) { reload() }
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private class ReplacementAdapter(
        private val onEdit: (TextReplacementItem) -> Unit,
        private val onDelete: (TextReplacementItem) -> Unit
    ) : RecyclerView.Adapter<ReplacementAdapter.VH>() {

        private var items: List<TextReplacementItem> = emptyList()

        fun submit(newItems: List<TextReplacementItem>) {
            items = newItems
            notifyDataSetChanged()
        }

        override fun getItemCount(): Int = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val b = ItemTextReplacementBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            return VH(b)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            val item = items[position]
            holder.binding.tvShortcut.text = item.shortcut
            holder.binding.tvPhrase.text = item.phrase
            holder.binding.root.setOnClickListener { onEdit(item) }
            holder.binding.btnDeleteReplacement.setOnClickListener { onDelete(item) }
        }

        class VH(val binding: ItemTextReplacementBinding) : RecyclerView.ViewHolder(binding.root)
    }
}
