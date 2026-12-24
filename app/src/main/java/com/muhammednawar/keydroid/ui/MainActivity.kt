package com.muhammednawar.keydroid.ui

import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.muhammednawar.keydroid.BuildConfig
import com.muhammednawar.keydroid.KeydroidApp
import com.muhammednawar.keydroid.R
import com.muhammednawar.keydroid.data.AppUpdateInfo
import com.muhammednawar.keydroid.data.ClipCategory
import com.muhammednawar.keydroid.data.ClipClassifier
import com.muhammednawar.keydroid.data.ClipDatabase
import com.muhammednawar.keydroid.data.ClipItem
import com.muhammednawar.keydroid.data.ClipboardCaptureManager
import com.muhammednawar.keydroid.data.KeyboardPrefs
import com.muhammednawar.keydroid.data.UpdateChecker
import com.muhammednawar.keydroid.databinding.ActivityMainBinding
import com.muhammednawar.keydroid.export.ClipExporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity(), ClipboardCaptureManager.Listener {

    private lateinit var binding: ActivityMainBinding
    private lateinit var db: ClipDatabase
    private lateinit var prefs: KeyboardPrefs
    private lateinit var clipboardCapture: ClipboardCaptureManager
    private lateinit var adapter: ClipAdapter

    private var selectedCategory: ClipCategory = ClipCategory.ALL
    private var searchQuery: String = ""
    private var searchJob: Job? = null
    private var latestUpdateInfo: AppUpdateInfo? = null

    private val loadedItems = ArrayList<ClipItem>()
    private var isLoadingPage = false
    private var hasMorePages = true

    private var pendingSaveCategory: ClipCategory = ClipCategory.ALL
    private var pendingSaveFormat: ClipExporter.Format = ClipExporter.Format.TXT

    private val saveDocumentLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("*/*")
    ) { uri ->
        if (uri != null) {
            exportToDocumentUri(uri, pendingSaveCategory, pendingSaveFormat)
        }
    }

    private val importJsonLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            importFromJsonUri(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val app = application as KeydroidApp
        db = app.database
        prefs = app.prefs
        clipboardCapture = app.clipboardCapture

        setupBottomNav()
        setupClipboardTab()
        setupSetupTab()
        buildIosSettingsScreen()

        // If keyboard isn't enabled yet, start on Setup tab on first launch
        if (!isKeydroidEnabled()) {
            binding.bottomNav.selectedItemId = R.id.nav_setup
        }

        reloadAllClips()
        checkForUpdates(userInitiated = false)
    }

    override fun onStart() {
        super.onStart()
        clipboardCapture.addListener(this)
        updateImeStatusUi()
        reloadAllClips()
    }

    override fun onStop() {
        clipboardCapture.removeListener(this)
        super.onStop()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            updateImeStatusUi()
            clipboardCapture.captureNow(fromListener = false)
        }
    }

    override fun onClipboardUpdated(latestText: String?) {
        reloadAllClips()
    }

    // ==================== Bottom Navigation ====================

    private fun setupBottomNav() {
        binding.bottomNav.isItemActiveIndicatorEnabled = false
        binding.bottomNav.setOnItemSelectedListener { item ->
            binding.tabClipboard.visibility = if (item.itemId == R.id.nav_clipboard) View.VISIBLE else View.GONE
            binding.tabSettings.visibility = if (item.itemId == R.id.nav_settings) View.VISIBLE else View.GONE
            binding.tabSetup.visibility = if (item.itemId == R.id.nav_setup) View.VISIBLE else View.GONE
            if (item.itemId == R.id.nav_clipboard) {
                reloadAllClips()
            } else if (item.itemId == R.id.nav_setup) {
                updateImeStatusUi()
            }
            true
        }
    }

    // ==================== TAB 1: CLIPBOARD (All Cliproid Features) ====================

    private fun setupClipboardTab() {
        adapter = ClipAdapter(
            onCopy = { item ->
                clipboardCapture.copyFromApp(item.content)
                toast("تم النسخ")
            },
            onOpenDetail = { item -> showItemDetailDialog(item) },
            onOpenLink = { url -> openUrl(url) },
            onTogglePin = { item ->
                lifecycleScope.launch(Dispatchers.IO) {
                    db.togglePin(item.id)
                    withContext(Dispatchers.Main) { reloadAllClips() }
                }
            },
            onDelete = { item ->
                lifecycleScope.launch(Dispatchers.IO) {
                    db.delete(item.id)
                    withContext(Dispatchers.Main) { reloadAllClips() }
                }
            }
        )

        val lm = LinearLayoutManager(this)
        binding.recyclerClips.layoutManager = lm
        binding.recyclerClips.adapter = adapter
        binding.recyclerClips.itemAnimator = null

        binding.recyclerClips.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (dy <= 0 || isLoadingPage || !hasMorePages) return
                val total = lm.itemCount
                val lastVisible = lm.findLastVisibleItemPosition()
                if (lastVisible >= total - 10) {
                    loadNextPage()
                }
            }
        })

        binding.etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val q = s?.toString().orEmpty()
                binding.btnClearSearch.visibility = if (q.isEmpty()) View.GONE else View.VISIBLE
                searchJob?.cancel()
                searchJob = lifecycleScope.launch {
                    delay(180)
                    searchQuery = q
                    reloadListOnly()
                }
            }
        })

        binding.btnClearSearch.setOnClickListener { binding.etSearch.setText("") }
        binding.btnExport.setOnClickListener { showExportDialog() }
        binding.btnMore.setOnClickListener { showMoreMenu(it) }
        binding.btnImeBannerAction.setOnClickListener {
            binding.bottomNav.selectedItemId = R.id.nav_setup
        }
    }

    private fun reloadAllClips() {
        lifecycleScope.launch {
            val counts = withContext(Dispatchers.IO) { db.getCategoryCounts() }
            val total = counts[ClipCategory.ALL] ?: 0
            binding.tvTotalCount.text = total.toString()
            rebuildCategoryChips(counts)
            reloadListOnly()
        }
    }

    private fun rebuildCategoryChips(counts: Map<ClipCategory, Int>) {
        if (selectedCategory != ClipCategory.ALL && (counts[selectedCategory] ?: 0) == 0) {
            selectedCategory = ClipCategory.ALL
        }

        val group = binding.chipGroupCategories
        group.setOnCheckedStateChangeListener(null)
        group.removeAllViews()

        val ordered = ClipCategory.entries.filter { cat ->
            cat == ClipCategory.ALL || (counts[cat] ?: 0) > 0
        }

        for (cat in ordered) {
            val count = counts[cat] ?: 0
            val selected = (cat == selectedCategory)
            val chip = Chip(this).apply {
                id = View.generateViewId()
                text = "${cat.label} ($count)"
                tag = cat
                isCheckable = true
                isCheckedIconVisible = false
                isChecked = selected
                setChipBackgroundColorResource(if (selected) R.color.ios_blue else R.color.ios_card)
                setTextColor(
                    if (selected) android.graphics.Color.WHITE
                    else ContextCompat.getColor(context, R.color.ios_text_primary)
                )
                chipStrokeWidth = 0f
            }
            group.addView(chip)
        }

        group.setOnCheckedStateChangeListener { chipGroup, checkedIds ->
            val checkedId = checkedIds.firstOrNull() ?: return@setOnCheckedStateChangeListener
            val chip = chipGroup.findViewById<Chip>(checkedId) ?: return@setOnCheckedStateChangeListener
            val cat = chip.tag as? ClipCategory ?: return@setOnCheckedStateChangeListener
            if (cat != selectedCategory) {
                selectedCategory = cat
                updateChipStyles(chipGroup)
                reloadListOnly()
            }
        }
    }

    private fun updateChipStyles(group: ChipGroup) {
        for (i in 0 until group.childCount) {
            val chip = group.getChildAt(i) as? Chip ?: continue
            val isSelected = chip.tag == selectedCategory
            chip.setChipBackgroundColorResource(if (isSelected) R.color.ios_blue else R.color.ios_card)
            chip.setTextColor(
                if (isSelected) android.graphics.Color.WHITE
                else ContextCompat.getColor(this, R.color.ios_text_primary)
            )
        }
    }

    private fun reloadListOnly() {
        loadedItems.clear()
        hasMorePages = true
        isLoadingPage = false
        loadNextPage(scrollToTop = true)
    }

    private fun loadNextPage(scrollToTop: Boolean = false) {
        if (isLoadingPage || !hasMorePages) return
        isLoadingPage = true
        val offset = loadedItems.size
        val cat = selectedCategory
        val query = searchQuery

        lifecycleScope.launch {
            val page = withContext(Dispatchers.IO) {
                db.query(cat, query, PAGE_SIZE, offset)
            }
            if (cat != selectedCategory || query != searchQuery) {
                isLoadingPage = false
                return@launch
            }
            if (page.size < PAGE_SIZE) {
                hasMorePages = false
            }
            loadedItems.addAll(page)
            adapter.submitList(loadedItems.toList()) {
                if (scrollToTop && loadedItems.isNotEmpty()) {
                    binding.recyclerClips.scrollToPosition(0)
                }
            }
            binding.emptyView.visibility = if (loadedItems.isEmpty()) View.VISIBLE else View.GONE
            isLoadingPage = false
        }
    }

    private fun showItemDetailDialog(item: ClipItem) {
        val url = ClipClassifier.extractFirstUrl(item.content)
        val builder = MaterialAlertDialogBuilder(this)
            .setTitle(item.category.label)
            .setMessage(item.content)
            .setPositiveButton("نسخ") { _, _ ->
                clipboardCapture.copyFromApp(item.content)
                toast("تم النسخ")
            }
            .setNeutralButton("مشاركة") { _, _ ->
                val share = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, item.content)
                }
                startActivity(Intent.createChooser(share, "مشاركة النسخة"))
            }

        if (url != null) {
            builder.setNegativeButton("فتح الرابط") { _, _ -> openUrl(url) }
        } else {
            builder.setNegativeButton("إغلاق", null)
        }

        val dialog = builder.show()
        dialog.findViewById<TextView>(android.R.id.message)?.setTextIsSelectable(true)
    }

    private fun showExportDialog() {
        val currentCat = selectedCategory
        val scopes = if (currentCat == ClipCategory.ALL) {
            arrayOf("كل الهيستوري")
        } else {
            arrayOf("كل الهيستوري", "التصنيف الحالي فقط (${currentCat.label})")
        }
        var chosenScope = 0
        val formats = ClipExporter.Format.entries.toTypedArray()
        val formatLabels = formats.map { it.label }.toTypedArray()

        if (scopes.size > 1) {
            MaterialAlertDialogBuilder(this)
                .setTitle("تصدير وإرسال الهيستوري")
                .setSingleChoiceItems(scopes, 0) { _, which -> chosenScope = which }
                .setPositiveButton("التالي") { _, _ ->
                    val targetCat = if (chosenScope == 0) ClipCategory.ALL else currentCat
                    showFormatAndActionDialog(targetCat, formats, formatLabels)
                }
                .setNegativeButton("إلغاء", null)
                .show()
        } else {
            showFormatAndActionDialog(ClipCategory.ALL, formats, formatLabels)
        }
    }

    private fun showFormatAndActionDialog(
        category: ClipCategory,
        formats: Array<ClipExporter.Format>,
        formatLabels: Array<String>
    ) {
        var chosenFormatIndex = 0
        MaterialAlertDialogBuilder(this)
            .setTitle("اختر صيغة التصدير (${category.label})")
            .setSingleChoiceItems(formatLabels, 0) { _, which -> chosenFormatIndex = which }
            .setPositiveButton("مشاركة مباشرة") { _, _ ->
                shareExportFile(category, formats[chosenFormatIndex])
            }
            .setNeutralButton("حفظ على الموبايل") { _, _ ->
                pendingSaveCategory = category
                pendingSaveFormat = formats[chosenFormatIndex]
                saveDocumentLauncher.launch(
                    ClipExporter.suggestedFileName(category, pendingSaveFormat)
                )
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun shareExportFile(category: ClipCategory, format: ClipExporter.Format) {
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { ClipExporter.exportToCacheFile(this@MainActivity, db, category, format) }
            }
            result.onSuccess { (file, count) ->
                if (count == 0) {
                    toast("مفيش نسخ للتصدير")
                    return@onSuccess
                }
                val uri = FileProvider.getUriForFile(
                    this@MainActivity,
                    "${packageName}.fileprovider",
                    file
                )
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = format.mime
                    putExtra(Intent.EXTRA_STREAM, uri)
                    putExtra(Intent.EXTRA_SUBJECT, "Keydroid Export ($count)")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivity(Intent.createChooser(shareIntent, "إرسال $count نسخة"))
            }.onFailure {
                toast("فشل التصدير: ${it.message}")
            }
        }
    }

    private fun exportToDocumentUri(
        uri: Uri,
        category: ClipCategory,
        format: ClipExporter.Format
    ) {
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    contentResolver.openOutputStream(uri)?.use { os ->
                        ClipExporter.exportToStream(db, category, format, os)
                    } ?: 0
                }
            }
            result.onSuccess { count -> toast("تم حفظ $count نسخة بنجاح") }
                .onFailure { toast("فشل الحفظ: ${it.message}") }
        }
    }

    private fun importFromJsonUri(uri: Uri) {
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val items = contentResolver.openInputStream(uri)?.use {
                        ClipExporter.parseJsonBackup(it)
                    }.orEmpty()
                    db.importItems(items)
                }
            }
            result.onSuccess { imported ->
                toast("تم استيراد $imported نسخة جديدة")
                reloadAllClips()
            }.onFailure {
                toast("فشل الاستيراد: تأكد إن الملف JSON من Keydroid أو Cliproid")
            }
        }
    }

    private fun showMoreMenu(anchor: View) {
        val menu = PopupMenu(this, anchor)
        menu.menu.add(0, 1, 0, "استيراد نسخة احتياطية (JSON)")
        menu.menu.add(0, 2, 1, "إعادة تصنيف الكل")
        menu.menu.add(0, 3, 2, "مسح التصنيف الحالي / الكل")

        menu.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> importJsonLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                2 -> {
                    lifecycleScope.launch {
                        val updated = withContext(Dispatchers.IO) { db.reclassifyAll() }
                        toast("تم تحديث تصنيف $updated عنصر")
                        reloadAllClips()
                    }
                }
                3 -> confirmClearAll()
            }
            true
        }
        menu.show()
    }

    private fun confirmClearAll() {
        val target = selectedCategory
        val msg = if (target == ClipCategory.ALL) {
            "هل أنت متأكد من مسح كل سجل الحافظة نهائياً؟"
        } else {
            "هل أنت متأكد من مسح كل العناصر داخل (${target.label})؟"
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("تأكيد المسح")
            .setMessage(msg)
            .setPositiveButton("مسح") { _, _ ->
                lifecycleScope.launch(Dispatchers.IO) {
                    db.clearCategory(target)
                    withContext(Dispatchers.Main) {
                        toast("تم المسح")
                        reloadAllClips()
                    }
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    // ==================== TAB 2: FULL iOS KEYBOARD SETTINGS REPLICA ====================

    private fun buildIosSettingsScreen() {
        val root = binding.settingsContainer
        // Keep only the first child (the large title TextView)
        while (root.childCount > 1) {
            root.removeViewAt(1)
        }

        // Section 1: Languages & Text Replacement (top section in iOS Settings > Keyboard)
        addSectionHeader(root, "اللغات والاختصارات")
        addSettingsCard(root) { card ->
            addChoiceRow(
                card,
                title = "تخطيط الكيبورد العربي",
                currentValue = if (prefs.arabicLayoutStyle == KeyboardPrefs.ArabicLayoutStyle.IOS_STANDARD)
                    "iOS القياسي" else "عربي PC"
            ) {
                val options = arrayOf("iOS القياسي (نفس الآيفون بالظبط)", "عربي PC")
                val cur = if (prefs.arabicLayoutStyle == KeyboardPrefs.ArabicLayoutStyle.IOS_STANDARD) 0 else 1
                MaterialAlertDialogBuilder(this)
                    .setTitle("تخطيط الكيبورد العربي")
                    .setSingleChoiceItems(options, cur) { d, which ->
                        prefs.arabicLayoutStyle = if (which == 0)
                            KeyboardPrefs.ArabicLayoutStyle.IOS_STANDARD else KeyboardPrefs.ArabicLayoutStyle.ARABIC_PC
                        d.dismiss()
                        buildIosSettingsScreen()
                    }
                    .show()
            }
            addDivider(card)
            addSwitchRow(
                card,
                title = "أرقام عربية (١٢٣)",
                subtitle = "إظهار الأرقام الهندية ١٢٣ في الوضع العربي بدل 123",
                checked = prefs.arabicIndicDigits
            ) { prefs.arabicIndicDigits = it }
            addDivider(card)
            addChoiceRow(
                card,
                title = "استبدال النص (Text Replacement)",
                currentValue = "إدارة ❯"
            ) {
                startActivity(Intent(this, TextReplacementActivity::class.java))
            }
        }

        // Section 2: ALL KEYBOARDS (exact iOS Settings > General > Keyboard toggles!)
        addSectionHeader(root, "كل لوحات المفاتيح (All Keyboards)")
        addSettingsCard(root) { card ->
            addSwitchRow(card, "الحروف الكبيرة تلقائياً (Auto-Capitalization)", null, prefs.autoCapitalization) {
                prefs.autoCapitalization = it
            }
            addDivider(card)
            addSwitchRow(card, "التصحيح التلقائي (Auto-Correction)", null, prefs.autoCorrection) {
                prefs.autoCorrection = it
            }
            addDivider(card)
            addSwitchRow(card, "النص التنبؤي (Predictive / QuickType)", null, prefs.predictiveText) {
                prefs.predictiveText = it
            }
            addDivider(card)
            addSwitchRow(card, "تفعيل Caps Lock بالضغط المزدوج على Shift", null, prefs.enableCapsLock) {
                prefs.enableCapsLock = it
            }
            addDivider(card)
            addSwitchRow(card, "علامات الترقيم الذكية (Smart Punctuation)", "تحويل -- إلى — وعلامات التنصيص الذكية", prefs.smartPunctuation) {
                prefs.smartPunctuation = it
            }
            addDivider(card)
            addSwitchRow(card, "معاينة الحرف عند الضغط (Character Preview)", null, prefs.characterPreview) {
                prefs.characterPreview = it
            }
            addDivider(card)
            addSwitchRow(card, "اختصار النقطة \".\" بالضغط المزدوج على المسافة", null, prefs.periodShortcut) {
                prefs.periodShortcut = it
            }
            addDivider(card)
            addSwitchRow(card, "تحريك المؤشر من المسافة (Spacebar Trackpad)", "اضغط مطوّلاً على المسطرة وحرّك إصبعك", prefs.spacebarTrackpad) {
                prefs.spacebarTrackpad = it
            }
            addDivider(card)
            addSwitchRow(card, "الحذف الذكي بالكلمة عند الضغط المطوّل", null, prefs.smartDelete) {
                prefs.smartDelete = it
            }
        }

        // Section 3: Sound & Haptics
        addSectionHeader(root, "الصوت والاهتزاز (Sound & Haptics)")
        addSettingsCard(root) { card ->
            addSwitchRow(card, "صوت ضغط المفاتيح (Keyboard Clicks)", null, prefs.keyClickSound) {
                prefs.keyClickSound = it
            }
            addDivider(card)
            addSwitchRow(card, "الاهتزاز اللمسي (Haptic Feedback)", null, prefs.hapticFeedback) {
                prefs.hapticFeedback = it
            }
        }

        // Section 4: Appearance & Layout
        addSectionHeader(root, "المظهر والتخطيط")
        addSettingsCard(root) { card ->
            val themeLabel = when (prefs.themeMode) {
                KeyboardPrefs.ThemeMode.AUTO -> "تلقائي مع النظام"
                KeyboardPrefs.ThemeMode.LIGHT -> "فاتح (iOS Light)"
                KeyboardPrefs.ThemeMode.DARK -> "داكن (iOS Dark)"
            }
            addChoiceRow(card, "مظهر الكيبورد", themeLabel) {
                val modes = KeyboardPrefs.ThemeMode.entries.toTypedArray()
                val labels = arrayOf("تلقائي مع النظام", "فاتح (iOS Light)", "داكن (iOS Dark)")
                MaterialAlertDialogBuilder(this)
                    .setTitle("مظهر الكيبورد")
                    .setSingleChoiceItems(labels, modes.indexOf(prefs.themeMode)) { d, w ->
                        prefs.themeMode = modes[w]
                        d.dismiss()
                        buildIosSettingsScreen()
                    }
                    .show()
            }
            addDivider(card)

            val heightLabel = when (prefs.keyboardHeight) {
                KeyboardPrefs.KeyboardHeight.COMPACT -> "مضغوط"
                KeyboardPrefs.KeyboardHeight.NORMAL -> "عادي (iOS)"
                KeyboardPrefs.KeyboardHeight.TALL -> "طويل"
            }
            addChoiceRow(card, "ارتفاع الكيبورد", heightLabel) {
                val heights = KeyboardPrefs.KeyboardHeight.entries.toTypedArray()
                val labels = arrayOf("مضغوط", "عادي (iOS)", "طويل")
                MaterialAlertDialogBuilder(this)
                    .setTitle("ارتفاع الكيبورد")
                    .setSingleChoiceItems(labels, heights.indexOf(prefs.keyboardHeight)) { d, w ->
                        prefs.keyboardHeight = heights[w]
                        d.dismiss()
                        buildIosSettingsScreen()
                    }
                    .show()
            }
            addDivider(card)

            val oneHandLabel = when (prefs.oneHandedMode) {
                KeyboardPrefs.OneHandedMode.OFF -> "إيقاف"
                KeyboardPrefs.OneHandedMode.LEFT -> "يد يسرى"
                KeyboardPrefs.OneHandedMode.RIGHT -> "يد يمنى"
            }
            addChoiceRow(card, "وضع اليد الواحدة (One-Handed)", oneHandLabel) {
                val modes = KeyboardPrefs.OneHandedMode.entries.toTypedArray()
                val labels = arrayOf("إيقاف", "يد يسرى", "يد يمنى")
                MaterialAlertDialogBuilder(this)
                    .setTitle("وضع اليد الواحدة")
                    .setSingleChoiceItems(labels, modes.indexOf(prefs.oneHandedMode)) { d, w ->
                        prefs.oneHandedMode = modes[w]
                        d.dismiss()
                        buildIosSettingsScreen()
                    }
                    .show()
            }
            addDivider(card)
            addSwitchRow(card, "إظهار صف الأرقام العلوي", "إيقاف للحفاظ على شكل كيبورد iOS الكلاسيكي", prefs.showNumberRow) {
                prefs.showNumberRow = it
            }
        }

        // Section 5: Clipboard (Cliproid)
        addSectionHeader(root, "الحافظة الذكية (Cliproid)")
        addSettingsCard(root) { card ->
            addSwitchRow(card, "حفظ النسخ تلقائياً في الخلفية", "يعمل تلقائياً أثناء استخدام كيبورد Keydroid", prefs.clipboardAutoSave) {
                prefs.clipboardAutoSave = it
            }
            addDivider(card)
            addSwitchRow(card, "تجاهل الباسوردات الحساسة", "تجاهل النصوص المصنفة كـ IS_SENSITIVE", prefs.skipSensitive) {
                prefs.skipSensitive = it
            }
            addDivider(card)
            addSwitchRow(card, "منع التكرار وتحديث الترتيب", null, prefs.deduplicate) {
                prefs.deduplicate = it
            }
            addDivider(card)
            addSwitchRow(card, "شريط اللصق السريع أعلى الكيبورد", "يعرض آخر نص منسوخ للّصق بضغطة واحدة", prefs.showQuickPasteBar) {
                prefs.showQuickPasteBar = it
            }
        }

        // Section 6: Reset Keyboard Dictionary (classic iOS setting)
        addSectionHeader(root, "القاموس والبيانات")
        addSettingsCard(root) { card ->
            val resetRow = TextView(this).apply {
                val dp = resources.displayMetrics.density
                text = "إعادة تعيين قاموس الكيبورد المتعلّم"
                setTextColor(ContextCompat.getColor(context, R.color.ios_red))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                setPadding((14 * dp).toInt(), (14 * dp).toInt(), (14 * dp).toInt(), (14 * dp).toInt())
                setOnClickListener {
                    MaterialAlertDialogBuilder(this@MainActivity)
                        .setTitle("إعادة تعيين القاموس")
                        .setMessage("سيتم مسح الكلمات التي تعلّمها الكيبورد من كتابتك فقط (لن يتم مسح سجل الحافظة).")
                        .setPositiveButton("إعادة تعيين") { _, _ ->
                            lifecycleScope.launch(Dispatchers.IO) {
                                db.resetLearnedWords()
                                prefs.dictionaryResetAt = System.currentTimeMillis()
                                withContext(Dispatchers.Main) { toast("تم مسح القاموس المتعلّم") }
                            }
                        }
                        .setNegativeButton("إلغاء", null)
                        .show()
                }
            }
            card.addView(resetRow)
        }
    }

    private fun addSectionHeader(parent: LinearLayout, title: String) {
        val dp = resources.displayMetrics.density
        val tv = TextView(this).apply {
            text = title
            setTextColor(ContextCompat.getColor(context, R.color.ios_text_secondary))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding((6 * dp).toInt(), (14 * dp).toInt(), (6 * dp).toInt(), (6 * dp).toInt())
        }
        parent.addView(tv)
    }

    private fun addSettingsCard(parent: LinearLayout, populate: (LinearLayout) -> Unit) {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = ContextCompat.getDrawable(context, R.drawable.bg_ios_card)
        }
        populate(card)
        parent.addView(card, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    }

    private fun addSwitchRow(
        card: LinearLayout,
        title: String,
        subtitle: String?,
        checked: Boolean,
        onToggle: (Boolean) -> Unit
    ) {
        val dp = resources.displayMetrics.density
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((14 * dp).toInt(), (10 * dp).toInt(), (12 * dp).toInt(), (10 * dp).toInt())
        }

        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = (10 * dp).toInt()
            }
        }
        textCol.addView(TextView(this).apply {
            text = title
            setTextColor(ContextCompat.getColor(context, R.color.ios_text_primary))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
        })
        if (!subtitle.isNullOrEmpty()) {
            textCol.addView(TextView(this).apply {
                text = subtitle
                setTextColor(ContextCompat.getColor(context, R.color.ios_text_secondary))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(0, (2 * dp).toInt(), 0, 0)
            })
        }

        val sw = MaterialSwitch(this).apply {
            isChecked = checked
            setOnCheckedChangeListener { _, isChecked -> onToggle(isChecked) }
        }

        row.addView(textCol)
        row.addView(sw)
        card.addView(row)
    }

    private fun addChoiceRow(
        card: LinearLayout,
        title: String,
        currentValue: String,
        onClick: () -> Unit
    ) {
        val dp = resources.displayMetrics.density
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((14 * dp).toInt(), (14 * dp).toInt(), (14 * dp).toInt(), (14 * dp).toInt())
            setOnClickListener { onClick() }
        }

        row.addView(TextView(this).apply {
            text = title
            setTextColor(ContextCompat.getColor(context, R.color.ios_text_primary))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })

        row.addView(TextView(this).apply {
            text = currentValue
            setTextColor(ContextCompat.getColor(context, R.color.ios_blue))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        })

        card.addView(row)
    }

    private fun addDivider(card: LinearLayout) {
        val dp = resources.displayMetrics.density
        val div = View(this).apply {
            setBackgroundColor(ContextCompat.getColor(context, R.color.ios_separator))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (0.7f * dp).toInt().coerceAtLeast(1)
            ).apply {
                marginStart = (14 * dp).toInt()
            }
        }
        card.addView(div)
    }

    // ==================== TAB 3: SETUP & STATUS ====================

    private fun setupSetupTab() {
        binding.btnEnableIme.setOnClickListener {
            runCatching {
                startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
            }.onFailure {
                toast("افتح الإعدادات > الإدارة العامة > قائمة لوحات المفاتيح")
            }
        }

        binding.btnSelectIme.setOnClickListener {
            val imm = getSystemService(InputMethodManager::class.java)
            imm?.showInputMethodPicker()
        }

        binding.tvAppVersion.text = "الإصدار الحالي: v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"
        binding.btnCheckUpdate.setOnClickListener { checkForUpdates(userInitiated = true) }
        binding.btnUpdateNow.setOnClickListener {
            latestUpdateInfo?.let { showUpdateDialog(it) } ?: checkForUpdates(userInitiated = true)
        }
    }

    private fun checkForUpdates(userInitiated: Boolean) {
        if (userInitiated) {
            binding.tvUpdateStatus.text = "جاري الفحص عن أحدث إصدار..."
        }
        lifecycleScope.launch {
            val info = withContext(Dispatchers.IO) { UpdateChecker.checkLatestRelease() }
            if (info == null) {
                if (userInitiated) {
                    binding.tvUpdateStatus.text = "تعذر الاتصال للتحقق من التحديثات"
                    toast("تعذر الاتصال بالإنترنت للتحقق من التحديث")
                } else {
                    binding.tvUpdateStatus.text = "اضغط فحص للتحقق من وجود تحديث جديد"
                }
                return@launch
            }

            latestUpdateInfo = info
            if (info.isUpdateAvailable) {
                binding.bannerUpdate.visibility = View.VISIBLE
                binding.tvUpdateBanner.text = "يتوفر تحديث جديد v${info.versionName} — تحديث مباشر بدون مسح الحافظة"
                binding.tvUpdateStatus.text = "يتوفر إصدار أحدث: v${info.versionName}"
                binding.tvUpdateStatus.setTextColor(ContextCompat.getColor(this@MainActivity, R.color.ios_blue))
                binding.btnCheckUpdate.text = "تحديث"
                binding.btnCheckUpdate.setOnClickListener { showUpdateDialog(info) }
                if (userInitiated) {
                    showUpdateDialog(info)
                }
            } else {
                binding.bannerUpdate.visibility = View.GONE
                binding.tvUpdateStatus.text = "أنت تستخدم أحدث إصدار بالفعل ✓"
                binding.tvUpdateStatus.setTextColor(ContextCompat.getColor(this@MainActivity, R.color.ios_green))
                if (userInitiated) {
                    toast("لديك أحدث إصدار (v${BuildConfig.VERSION_NAME}) ✓")
                }
            }
        }
    }

    private fun showUpdateDialog(info: AppUpdateInfo) {
        val msg = buildString {
            append("الإصدار الحالي: v${BuildConfig.VERSION_NAME}\n")
            append("الإصدار الجديد: v${info.versionName}\n\n")
            if (info.notes.isNotBlank()) {
                append(info.notes)
                append("\n\n")
            }
            append("سيتم التحديث مباشرة فوق النسخة الحالية بدون مسح أي عنصر من الحافظة.")
        }

        MaterialAlertDialogBuilder(this)
            .setTitle("تحديث جديد متاح (v${info.versionName})")
            .setMessage(msg)
            .setPositiveButton("تحديث الآن") { _, _ ->
                if (UpdateChecker.isInstalledFromPlayStore(this)) {
                    openUrl("https://play.google.com/store/apps/details?id=$packageName")
                } else {
                    openUrl(info.downloadUrl)
                }
            }
            .setNeutralButton("صفحة الإصدار") { _, _ ->
                openUrl(info.releasePageUrl)
            }
            .setNegativeButton("لاحقاً", null)
            .show()
    }

    private fun isKeydroidEnabled(): Boolean {
        val imm = getSystemService(InputMethodManager::class.java) ?: return false
        return imm.enabledInputMethodList.any { it.packageName == packageName }
    }

    private fun isKeydroidDefault(): Boolean {
        val defaultIme = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
        return defaultIme?.startsWith("$packageName/") == true
    }

    private fun updateImeStatusUi() {
        val enabled = isKeydroidEnabled()
        val selected = isKeydroidDefault()

        // Clipboard tab status banner
        when {
            enabled && selected -> {
                binding.tvImeStatus.text = "● كيبورد Keydroid مفعّل — حفظ الحافظة التلقائي شغال"
                binding.tvImeStatus.setTextColor(ContextCompat.getColor(this, R.color.ios_green))
                binding.btnImeBannerAction.visibility = View.GONE
            }
            enabled -> {
                binding.tvImeStatus.text = "Keydroid مفعّل — اختره ككيبورد افتراضي لبدء الحفظ"
                binding.tvImeStatus.setTextColor(ContextCompat.getColor(this, R.color.ios_orange))
                binding.btnImeBannerAction.visibility = View.VISIBLE
                binding.btnImeBannerAction.text = "اختيار"
                binding.btnImeBannerAction.setOnClickListener {
                    getSystemService(InputMethodManager::class.java)?.showInputMethodPicker()
                }
            }
            else -> {
                binding.tvImeStatus.text = "فعّل كيبورد Keydroid من الإعدادات ليبدأ حفظ الحافظة"
                binding.tvImeStatus.setTextColor(ContextCompat.getColor(this, R.color.ios_orange))
                binding.btnImeBannerAction.visibility = View.VISIBLE
                binding.btnImeBannerAction.text = "تفعيل"
                binding.btnImeBannerAction.setOnClickListener {
                    binding.bottomNav.selectedItemId = R.id.nav_setup
                }
            }
        }

        // Setup tab live checkmarks
        binding.tvStep1Title.text = if (enabled) {
            "✓ 1. Keydroid مفعّل في إعدادات النظام"
        } else {
            "1. تفعيل Keydroid في إعدادات النظام"
        }
        binding.tvStep1Title.setTextColor(
            ContextCompat.getColor(this, if (enabled) R.color.ios_green else R.color.ios_text_primary)
        )

        binding.tvStep2Title.text = if (selected) {
            "✓ 2. Keydroid هو الكيبورد الافتراضي الآن"
        } else {
            "2. اختيار Keydroid ككيبورد افتراضي"
        }
        binding.tvStep2Title.setTextColor(
            ContextCompat.getColor(this, if (selected) R.color.ios_green else R.color.ios_text_primary)
        )
    }

    private fun openUrl(url: String) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            .onFailure { toast("تعذر فتح الرابط") }
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    companion object {
        private const val PAGE_SIZE = 50
    }
}
