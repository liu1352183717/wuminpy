package com.wumin.ai;


import android.content.SharedPreferences;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.textfield.TextInputEditText;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class AIConfigActivity extends com.wumin.core.ui.BaseHostActivity {

    private Spinner spinnerProvider, spinnerModel;
    private TextInputEditText etApiKey, etBaseUrl, etModelName;
    private TextInputEditText etEmbeddingApiKey, etEmbeddingBaseUrl, etEmbeddingModel;
    private TextView tvApiKeyHint, tvTestStatus, tvTestDetail;
    private Button btnSave, btnTest, btnFetchModels, btnTestEmbedding, btnMcpAdd;
    private LinearLayout containerMcpServers;
    private ProgressBar pbTest;
    private CheckBox cbStream;
    private SeekBar sbToolRounds;
    private TextView tvToolRounds;
    private JSONArray mcpServers = new JSONArray();

    private int lastProviderIndex = 0;
    private boolean isLoading = false;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    // ── Provider ────────────────────────────────────────────

    private static class ProviderDef {
        final String label;
        final String apiType;
        final String defaultBaseUrl;
        final String[] defaultModels;
        final String apiKeyUrl;
        final String apiKeyHint;

        ProviderDef(String label, String apiType, String defaultBaseUrl,
                    String[] defaultModels, String apiKeyUrl, String apiKeyHint) {
            this.label = label;
            this.apiType = apiType;
            this.defaultBaseUrl = defaultBaseUrl;
            this.defaultModels = defaultModels;
            this.apiKeyUrl = apiKeyUrl;
            this.apiKeyHint = apiKeyHint;
        }
    }

    private static final ProviderDef[] PROVIDERS = {
        new ProviderDef("OpenAI (GPT-4o/GPT-4)",
            "openai_compat", "https://api.openai.com/v1",
            new String[]{"gpt-4o", "gpt-4o-mini", "gpt-4-turbo", "gpt-4", "gpt-3.5-turbo", "o3-mini"},
            "https://platform.openai.com/api-keys", "sk-... (platform.openai.com)"),

        new ProviderDef("Anthropic (Claude)",
            "anthropic", "https://api.anthropic.com",
            new String[]{"claude-sonnet-4-20250514", "claude-3-5-sonnet-20241022",
                         "claude-3-5-haiku-20241022", "claude-3-opus-20240229"},
            "https://console.anthropic.com/settings/keys", "sk-ant-... (console.anthropic.com)"),

        new ProviderDef("DeepSeek",
            "openai_compat", "https://api.deepseek.com",
            new String[]{"deepseek-v4-flash", "deepseek-v4-pro", "deepseek-chat", "deepseek-reasoner"},
            "https://platform.deepseek.com/api_keys", "sk-... (platform.deepseek.com)"),

        new ProviderDef("Google Gemini",
            "google", "https://generativelanguage.googleapis.com/v1beta",
            new String[]{"gemini-2.5-flash", "gemini-2.5-pro", "gemini-2.0-flash",
                         "gemini-1.5-pro", "gemini-1.5-flash"},
            "https://aistudio.google.com/apikey", "AIza... (aistudio.google.com 免费)"),

        new ProviderDef("Grok (xAI)",
            "openai_compat", "https://api.x.ai/v1",
            new String[]{"grok-3-mini", "grok-3", "grok-2-latest"},
            "https://x.ai/api", "xai-... (x.ai)"),

        new ProviderDef("Groq (高速推理)",
            "openai_compat", "https://api.groq.com/openai/v1",
            new String[]{"llama-3.3-70b-versatile", "llama-3.1-8b-instant",
                         "mixtral-8x7b-32768", "gemma2-9b-it", "deepseek-r1-distill-llama-70b"},
            "https://console.groq.com/keys", "gsk_... (console.groq.com 免费)"),

        new ProviderDef("SiliconFlow (硅基流动)",
            "openai_compat", "https://api.siliconflow.cn/v1",
            new String[]{"Qwen/Qwen2.5-7B-Instruct", "Qwen/Qwen2.5-72B-Instruct",
                         "deepseek-ai/DeepSeek-V3", "Pro/DeepSeek-R1",
                         "meta-llama/Llama-3.3-70B-Instruct"},
            "https://cloud.siliconflow.cn/account/ak", "sk-... (siliconflow.cn 注册送额度)"),

        new ProviderDef("Ollama (本地)",
            "openai_compat", "http://127.0.0.1:11434/v1",
            new String[]{"qwen2.5:7b", "qwen2.5:14b", "llama3.2:3b",
                         "deepseek-r1:7b", "codellama:7b", "mistral:7b"},
            "", "无需 API Key（本地运行，留空即可）"),

        new ProviderDef("自定义 (OpenAI 兼容)",
            "openai_compat", "",
            new String[]{},
            "", "填入任意 OpenAI 兼容的 API 地址和 Key"),
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_ai_config);
        com.google.android.material.appbar.MaterialToolbar toolbar = findViewById(R.id.toolbar);
        if (toolbar != null) { toolbar.setNavigationOnClickListener(v -> finish()); }
        initViews();
        setupProviderSpinner();
        loadConfig();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        executor.shutdown();
    }

    // ── 初始化 ──────────────────────────────────────────────

    private void initViews() {
        spinnerProvider = findViewById(R.id.spinner_provider);
        spinnerModel = findViewById(R.id.spinner_model);
        etApiKey = findViewById(R.id.et_api_key);
        etBaseUrl = findViewById(R.id.et_base_url);
        etModelName = findViewById(R.id.et_model_name);
        etEmbeddingApiKey = findViewById(R.id.et_embedding_api_key);
        etEmbeddingBaseUrl = findViewById(R.id.et_embedding_base_url);
        etEmbeddingModel = findViewById(R.id.et_embedding_model);
        tvApiKeyHint = findViewById(R.id.tv_api_key_hint);
        tvTestStatus = findViewById(R.id.tv_test_status);
        tvTestDetail = findViewById(R.id.tv_test_detail);
        btnSave = findViewById(R.id.btn_save);
        btnTest = findViewById(R.id.btn_test);
        btnFetchModels = findViewById(R.id.btn_fetch_models);
        btnTestEmbedding = findViewById(R.id.btn_test_embedding);
        pbTest = findViewById(R.id.pb_test);
        cbStream = findViewById(R.id.cbStream);
        sbToolRounds = findViewById(R.id.sb_tool_rounds);
        tvToolRounds = findViewById(R.id.tv_tool_rounds);

        containerMcpServers = findViewById(R.id.container_mcp_servers);
        btnMcpAdd = findViewById(R.id.btn_mcp_add);

        btnSave.setOnClickListener(v -> saveConfig());
        btnTest.setOnClickListener(v -> testConnection());
        btnFetchModels.setOnClickListener(v -> fetchModels());
        btnTestEmbedding.setOnClickListener(v -> testEmbeddingConnection());
        btnMcpAdd.setOnClickListener(v -> showMcpAddDialog());

        sbToolRounds.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int val = progress + 5;  // SeekBar 0-45 → display 5-50
                tvToolRounds.setText(String.valueOf(val));
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });

        loadMcpConfig();
        refreshMcpList();

        spinnerModel.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                // pos 0 是提示文字，实际模型从 pos-1 开始
                int idx = pos - 1;
                if (idx >= 0 && idx < currentModels.size()) {
                    etModelName.setText(currentModels.get(idx));
                }
            }
            @Override public void onNothingSelected(AdapterView<?> p) {}
        });
    }

    // ── Provider Spinner ────────────────────────────────────

    private void setupProviderSpinner() {
        String[] labels = new String[PROVIDERS.length];
        for (int i = 0; i < PROVIDERS.length; i++) labels[i] = PROVIDERS[i].label;

        ArrayAdapter<String> adapter = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_item, labels);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinnerProvider.setAdapter(adapter);

        spinnerProvider.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                onProviderSelected(pos);
            }
            @Override public void onNothingSelected(AdapterView<?> p) {}
        });
    }

    private void onProviderSelected(int position) {
        if (position < 0 || position >= PROVIDERS.length) return;
        ProviderDef provider = PROVIDERS[position];
        SharedPreferences sp = getSharedPreferences("ai_config", MODE_PRIVATE);

        if (!isLoading) {
            // 切换时保存旧 provider 的 Key，加载新 provider 的 Key
            sp.edit().putString(apiKeyIndexed(lastProviderIndex),
                    etApiKey.getText().toString().trim()).apply();
            String savedKey = sp.getString(apiKeyIndexed(position), "");
            etApiKey.setText(savedKey);
        }
        lastProviderIndex = position;

        // 加载中不覆盖用户已保存的值
        if (!isLoading) {
            String currentUrl = etBaseUrl.getText().toString().trim();
            if (isAnyDefaultUrl(currentUrl) || currentUrl.isEmpty()) {
                etBaseUrl.setText(provider.defaultBaseUrl);
            }
        }

        // 模型列表：优先用已获取的，否则为空（引导用户点「获取列表」）
        String[] fetched = loadFetchedModels(position);
        if (fetched != null && fetched.length > 0) {
            setModelList(fetched);
        } else {
            setModelList(new String[0]);  // 空列表，需用户主动获取
        }

        if (provider.apiKeyUrl != null && !provider.apiKeyUrl.isEmpty()) {
            tvApiKeyHint.setText("🔑 " + provider.apiKeyHint
                    + "\n获取地址: " + provider.apiKeyUrl);
            tvApiKeyHint.setVisibility(View.VISIBLE);
        } else if (provider.apiKeyHint != null && !provider.apiKeyHint.isEmpty()) {
            tvApiKeyHint.setText("🔑 " + provider.apiKeyHint);
            tvApiKeyHint.setVisibility(View.VISIBLE);
        } else {
            tvApiKeyHint.setVisibility(View.GONE);
        }

        tvTestStatus.setVisibility(View.GONE);
        tvTestDetail.setVisibility(View.GONE);
    }

    // ── 模型管理 ────────────────────────────────────────────

    private List<String> currentModels = new ArrayList<>();

    private List<String> getCurrentModels() {
        return currentModels;
    }

    // ── 模型列表持久化 ──────────────────────────────────────

    private void saveFetchedModels(List<String> models) {
        try {
            JSONArray arr = new JSONArray();
            for (String m : models) arr.put(m);
            getSharedPreferences("ai_config", MODE_PRIVATE)
                    .edit().putString("fetched_models_" + lastProviderIndex, arr.toString()).apply();
        } catch (Exception ignored) {}
    }

    private String[] loadFetchedModels(int providerIndex) {
        try {
            String json = getSharedPreferences("ai_config", MODE_PRIVATE)
                    .getString("fetched_models_" + providerIndex, "");
            if (json != null && !json.isEmpty()) {
                JSONArray arr = new JSONArray(json);
                String[] result = new String[arr.length()];
                for (int i = 0; i < arr.length(); i++) result[i] = arr.getString(i);
                return result;
            }
        } catch (Exception ignored) {}
        return null;
    }

    private void setModelList(String[] models) {
        setModelList(models, null);
    }

    /** 设置模型列表，可指定要选中的模型名 */
    private void setModelList(String[] models, String selectModel) {
        currentModels.clear();
        if (models != null) Collections.addAll(currentModels, models);

        List<String> items = new ArrayList<>();
        if (currentModels.isEmpty()) {
            items.add("— 请先获取模型列表 —");
        } else {
            items.add("— 选择模型 —");
            items.addAll(currentModels);
        }

        ArrayAdapter<String> adapter = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_item, items);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinnerModel.setAdapter(adapter);

        // 选中指定模型
        if (selectModel != null && !selectModel.isEmpty() && !currentModels.isEmpty()) {
            int idx = currentModels.indexOf(selectModel);
            spinnerModel.setSelection(idx >= 0 ? idx + 1 : 0);
        } else if (!isLoading && !currentModels.isEmpty()) {
            String txt = etModelName.getText().toString().trim();
            int idx = currentModels.indexOf(txt);
            if (idx >= 0) spinnerModel.setSelection(idx + 1);
        }
    }

    // ── 从 API 获取模型列表 ──────────────────────────────────

    private void fetchModels() {
        int pos = spinnerProvider.getSelectedItemPosition();
        if (pos < 0 || pos >= PROVIDERS.length) pos = 0;
        ProviderDef provider = PROVIDERS[pos];

        String apiKey = etApiKey.getText().toString().trim();
        String baseUrl = etBaseUrl.getText().toString().trim();

        if (baseUrl.isEmpty()) {
            Toast.makeText(this, "请先填写接口地址", Toast.LENGTH_SHORT).show();
            return;
        }

        btnFetchModels.setEnabled(false);
        btnFetchModels.setText("⏳...");
        pbTest.setVisibility(View.VISIBLE);
        tvTestStatus.setVisibility(View.GONE);
        tvTestDetail.setVisibility(View.GONE);

        executor.execute(() -> {
            List<String> models = fetchModelsFromAPI(provider, apiKey, baseUrl);
            mainHandler.post(() -> {
                btnFetchModels.setEnabled(true);
                btnFetchModels.setText("获取列表");
                pbTest.setVisibility(View.GONE);

                if (models.isEmpty()) {
                    tvTestStatus.setVisibility(View.VISIBLE);
                    tvTestStatus.setText("⚠️ 未能获取模型列表");
                    tvTestStatus.setTextColor(themeColor("colorTertiary", 0xFFE65100));
                } else {
                    currentModels = models;
                    // 持久化获取到的模型列表
                    saveFetchedModels(models);
                    // 重建 spinner adapter
                    List<String> items = new ArrayList<>();
                    items.add("— 已获取 —");
                    items.addAll(models);
                    ArrayAdapter<String> adp = new ArrayAdapter<>(AIConfigActivity.this,
                            android.R.layout.simple_spinner_item, items);
                    adp.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
                    spinnerModel.setAdapter(adp);
                    tvTestStatus.setVisibility(View.VISIBLE);
                    tvTestStatus.setText("✅ 已加载 " + models.size() + " 个模型");
                    tvTestStatus.setTextColor(themeColor("colorTertiary", 0xFF2E7D32));

                    // 显示部分模型名
                    StringBuilder sb = new StringBuilder("📋 可用模型:\n");
                    int show = Math.min(models.size(), 15);
                    for (int i = 0; i < show; i++) {
                        sb.append("  • ").append(models.get(i)).append("\n");
                    }
                    if (models.size() > show) sb.append("  ... 共 ").append(models.size()).append(" 个\n");
                    tvTestDetail.setVisibility(View.VISIBLE);
                    tvTestDetail.setText(sb.toString());
                }
            });
        });
    }

    private List<String> fetchModelsFromAPI(ProviderDef provider, String apiKey, String baseUrl) {
        List<String> result = new ArrayList<>();

        try {
            // ── Ollama 本地: /api/tags ──────────────────────
            if ("Ollama (本地)".equals(provider.label)) {
                String url = baseUrl;
                if (!url.endsWith("/")) url += "/";
                url = url.replace("/v1", "");  // Ollama API 根路径不带 /v1
                url += "api/tags";

                HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(5000);
                conn.setReadTimeout(5000);
                if (conn.getResponseCode() == 200) {
                    BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream()));
                    StringBuilder body = new StringBuilder();
                    String l; while ((l = br.readLine()) != null) body.append(l);
                    br.close();
                    JSONObject resp = new JSONObject(body.toString());
                    JSONArray models = resp.optJSONArray("models");
                    if (models != null) {
                        for (int i = 0; i < models.length(); i++) {
                            result.add(models.getJSONObject(i).optString("name", ""));
                        }
                    }
                }
                return result;
            }

            // ── Anthropic: GET /v1/models (x-api-key header) ─
            if ("anthropic".equals(provider.apiType)) {
                try {
                    String url = baseUrl;
                    if (!url.endsWith("/")) url += "/";
                    url += "v1/models";

                    HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
                    conn.setRequestMethod("GET");
                    conn.setConnectTimeout(8000);
                    conn.setReadTimeout(8000);
                    conn.setRequestProperty("x-api-key", apiKey);
                    conn.setRequestProperty("anthropic-version", "2023-06-01");

                    if (conn.getResponseCode() == 200) {
                        BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream()));
                        StringBuilder body = new StringBuilder();
                        String l; while ((l = br.readLine()) != null) body.append(l);
                        br.close();
                        JSONObject resp = new JSONObject(body.toString());
                        JSONArray data = resp.optJSONArray("data");
                        if (data != null) {
                            for (int i = 0; i < data.length(); i++)
                                result.add(data.getJSONObject(i).optString("id", ""));
                        }
                    }
                } catch (Exception ignored) {}
                // 拉不到就回退预设，不报错
                return result;
            }

            // ── Google Gemini: GET /v1beta/models?key= ──────
            if ("google".equals(provider.apiType)) {
                String url = baseUrl;
                if (!url.endsWith("/")) url += "/";
                url += "models?key=" + (apiKey != null ? apiKey : "");

                HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(15000);

                if (conn.getResponseCode() == 200) {
                    BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream()));
                    StringBuilder body = new StringBuilder();
                    String l; while ((l = br.readLine()) != null) body.append(l);
                    br.close();
                    JSONObject resp = new JSONObject(body.toString());
                    JSONArray models = resp.optJSONArray("models");
                    if (models != null) {
                        for (int i = 0; i < models.length(); i++) {
                            JSONObject m = models.getJSONObject(i);
                            String name = m.optString("name", "");
                            // 去掉 "models/" 前缀
                            if (name.startsWith("models/")) name = name.substring(7);
                            // 只保留 generateContent 支持的
                            JSONArray methods = m.optJSONArray("supportedGenerationMethods");
                            if (methods != null) {
                                for (int j = 0; j < methods.length(); j++) {
                                    if ("generateContent".equals(methods.optString(j))) {
                                        result.add(name);
                                        break;
                                    }
                                }
                            }
                        }
                    }
                }
                return result;
            }

            // ── OpenAI 兼容: 依次尝试 /v1/models 和 /models（根路径）───
            String[] tryUrls;
            if (baseUrl.endsWith("/v1") || baseUrl.endsWith("/v1/")) {
                // DeepSeek 等：/models 在根路径不在 /v1 下，两个都试
                String root = baseUrl.endsWith("/v1/")
                        ? baseUrl.substring(0, baseUrl.length() - 4)
                        : baseUrl.substring(0, baseUrl.length() - 3);
                tryUrls = new String[]{
                        baseUrl + (baseUrl.endsWith("/") ? "" : "/") + "models",
                        root + "/models",
                };
            } else {
                tryUrls = new String[]{
                        baseUrl + (baseUrl.endsWith("/") ? "" : "/") + "models",
                };
            }
            for (String u : tryUrls) {
                if (_getModels(u, apiKey, result) == 200 && !result.isEmpty()) break;
            }
        } catch (Exception ignored) {}

        return result;
    }

    /** GET /models 并填充 result，返回 HTTP 状态码 */
    private int _getModels(String url, String apiKey, List<String> result) {
        try {
            HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(15000);
            conn.setRequestProperty("Accept", "application/json");
            if (apiKey != null && !apiKey.isEmpty()) {
                conn.setRequestProperty("Authorization", "Bearer " + apiKey);
            }

            int code = conn.getResponseCode();
            if (code != 200) return code;

            BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream()));
            StringBuilder body = new StringBuilder();
            String l; while ((l = br.readLine()) != null) body.append(l);
            br.close();
            JSONObject resp = new JSONObject(body.toString());
            JSONArray data = resp.optJSONArray("data");
            if (data == null) return code;

            for (int i = 0; i < data.length(); i++) {
                JSONObject m = data.getJSONObject(i);
                String id = m.optString("id", "");
                if (id.isEmpty()) continue;
                String lower = id.toLowerCase();
                if (lower.contains("embedding") || lower.contains("moderation")
                        || lower.contains("whisper") || lower.contains("tts")
                        || lower.contains("dall-e") || lower.contains("dalle")
                        || lower.contains("babbage") || lower.contains("davinci")) continue;
                result.add(id);
            }

            Collections.sort(result, (a, b) -> {
                boolean aChat = a.startsWith("gpt") || a.startsWith("o1") || a.startsWith("o3")
                        || a.contains("claude") || a.contains("llama") || a.contains("qwen")
                        || a.contains("deepseek") || a.contains("gemini") || a.contains("grok");
                boolean bChat = b.startsWith("gpt") || b.startsWith("o1") || b.startsWith("o3")
                        || b.contains("claude") || b.contains("llama") || b.contains("qwen")
                        || b.contains("deepseek") || b.contains("gemini") || b.contains("grok");
                if (aChat != bChat) return aChat ? -1 : 1;
                return a.compareTo(b);
            });
            return code;
        } catch (Exception e) {
            return -1;
        }
    }

    // ── 加载配置 ────────────────────────────────────────────

    private void loadConfig() {
        SharedPreferences sp = getSharedPreferences("ai_config", MODE_PRIVATE);
        int providerIndex = sp.getInt("provider_index", 0);
        if (providerIndex < 0 || providerIndex >= PROVIDERS.length) providerIndex = 0;

        lastProviderIndex = providerIndex;
        isLoading = true;

        // 恢复 provider spinner（触发 onProviderSelected 设置模型预设列表）
        spinnerProvider.setSelection(providerIndex, false);

        // 恢复 API Key
        String apiKey = sp.getString(apiKeyIndexed(providerIndex), "");
        if (apiKey.isEmpty()) apiKey = sp.getString("api_key", "");
        etApiKey.setText(apiKey);

        // 恢复 Base URL
        String baseUrl = sp.getString("base_url", "");
        if (!baseUrl.isEmpty()) {
            etBaseUrl.setText(baseUrl);
        } else {
            etBaseUrl.setText(PROVIDERS[providerIndex].defaultBaseUrl);
        }

        // 恢复模型列表：仅用上次获取的（没有就只放已保存的模型名）
        String[] fetchedModels = loadFetchedModels(providerIndex);
        List<String> allModels = new ArrayList<>();

        // 恢复模型名
        String savedModel = sp.getString("model_name", "");
        if (savedModel != null && !savedModel.isEmpty()) {
            allModels.add(savedModel);
        }
        // 追加获取到的模型列表（去重）
        if (fetchedModels != null) {
            for (String m : fetchedModels) {
                if (!allModels.contains(m)) allModels.add(m);
            }
        }
        // 如果完全为空，用预设兜底
        if (allModels.isEmpty()) {
            Collections.addAll(allModels, PROVIDERS[providerIndex].defaultModels);
        }

        // 确保有选中值
        if (savedModel == null || savedModel.isEmpty()) {
            savedModel = allModels.get(0);
        }
        etModelName.setText(savedModel);
        setModelList(allModels.toArray(new String[0]), savedModel);

        cbStream.setChecked(sp.getBoolean("enable_stream", true));

        etEmbeddingApiKey.setText(sp.getString("embedding_api_key", ""));
        etEmbeddingBaseUrl.setText(sp.getString("embedding_base_url", "https://api.openai.com/v1"));
        etEmbeddingModel.setText(sp.getString("embedding_model", "text-embedding-3-small"));

        int rounds = sp.getInt("max_tool_rounds", 15);
        sbToolRounds.setProgress(Math.max(0, Math.min(45, rounds - 5)));
        tvToolRounds.setText(String.valueOf(rounds));

        isLoading = false;
    }

    // ── 保存配置 ────────────────────────────────────────────

    private void saveConfig() {
        int pos = spinnerProvider.getSelectedItemPosition();
        if (pos < 0 || pos >= PROVIDERS.length) pos = 0;

        ProviderDef provider = PROVIDERS[pos];
        String apiKey = etApiKey.getText().toString().trim();
        String baseUrl = etBaseUrl.getText().toString().trim();
        String modelName = etModelName.getText().toString().trim();
        String embeddingApiKey = etEmbeddingApiKey.getText().toString().trim();
        String embeddingBaseUrl = etEmbeddingBaseUrl.getText().toString().trim();
        String embeddingModel = etEmbeddingModel.getText().toString().trim();
        if (embeddingBaseUrl.isEmpty()) embeddingBaseUrl = "https://api.openai.com/v1";
        if (embeddingModel.isEmpty()) embeddingModel = "text-embedding-3-small";

        SharedPreferences sp = getSharedPreferences("ai_config", MODE_PRIVATE);
        sp.edit()
                .putString("api_key", apiKey)
                .putString(apiKeyIndexed(pos), apiKey)
                .putInt("provider_index", pos)
                .putString("api_type", provider.apiType)
                .putString("base_url", baseUrl)
                .putString("model_name", modelName)
                .putString("embedding_api_key", embeddingApiKey)
                .putString("embedding_base_url", embeddingBaseUrl)
                .putString("embedding_model", embeddingModel)
                .putBoolean("enable_stream", cbStream.isChecked())
                .putInt("max_tool_rounds", sbToolRounds.getProgress() + 5)
                .apply();

        Toast.makeText(this, "✅ 配置已保存", Toast.LENGTH_SHORT).show();
        finish();
    }

    // ── 测试连接 ────────────────────────────────────────────

    private void testConnection() {
        int pos = spinnerProvider.getSelectedItemPosition();
        if (pos < 0 || pos >= PROVIDERS.length) pos = 0;
        ProviderDef provider = PROVIDERS[pos];

        String apiKey = etApiKey.getText().toString().trim();
        String baseUrl = etBaseUrl.getText().toString().trim();
        String modelName = etModelName.getText().toString().trim();

        if (baseUrl.isEmpty()) {
            Toast.makeText(this, "请填写接口地址", Toast.LENGTH_SHORT).show();
            return;
        }

        btnTest.setEnabled(false);
        btnTest.setText("⏳ 测试中...");
        pbTest.setVisibility(View.VISIBLE);
        tvTestStatus.setVisibility(View.GONE);
        tvTestDetail.setVisibility(View.GONE);

        executor.execute(() -> {
            TestResult result;
            if ("Ollama (本地)".equals(provider.label)) {
                result = testOllama(baseUrl);
            } else if ("anthropic".equals(provider.apiType)) {
                result = testAnthropic(apiKey, baseUrl, modelName);
            } else if ("google".equals(provider.apiType)) {
                result = testGoogle(apiKey, baseUrl, modelName);
            } else {
                result = testOpenAICompat(apiKey, baseUrl, modelName);
            }

            mainHandler.post(() -> {
                btnTest.setEnabled(true);
                btnTest.setText("🔌 测试连接");
                pbTest.setVisibility(View.GONE);
                tvTestStatus.setVisibility(View.VISIBLE);
                if (result.success) {
                    tvTestStatus.setText("✅ 连接成功");
                    tvTestStatus.setTextColor(themeColor("colorTertiary", 0xFF2E7D32));
                } else {
                    tvTestStatus.setText("❌ 连接失败");
                    tvTestStatus.setTextColor(themeColor("colorError", 0xFFC62828));
                }
                tvTestDetail.setVisibility(View.VISIBLE);
                tvTestDetail.setText(result.detail);
            });
        });
    }

    private void testEmbeddingConnection() {
        String apiKey = etEmbeddingApiKey.getText().toString().trim();
        String baseUrl = etEmbeddingBaseUrl.getText().toString().trim();
        String model = etEmbeddingModel.getText().toString().trim();

        if (apiKey.isEmpty()) {
            Toast.makeText(this, "Embedding API Key 为空，将使用本地轻量向量", Toast.LENGTH_SHORT).show();
            tvTestStatus.setVisibility(View.VISIBLE);
            tvTestStatus.setText("本地向量模式");
            tvTestStatus.setTextColor(themeColor("colorTertiary", 0xFF2E7D32));
            tvTestDetail.setVisibility(View.VISIBLE);
            tvTestDetail.setText("未配置 Embedding API Key。\nsmart_remember / smart_recall 会使用本地 384 维轻量向量，无需联网。");
            return;
        }
        if (baseUrl.isEmpty()) baseUrl = "https://api.openai.com/v1";
        if (model.isEmpty()) model = "text-embedding-3-small";

        btnTestEmbedding.setEnabled(false);
        btnTestEmbedding.setText("测试中...");
        pbTest.setVisibility(View.VISIBLE);
        tvTestStatus.setVisibility(View.GONE);
        tvTestDetail.setVisibility(View.GONE);

        String finalBaseUrl = baseUrl;
        String finalModel = model;
        executor.execute(() -> {
            TestResult result = testEmbeddingEndpoint(apiKey, finalBaseUrl, finalModel);
            mainHandler.post(() -> {
                btnTestEmbedding.setEnabled(true);
                btnTestEmbedding.setText("测试向量接口");
                pbTest.setVisibility(View.GONE);
                tvTestStatus.setVisibility(View.VISIBLE);
                if (result.success) {
                    tvTestStatus.setText("向量接口可用");
                    tvTestStatus.setTextColor(themeColor("colorTertiary", 0xFF2E7D32));
                } else {
                    tvTestStatus.setText("向量接口不可用");
                    tvTestStatus.setTextColor(themeColor("colorError", 0xFFC62828));
                }
                tvTestDetail.setVisibility(View.VISIBLE);
                tvTestDetail.setText(result.detail);
            });
        });
    }

    private TestResult testEmbeddingEndpoint(String apiKey, String baseUrl, String model) {
        StringBuilder detail = new StringBuilder();
        long start = System.currentTimeMillis();
        try {
            String url = baseUrl;
            if (!url.endsWith("/")) url += "/";
            url += "embeddings";

            JSONObject payload = new JSONObject();
            payload.put("model", model);
            payload.put("input", "hello");

            byte[] data = payload.toString().getBytes("UTF-8");
            HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(15000);
            conn.setRequestProperty("Authorization", "Bearer " + apiKey);
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setDoOutput(true);
            conn.getOutputStream().write(data);

            int code = conn.getResponseCode();
            long elapsed = System.currentTimeMillis() - start;
            detail.append("URL: ").append(url).append("\n");
            detail.append("模型: ").append(model).append("\n");
            detail.append("延迟: ").append(elapsed).append("ms\n");
            detail.append("状态码: ").append(code).append("\n");

            String body = readResponseBody(conn, code);
            if (code == 200) {
                JSONObject resp = new JSONObject(body);
                JSONArray dataArr = resp.optJSONArray("data");
                if (dataArr != null && dataArr.length() > 0) {
                    JSONArray emb = dataArr.getJSONObject(0).optJSONArray("embedding");
                    if (emb != null && emb.length() > 0) {
                        detail.append("向量维度: ").append(emb.length()).append("\n");
                        detail.append("远程向量配置可用");
                        return new TestResult(true, detail.toString());
                    }
                }
                detail.append("返回成功，但未找到 data[0].embedding");
                return new TestResult(false, detail.toString());
            }

            detail.append("响应: ").append(body.substring(0, Math.min(body.length(), 500))).append("\n");
            if (code == 401 || code == 403) detail.append("API Key 无效或无权限");
            else if (code == 404) detail.append("服务不支持 /embeddings，或 embedding 模型不存在");
            else detail.append("远程向量接口不可用，将自动回退本地轻量向量");
            return new TestResult(false, detail.toString());
        } catch (Exception e) {
            detail.append("请求失败: ").append(e.getMessage()).append("\n");
            detail.append("smart_* 会自动回退本地轻量向量");
            return new TestResult(false, detail.toString());
        }
    }

    private String readResponseBody(HttpURLConnection conn, int code) {
        try {
            BufferedReader br = new BufferedReader(new InputStreamReader(
                    code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream()));
            StringBuilder body = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) body.append(line);
            br.close();
            return body.toString();
        } catch (Exception e) {
            return "";
        }
    }

    private TestResult testOpenAICompat(String apiKey, String baseUrl, String model) {
        StringBuilder detail = new StringBuilder();
        long start = System.currentTimeMillis();

        // 依次尝试 /v1/models 和 /models（根路径），取第一个成功的
        String[] tryUrls;
        if (baseUrl.endsWith("/v1") || baseUrl.endsWith("/v1/")) {
            String root = baseUrl.endsWith("/v1/")
                    ? baseUrl.substring(0, baseUrl.length() - 4)
                    : baseUrl.substring(0, baseUrl.length() - 3);
            tryUrls = new String[]{
                    baseUrl + (baseUrl.endsWith("/") ? "" : "/") + "models",
                    root + "/models",
            };
        } else {
            tryUrls = new String[]{
                    baseUrl + (baseUrl.endsWith("/") ? "" : "/") + "models",
            };
        }

        int code = -1;
        for (String u : tryUrls) {
            code = _tryGet(u, apiKey);
            if (code == 200 || code == 401) break;  // 200 或 401 都说明 URL 可达
        }

        long elapsed = System.currentTimeMillis() - start;
        detail.append("⏱️ 延迟: ").append(elapsed).append("ms\n");
        detail.append("📡 状态码: ").append(code).append("\n");

        if (code == 200) {
            // 用第一个成功的 URL 解析模型列表
            try {
                List<String> models = new ArrayList<>();
                _getModels(tryUrls[0], apiKey, models);
                if (models.isEmpty() && tryUrls.length > 1)
                    _getModels(tryUrls[1], apiKey, models);
                if (!models.isEmpty()) {
                    detail.append("📋 可用模型: ").append(models.size()).append(" 个\n");
                    int show = Math.min(models.size(), 8);
                    for (int i = 0; i < show; i++)
                        detail.append("  • ").append(models.get(i)).append("\n");
                    if (models.size() > show) detail.append("  ...\n");
                }
            } catch (Exception ignored) {}
            detail.append("\n✅ Base URL 可达，API Key 有效");
            return new TestResult(true, detail.toString());
        } else if (code == 401) {
            detail.append("\n⚠️ Base URL 可达但 API Key 无效或未提供");
            return new TestResult(true, detail.toString()); // URL 可达算半成功
        } else if (code == -1) {
            detail.append("❌ 无法连接到服务器，请检查 Base URL 和网络");
            return new TestResult(false, detail.toString());
        } else {
            // fallback: try POST /chat/completions
            return testWithChatEndpoint(apiKey, baseUrl, model, start, detail);
        }
    }

    /** 简单的 GET 请求，只返回状态码 */
    private int _tryGet(String url, String apiKey) {
        try {
            HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(8000);
            if (apiKey != null && !apiKey.isEmpty())
                conn.setRequestProperty("Authorization", "Bearer " + apiKey);
            return conn.getResponseCode();
        } catch (Exception e) {
            return -1;
        }
    }

    private TestResult testWithChatEndpoint(String apiKey, String baseUrl, String model,
                                             long startTime, StringBuilder detail) {
        try {
            String url = baseUrl;
            if (!url.endsWith("/")) url += "/";
            url += "chat/completions";

            JSONObject payload = new JSONObject();
            payload.put("model", model.isEmpty() ? "gpt-3.5-turbo" : model);
            payload.put("max_tokens", 1);
            JSONArray msgs = new JSONArray();
            msgs.put(new JSONObject().put("role", "user").put("content", "hi"));
            payload.put("messages", msgs);

            byte[] data = payload.toString().getBytes("UTF-8");
            HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(15000);
            conn.setRequestProperty("Authorization", "Bearer " + apiKey);
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setDoOutput(true);
            conn.getOutputStream().write(data);

            int code = conn.getResponseCode();
            long elapsed = System.currentTimeMillis() - startTime;
            detail.append("⏱️ 延迟: ").append(elapsed).append("ms\n");
            detail.append("📡 状态码: ").append(code).append("\n");

            if (code == 200) {
                detail.append("✅ 连接成功，模型可正常调用");
                return new TestResult(true, detail.toString());
            } else {
                BufferedReader br = new BufferedReader(new InputStreamReader(conn.getErrorStream()));
                StringBuilder body = new StringBuilder();
                String l;
                while ((l = br.readLine()) != null) body.append(l);
                br.close();
                detail.append("📝 ").append(body.substring(0, Math.min(body.length(), 300)));
                if (code == 401 || code == 403) detail.append("\n⚠️ API Key 无效");
                else if (code == 404) detail.append("\n⚠️ 模型不存在或路径错误");
                return new TestResult(false, detail.toString());
            }
        } catch (Exception e) {
            detail.append("❌ ").append(e.getMessage());
            return new TestResult(false, detail.toString());
        }
    }

    private TestResult testAnthropic(String apiKey, String baseUrl, String model) {
        long start = System.currentTimeMillis();
        StringBuilder detail = new StringBuilder();

        // 主测试: POST /v1/messages（最可靠的验证方式）
        try {
            String url = baseUrl;
            if (!url.endsWith("/")) url += "/";
            url += "v1/messages";

            JSONObject payload = new JSONObject();
            payload.put("model", model.isEmpty() ? "claude-3-5-haiku-20241022" : model);
            payload.put("max_tokens", 1);
            JSONArray msgs = new JSONArray();
            msgs.put(new JSONObject().put("role", "user").put("content", "hi"));
            payload.put("messages", msgs);

            byte[] data = payload.toString().getBytes("UTF-8");
            HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(15000);
            conn.setRequestProperty("x-api-key", apiKey);
            conn.setRequestProperty("anthropic-version", "2023-06-01");
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setDoOutput(true);
            conn.getOutputStream().write(data);

            int code = conn.getResponseCode();
            long elapsed = System.currentTimeMillis() - start;
            detail = new StringBuilder();
            detail.append("⏱️ 延迟: ").append(elapsed).append("ms\n");
            detail.append("📡 状态码: ").append(code).append("\n");

            if (code == 200) {
                detail.append("✅ Anthropic API 连接成功，模型可正常调用");
                return new TestResult(true, detail.toString());
            } else {
                BufferedReader br = new BufferedReader(new InputStreamReader(conn.getErrorStream()));
                StringBuilder body = new StringBuilder();
                String l; while ((l = br.readLine()) != null) body.append(l); br.close();
                detail.append("📝 ").append(body.substring(0, Math.min(body.length(), 300)));
                if (code == 401 || code == 403) detail.append("\n⚠️ API Key 无效");
                return new TestResult(false, detail.toString());
            }
        } catch (Exception e) {
            detail.append("❌ ").append(e.getMessage());
            return new TestResult(false, detail.toString());
        }
    }

    private TestResult testOllama(String baseUrl) {
        long start = System.currentTimeMillis();
        StringBuilder detail = new StringBuilder();
        try {
            String url = baseUrl;
            if (!url.endsWith("/")) url += "/";
            url = url.replace("/v1", "") + "api/tags";  // Ollama list endpoint

            HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(5000);

            int code = conn.getResponseCode();
            long elapsed = System.currentTimeMillis() - start;
            detail.append("⏱️ 延迟: ").append(elapsed).append("ms\n");
            detail.append("📡 状态码: ").append(code).append("\n");

            if (code == 200) {
                BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream()));
                StringBuilder body = new StringBuilder();
                String l; while ((l = br.readLine()) != null) body.append(l);
                br.close();
                JSONObject resp = new JSONObject(body.toString());
                JSONArray models = resp.optJSONArray("models");
                int n = models != null ? models.length() : 0;
                detail.append("📋 已安装模型: ").append(n).append(" 个\n");
                if (models != null) {
                    int show = Math.min(n, 10);
                    for (int i = 0; i < show; i++)
                        detail.append("  • ").append(models.getJSONObject(i).optString("name", "")).append("\n");
                }
                detail.append("\n✅ Ollama 服务正常运行");
                return new TestResult(true, detail.toString());
            } else {
                detail.append("❌ Ollama 未响应，请确认服务已启动 (ollama serve)");
                return new TestResult(false, detail.toString());
            }
        } catch (Exception e) {
            detail.append("❌ 无法连接: ").append(e.getMessage());
            detail.append("\n请确认 Ollama 正在运行 (ollama serve)");
            return new TestResult(false, detail.toString());
        }
    }

    private TestResult testGoogle(String apiKey, String baseUrl, String model) {
        long start = System.currentTimeMillis();
        try {
            String m = model.isEmpty() ? "gemini-2.0-flash" : model;
            String url = baseUrl;
            if (!url.endsWith("/")) url += "/";
            url += "models/" + m + ":generateContent?key=" + apiKey;

            JSONObject payload = new JSONObject();
            JSONArray contents = new JSONArray();
            contents.put(new JSONObject().put("parts",
                    new JSONArray().put(new JSONObject().put("text", "hi"))));
            payload.put("contents", contents);

            byte[] data = payload.toString().getBytes("UTF-8");
            HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(15000);
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setDoOutput(true);
            conn.getOutputStream().write(data);

            int code = conn.getResponseCode();
            long elapsed = System.currentTimeMillis() - start;
            StringBuilder detail = new StringBuilder();
            detail.append("⏱️ 延迟: ").append(elapsed).append("ms\n");
            detail.append("📡 状态码: ").append(code).append("\n");
            detail.append(code == 200 ? "✅ Gemini API 连接成功" : "❌ 连接失败");
            return new TestResult(code == 200, detail.toString());
        } catch (Exception e) {
            return new TestResult(false, "❌ " + e.getMessage());
        }
    }

    // ── MCP Server 管理 ──────────────────────────────────────

    private File getMcpConfigFile() {
        File toolsDir = new File(getFilesDir(), "ai_tools");
        if (!toolsDir.exists()) toolsDir.mkdirs();
        return new File(toolsDir, "mcp_servers.json");
    }

    private void loadMcpConfig() {
        try {
            File file = getMcpConfigFile();
            if (!file.exists()) { mcpServers = new JSONArray(); return; }
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new FileReader(file))) {
                String l; while ((l = br.readLine()) != null) sb.append(l);
            }
            JSONObject cfg = new JSONObject(sb.toString());
            mcpServers = cfg.optJSONArray("servers");
            if (mcpServers == null) mcpServers = new JSONArray();
        } catch (Exception e) { mcpServers = new JSONArray(); }
    }

    private void saveMcpConfig() {
        try {
            JSONObject cfg = new JSONObject();
            cfg.put("servers", mcpServers);
            File file = getMcpConfigFile();
            try (FileWriter fw = new FileWriter(file, false)) {
                fw.write(cfg.toString(2)); fw.flush();
            }
        } catch (Exception e) { /* ignore */ }
    }

    private void refreshMcpList() {
        containerMcpServers.removeAllViews();

        if (mcpServers.length() == 0) {
            TextView tv = new TextView(this);
            tv.setText("暂无 MCP Server，点击「+ 添加」配置");
            tv.setTextSize(12f); tv.setTextColor(themeColor("colorOnSurfaceVariant", 0xFF777777));
            tv.setPadding(12, 8, 12, 8);
            containerMcpServers.addView(tv);
            return;
        }

        for (int i = 0; i < mcpServers.length(); i++) {
            try {
                addMcpCard(mcpServers.getJSONObject(i), i);
            } catch (Exception ignored) {}
        }
    }

    private void addMcpCard(JSONObject srv, int index) {
        String name = srv.optString("name", "?");
        String transport = srv.optString("transport", "stdio");
        boolean enabled = srv.optBoolean("enabled", true);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setPadding(12, 10, 12, 10);
        card.setBackground(makePanelBackground());
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cp.setMargins(0, 0, 0, 8);
        card.setLayoutParams(cp);

        CheckBox cb = new CheckBox(this);
        cb.setText(name + " (" + transport + ")");
        cb.setTextSize(12f);
        cb.setTextColor(themeColor("colorOnSurface", 0xFF333333));
        cb.setChecked(enabled);
        cb.setOnCheckedChangeListener((btn, checked) -> {
            try { srv.put("enabled", checked); saveMcpConfig(); } catch (Exception ignored) {}
        });
        LinearLayout.LayoutParams cbp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        cb.setLayoutParams(cbp);
        card.addView(cb);

        com.google.android.material.button.MaterialButton btnEdit =
                new com.google.android.material.button.MaterialButton(this);
        btnEdit.setText("编辑");
        btnEdit.setTextSize(11f);
        btnEdit.setMinWidth(0); btnEdit.setMinimumWidth(0);
        btnEdit.setPadding(12, 0, 12, 0);
        btnEdit.setOnClickListener(v -> showMcpServerDialog(index));
        card.addView(btnEdit);

        com.google.android.material.button.MaterialButton btnDel =
                new com.google.android.material.button.MaterialButton(this);
        btnDel.setText("✕");
        btnDel.setTextSize(11f);
        btnDel.setMinWidth(0); btnDel.setMinimumWidth(0);
        btnDel.setPadding(12, 0, 12, 0);
        btnDel.setOnClickListener(v -> {
            mcpServers.remove(index);
            saveMcpConfig();
            refreshMcpList();
        });
        card.addView(btnDel);

        containerMcpServers.addView(card);
    }

    private void showMcpAddDialog() {
        showMcpServerDialog(-1);
    }

    private void showMcpServerDialog(int editIndex) {
        JSONObject editing = null;
        if (editIndex >= 0 && editIndex < mcpServers.length()) {
            editing = mcpServers.optJSONObject(editIndex);
        }
        final JSONObject editingServer = editing;
        final boolean initialEnabled = editingServer == null || editingServer.optBoolean("enabled", true);

        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(50, 20, 50, 20);

        TextInputEditText etName = new TextInputEditText(this);
        etName.setHint("名称可选，如 remote-tools");
        layout.addView(etName);

        final String transportEditing = editingServer != null ? editingServer.optString("transport", "sse") : "sse";
        final int[] transportIdx = {"streamable-http".equals(transportEditing) ? 2 : ("stdio".equals(transportEditing) ? 0 : 1)};
        final String[] transports = {"stdio", "sse", "streamable-http"};
        com.google.android.material.button.MaterialButton btnTrans =
                new com.google.android.material.button.MaterialButton(this);
        btnTrans.setAllCaps(false);
        btnTrans.setText(mcpTransportText(transportIdx[0], transports));
        layout.addView(btnTrans);

        TextInputEditText etCmd = new TextInputEditText(this);
        etCmd.setHint("命令 (stdio): npx / uvx / python");
        layout.addView(etCmd);

        TextInputEditText etArgs = new TextInputEditText(this);
        etArgs.setHint("参数 JSON: [\"-y\",\"@modelcontextprotocol/server-filesystem\",\"/sdcard\"]");
        layout.addView(etArgs);

        TextInputEditText etUrl = new TextInputEditText(this);
        etUrl.setHint("IP 或 URL: 192.168.1.100");
        layout.addView(etUrl);

        if (editingServer != null) {
            etName.setText(editingServer.optString("name", ""));
            etCmd.setText(editingServer.optString("command", ""));
            JSONArray args = editingServer.optJSONArray("args");
            if (args != null) etArgs.setText(args.toString());
            etUrl.setText(editingServer.optString("url", ""));
        }

        btnTrans.setOnClickListener(v -> {
            transportIdx[0] = (transportIdx[0] + 1) % 3;
            btnTrans.setText(mcpTransportText(transportIdx[0], transports));
            updateMcpDialogFields(transportIdx[0], etCmd, etArgs, etUrl);
        });
        updateMcpDialogFields(transportIdx[0], etCmd, etArgs, etUrl);

        new AlertDialog.Builder(this)
                .setTitle(editingServer == null ? "添加 MCP Server" : "编辑 MCP Server")
                .setView(layout)
                .setPositiveButton(editingServer == null ? "添加" : "保存", (d, w) -> {
                    String name = etName.getText().toString().trim();
                    try {
                        JSONObject srv = new JSONObject();
                        srv.put("transport", transports[transportIdx[0]]);
                        srv.put("enabled", initialEnabled);
                        if (transports[transportIdx[0]].equals("stdio")) {
                            if (name.isEmpty()) { Toast.makeText(this, "stdio 需要填写名称", Toast.LENGTH_SHORT).show(); return; }
                            srv.put("name", name);
                            srv.put("command", etCmd.getText().toString().trim());
                            String a = etArgs.getText().toString().trim();
                            if (!a.isEmpty()) srv.put("args", new JSONArray(a));
                        } else {
                            String url = normalizeMcpRemoteUrl(etUrl.getText().toString().trim(), transports[transportIdx[0]]);
                            if (url.isEmpty()) { Toast.makeText(this, "请填写 IP 或 URL", Toast.LENGTH_SHORT).show(); return; }
                            srv.put("name", name.isEmpty() ? makeMcpServerName(url) : name);
                            srv.put("url", url);
                        }
                        if (editIndex >= 0) {
                            mcpServers.put(editIndex, srv);
                        } else {
                            mcpServers.put(srv);
                        }
                        saveMcpConfig();
                        refreshMcpList();
                    } catch (Exception ex) {}
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // ── 辅助 ─────────────────────────────────────────────────

    private static String apiKeyIndexed(int index) {
        return "api_key_" + index;
    }

    private void updateMcpDialogFields(int transportIdx, View etCmd, View etArgs, View etUrl) {
        boolean stdio = transportIdx == 0;
        etCmd.setVisibility(stdio ? View.VISIBLE : View.GONE);
        etArgs.setVisibility(stdio ? View.VISIBLE : View.GONE);
        etUrl.setVisibility(stdio ? View.GONE : View.VISIBLE);
    }

    private String mcpTransportText(int transportIdx, String[] transports) {
        switch (transportIdx) {
            case 0: return "传输: stdio (本地)";
            case 2: return "传输: streamable-http (远程)";
            default: return "传输: sse (远程)";
        }
    }

    private String normalizeMcpRemoteUrl(String input, String transport) {
        try {
            URI uri = URI.create(input);
            String scheme = uri.getScheme() == null ? "http" : uri.getScheme();
            String host = uri.getHost();
            if (host == null || host.isEmpty()) return input;
            int port = uri.getPort() >= 0 ? uri.getPort() : 3000;
            String path = uri.getPath();
            // SSE 传统协议路径默认 /sse；Streamable HTTP 保留用户输入的路径
            if (path == null || path.isEmpty() || "/".equals(path)) {
                path = "sse".equals(transport) ? "/sse" : ("/mcp".equals(path) ? path : "");
            }
            String query = uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery();
            return scheme + "://" + host + ":" + port + path + query;
        } catch (Exception ignored) {
            return input;
        }
    }

    private String makeMcpServerName(String url) {
        try {
            URI uri = URI.create(url);
            String host = uri.getHost();
            if (host != null && !host.isEmpty()) {
                String name = host.replaceAll("[^A-Za-z0-9]+", "-");
                return name.startsWith("-") ? name.substring(1) : name;
            }
        } catch (Exception ignored) {}
        return "remote-mcp";
    }

    private boolean isAnyDefaultUrl(String url) {
        if (url.isEmpty()) return true;
        for (ProviderDef p : PROVIDERS) {
            if (url.equals(p.defaultBaseUrl)) return true;
        }
        return false;
    }

    private GradientDrawable makePanelBackground() {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(themeColor("colorSurfaceVariant", 0xFFF5F5F5));
        bg.setCornerRadius(dp(8));
        bg.setStroke(dp(1), themeColor("colorOutline", 0xFFE0E0E0));
        return bg;
    }

    private int themeColor(String attrName, int fallback) {
        int attr = getResources().getIdentifier(attrName, "attr", getPackageName());
        if (attr == 0) return fallback;
        TypedValue value = new TypedValue();
        return getTheme().resolveAttribute(attr, value, true) ? value.data : fallback;
    }

    private int dp(int value) {
        return (int) TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP,
                value,
                getResources().getDisplayMetrics());
    }

    private static class TestResult {
        final boolean success;
        final String detail;
        TestResult(boolean success, String detail) {
            this.success = success;
            this.detail = detail;
        }
    }
}
