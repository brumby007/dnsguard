package com.dnsguard.ui

import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.dnsguard.R
import com.dnsguard.core.RuleImporter
import com.dnsguard.core.Subscriptions
import com.dnsguard.data.Db
import com.dnsguard.data.SubItem
import com.dnsguard.databinding.DialogImportBinding
import com.dnsguard.databinding.DialogSubBinding
import com.dnsguard.databinding.FragmentRulesBinding
import com.dnsguard.rules.RuleEngine
import com.dnsguard.rules.RuleParser
import com.dnsguard.ui.adapter.RuleAdapter
import com.dnsguard.ui.adapter.SubAdapter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class RulesFragment : Fragment() {

    private var _b: FragmentRulesBinding? = null
    private val b get() = _b!!
    private var ruleAdapter: RuleAdapter? = null
    private var subAdapter: SubAdapter? = null

    private var importBinding: DialogImportBinding? = null
    private var previewJob: Job? = null

    private val filePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importFromUri(uri)
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, saved: Bundle?): View {
        _b = FragmentRulesBinding.inflate(inflater, container, false)
        return b.root
    }

    override fun onViewCreated(view: View, saved: Bundle?) {
        ruleAdapter = RuleAdapter(
            onToggle = { r, on ->
                lifecycleScope.launch {
                    withContext(Dispatchers.IO) {
                        Db.setRuleEnabled(r.id, on)
                        RuleEngine.reload()
                    }
                    load()
                }
            },
            onDelete = { r ->
                lifecycleScope.launch {
                    withContext(Dispatchers.IO) {
                        Db.deleteRule(r.id)
                        RuleEngine.reload()
                    }
                    load()
                }
            }
        )
        subAdapter = SubAdapter(
            onToggle = { s, on ->
                lifecycleScope.launch {
                    withContext(Dispatchers.IO) {
                        Db.setSubEnabled(s.id, on)
                        if (!on) Db.deleteRulesByList(s.id)
                        RuleEngine.reload()
                    }
                    load()
                }
            },
            onUpdate = { s -> updateSubscription(s) },
            onDelete = { s -> confirmDeleteSub(s) }
        )

        b.rvRules.layoutManager = LinearLayoutManager(requireContext())
        b.rvRules.adapter = ruleAdapter
        b.rvRules.itemAnimator = null
        b.rvSubs.layoutManager = LinearLayoutManager(requireContext())
        b.rvSubs.adapter = subAdapter
        b.rvSubs.itemAnimator = null

        b.toggleGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            val custom = checkedId == R.id.btnCustom
            b.paneCustom.visibility = if (custom) View.VISIBLE else View.GONE
            b.paneSub.visibility = if (custom) View.GONE else View.VISIBLE
            load()
        }

        b.btnAddRule.setOnClickListener { addRule() }
        b.etRule.setOnEditorActionListener { _, _, _ ->
            addRule(); true
        }
        b.btnAddSub.setOnClickListener { showAddSubDialog() }
        b.btnImport.setOnClickListener { showImportDialog() }

        load()
    }

    override fun onResume() {
        super.onResume()
        load()
    }

    override fun onDestroyView() {
        _b = null
        super.onDestroyView()
    }

    private fun load() {
        if (_b == null) return
        lifecycleScope.launch {
            val (rules, subs, total) = withContext(Dispatchers.IO) {
                Triple(Db.userRules(), Db.allSubs(), RuleEngine.totalRules)
            }
            if (_b == null) return@launch
            ruleAdapter?.submit(rules)
            subAdapter?.submit(subs)
            b.tvRuleTotal.text = getString(R.string.rules_total, total)
            b.tvRuleEmpty.visibility = if (rules.isEmpty()) View.VISIBLE else View.GONE
            b.tvSubEmpty.visibility = if (subs.isEmpty()) View.VISIBLE else View.GONE
        }
    }

    private fun addRule() {
        val text = b.etRule.text?.toString()?.trim().orEmpty()
        if (text.isEmpty()) return
        val parsed = RuleParser.parse(text)
        if (parsed == null) {
            Toast.makeText(requireContext(), "无法识别的规则格式，试试 ||example.com^", Toast.LENGTH_SHORT).show()
            return
        }
        lifecycleScope.launch {
            val added = withContext(Dispatchers.IO) {
                val id = Db.insertRule(parsed)
                if (id > 0) RuleEngine.reload()
                id > 0
            }
            if (_b == null) return@launch
            if (added) {
                b.etRule.setText("")
                load()
            } else {
                Toast.makeText(requireContext(), "该规则已存在", Toast.LENGTH_SHORT).show()
            }
        }
    }

    // ---------------- 批量导入 ----------------

    private fun showImportDialog() {
        val d = DialogImportBinding.inflate(layoutInflater)
        importBinding = d
        d.tvPreview.text = ""

        fun refreshPreview() {
            previewJob?.cancel()
            val text = d.etRules.text?.toString().orEmpty()
            if (text.isBlank()) {
                d.tvPreview.text = ""
                return
            }
            previewJob = lifecycleScope.launch {
                delay(250)
                val rules = withContext(Dispatchers.Default) { RuleImporter.parseLines(text, 0) }
                if (importBinding !== d) return@launch
                val white = rules.count { it.whitelist }
                val regex = rules.count { it.kind != com.dnsguard.data.RuleKind.SUFFIX }
                d.tvPreview.text = buildString {
                    append("识别到 ").append(rules.size).append(" 条有效规则")
                    if (white > 0) append(" · 白名单 ").append(white)
                    if (regex > 0) append(" · 正则/通配 ").append(regex)
                    if (rules.isEmpty()) append("（未识别到，请检查格式）")
                }
            }
        }

        d.etRules.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b2: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b2: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) = refreshPreview()
        })

        d.btnPaste.setOnClickListener {
            val text = readClipboard()
            if (text.isNullOrBlank()) {
                Toast.makeText(requireContext(), "剪贴板是空的", Toast.LENGTH_SHORT).show()
            } else {
                appendText(d, text)
            }
        }
        d.btnPickFile.setOnClickListener {
            runCatching { filePicker.launch(arrayOf("text/plain", "*/*")) }
                .onFailure { Toast.makeText(requireContext(), "无法打开文件选择器", Toast.LENGTH_SHORT).show() }
        }
        d.tvClear.setOnClickListener {
            d.etRules.setText("")
            d.tvPreview.text = ""
        }

        val dialog = AlertDialog.Builder(requireContext())
            .setTitle("批量导入规则")
            .setView(d.root)
            .setPositiveButton("导入", null)
            .setNegativeButton(R.string.btn_cancel, null)
            .create()

        dialog.setOnDismissListener { importBinding = null }
        dialog.setOnShowListener {
            dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val text = d.etRules.text?.toString().orEmpty()
                if (text.isBlank()) {
                    Toast.makeText(requireContext(), "请先粘贴或选择规则内容", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                dialog.dismiss()
                doImport(text)
            }
        }
        dialog.show()
    }

    private fun appendText(d: DialogImportBinding, text: String) {
        val cur = d.etRules.text?.toString().orEmpty()
        d.etRules.setText(if (cur.isBlank()) text else "$cur\n$text")
        d.etRules.setSelection(d.etRules.text?.length ?: 0)
    }

    private fun readClipboard(): String? {
        return runCatching {
            val cm = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.primaryClip?.getItemAt(0)?.coerceToText(requireContext())?.toString()
        }.getOrNull()
    }

    private fun importFromUri(uri: Uri) {
        val ctx = requireContext().applicationContext
        lifecycleScope.launch {
            val text = withContext(Dispatchers.IO) {
                runCatching {
                    ctx.contentResolver.openInputStream(uri)?.use { input ->
                        val bytes = input.readBytes()
                        if (bytes.size > 20 * 1024 * 1024) null
                        else String(bytes, Charsets.UTF_8)
                    }
                }.getOrNull()
            }
            val d = importBinding
            if (d == null || !isAdded) return@launch
            if (text.isNullOrBlank()) {
                Toast.makeText(requireContext(), "文件读取失败或超过 20MB", Toast.LENGTH_SHORT).show()
                return@launch
            }
            appendText(d, text)
        }
    }

    private fun doImport(text: String) {
        val ctx = requireContext()
        Toast.makeText(ctx, "正在导入…", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val (added, parsed) = withContext(Dispatchers.IO) {
                val rules = RuleImporter.parseLines(text, 0)
                val n = if (rules.isEmpty()) 0 else Db.insertRules(rules)
                if (n > 0) RuleEngine.reload()
                n to rules.size
            }
            if (!isAdded) return@launch
            val msg = when {
                parsed == 0 -> "没有识别到有效规则，请检查格式"
                added == 0 -> "共 $parsed 条，全部已存在，无需重复导入"
                parsed > added -> "已导入 $added 条，跳过 ${parsed - added} 条重复"
                else -> "已导入 $added 条规则"
            }
            Toast.makeText(requireContext(), msg, Toast.LENGTH_LONG).show()
            load()
        }
    }

    private fun showAddSubDialog() {
        val dlgBinding = DialogSubBinding.inflate(layoutInflater)
        val dialog = AlertDialog.Builder(requireContext())
            .setTitle(R.string.sub_add)
            .setView(dlgBinding.root)
            .setPositiveButton(R.string.rules_add, null)
            .setNegativeButton(R.string.btn_cancel, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = dlgBinding.etName.text?.toString()?.trim().orEmpty()
                val url = dlgBinding.etUrl.text?.toString()?.trim().orEmpty()
                if (url.isEmpty() || !(url.startsWith("http://") || url.startsWith("https://"))) {
                    dlgBinding.tilUrl.error = "请填写 http/https 开头的地址"
                    return@setOnClickListener
                }
                dialog.dismiss()
                val finalName = name.ifEmpty { url.substringAfter("://").substringBefore("/").take(24) }
                addSubscription(finalName, url)
            }
        }
        dialog.show()
    }

    private fun addSubscription(name: String, url: String) {
        val ctx = requireContext()
        Toast.makeText(ctx, "正在下载规则…", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                val id = Db.addSub(name, url)
                if (id <= 0L) return@withContext "订阅已存在"
                val sub = SubItem(id = id, name = name, url = url)
                val (count, err) = Subscriptions.update(ctx.applicationContext, sub)
                if (err != null) {
                    Db.deleteSub(id)
                    err
                } else {
                    RuleEngine.reload()
                    "已导入 $count 条规则"
                }
            }
            if (_b == null) return@launch
            Toast.makeText(requireContext(), result, Toast.LENGTH_SHORT).show()
            load()
        }
    }

    private fun updateSubscription(s: SubItem) {
        val ctx = requireContext()
        Toast.makeText(ctx, "正在更新 ${s.name}…", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val msg = withContext(Dispatchers.IO) {
                val (count, err) = Subscriptions.update(ctx.applicationContext, s)
                if (err != null) err else {
                    RuleEngine.reload()
                    "已更新为 $count 条规则"
                }
            }
            if (_b == null) return@launch
            Toast.makeText(requireContext(), msg, Toast.LENGTH_SHORT).show()
            load()
        }
    }

    private fun confirmDeleteSub(s: SubItem) {
        AlertDialog.Builder(requireContext())
            .setTitle("删除订阅")
            .setMessage("将同时删除该订阅导入的 ${s.count} 条规则，确定吗？")
            .setPositiveButton(R.string.btn_delete) { _, _ ->
                lifecycleScope.launch {
                    withContext(Dispatchers.IO) {
                        Db.deleteSub(s.id)
                        RuleEngine.reload()
                    }
                    load()
                }
            }
            .setNegativeButton(R.string.btn_cancel, null)
            .show()
    }
}
