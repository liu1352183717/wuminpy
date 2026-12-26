package com.wumin.codeeditor

import com.wumin.core.ui.BaseHostActivity
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.TextView
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.wumin.core.AppConfig
import com.wumin.core.ServiceRegistry

class LspConfigActivity : BaseHostActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_lsp_config)
        applyPageChrome()
        findViewById<TextView>(com.wumin.core.ui.R.id.tv_page_title).text = "LSP 配置"
        findViewById<TextView>(com.wumin.core.ui.R.id.tv_page_subtitle).text =
            "配置 Python 语言服务器与检查工具"
        findViewById<View>(com.wumin.core.ui.R.id.btn_page_back).setOnClickListener { finish() }

        // LSP server address
        val serverLayout = findViewById<TextInputLayout>(R.id.lsp_server)
        val serverInput = serverLayout.editText as TextInputEditText
        serverInput.setText(AppConfig.lspServer)
        serverInput.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                AppConfig.lspServer = s?.toString() ?: ""
            }
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        })

        // LSP master enable — start/stop pylsp immediately
        findViewById<MaterialSwitch>(R.id.switch_lsp_enabled).apply {
            isChecked = AppConfig.lspEnabled
            setOnCheckedChangeListener { _, checked ->
                AppConfig.lspEnabled = checked
                val mgr = ServiceRegistry.INSTANCE.getOrNull(PylspServerManager::class.java)
                if (checked) {
                    mgr?.start()
                } else {
                    mgr?.stop()
                }
            }
        }

        // Lightweight linters
        findViewById<MaterialSwitch>(R.id.switch_pycodestyle).apply {
            isChecked = AppConfig.lspPycodestyle
            setOnCheckedChangeListener { _, checked -> AppConfig.lspPycodestyle = checked }
        }
        findViewById<MaterialSwitch>(R.id.switch_pyflakes).apply {
            isChecked = AppConfig.lspPyflakes
            setOnCheckedChangeListener { _, checked -> AppConfig.lspPyflakes = checked }
        }
        findViewById<MaterialSwitch>(R.id.switch_mccabe).apply {
            isChecked = AppConfig.lspMccabe
            setOnCheckedChangeListener { _, checked -> AppConfig.lspMccabe = checked }
        }

        // Heavy plugins (subprocess-based)
        findViewById<MaterialSwitch>(R.id.switch_pylint).apply {
            isChecked = AppConfig.lspPylint
            setOnCheckedChangeListener { _, checked -> AppConfig.lspPylint = checked }
        }
        findViewById<MaterialSwitch>(R.id.switch_autopep8).apply {
            isChecked = AppConfig.lspAutopep8
            setOnCheckedChangeListener { _, checked -> AppConfig.lspAutopep8 = checked }
        }
        findViewById<MaterialSwitch>(R.id.switch_yapf).apply {
            isChecked = AppConfig.lspYapf
            setOnCheckedChangeListener { _, checked -> AppConfig.lspYapf = checked }
        }
        findViewById<MaterialSwitch>(R.id.switch_black).apply {
            isChecked = AppConfig.lspBlack
            setOnCheckedChangeListener { _, checked -> AppConfig.lspBlack = checked }
        }
    }
}
