# 桥接验证套件

覆盖 Python↔Java 桥接的功能、边界、并发、异常，以及 MCP 工具层。

## 一键运行

```bash
# 设备需已安装 App 且开启内置 MCP 服务
adb forward tcp:8099 tcp:8099
python3 verify.py                # 等价 --mode full
```

退出码：`0` 全过 / `1` 有 FAIL·TIMEOUT·ERROR / `2` 未就绪（没装 App、拿不到 token、MCP 不通）。
未就绪时打印的修复命令可直接照抄，**不会卡住等待**。

**首次安装后第一跑要多等**：App 要解压 50MB+ 内置运行环境（1~3 分钟），这期间脚本会
打印"内置运行环境初始化中…"并自动等待，最多 180s，不必手动重跑。

## 为什么重写过一版

旧入口 `run_all.py` / `run_all_windows.py` 有四个会导致"卡住或误报"的结构性问题，已删除：

| 旧问题 | 现在 |
|---|---|
| 套件跑完才 `cat` 固定路径的结果文件；套件没写出来时读到**上一轮的旧 JSON** | 每次运行独立目录 `runs/<run_id>/`，启动前断言结果文件不存在，存在即判"陈旧污染"并报 ERROR |
| `rpc()` 默认超时 1800s，卡死时静默干等半小时 | 宿主硬预算（core/proxy 150s、edge 180s、brutal 420s）+ 设备侧 `timeout_ms` 双兜底；超时后**继续跑下一个套件** |
| 套件结束才一次吐出 stdout，分不清"卡住"还是"在跑" | 设备侧逐用例写进度文件，宿主 `tail -n +N` 增量拉取并实时打印；15s 无新用例打"设备仍在跑（最后启动：X）" |
| PC 上 `Path("/sdcard/...").is_file()` 恒 False，`mcp.python_run` 必然假失败 | 改为在设备上核对标记文件，不再需要平台分支 |

顺带修掉一个套件自身 bug：`suite_core.py` 原先把汇总写在文件**中部**，其后注册的 6 个用例
一直照常执行却从未计入结果（对外报 32，实际 38）。

## 常用命令

```bash
python3 verify.py --list                 # 只打印将执行什么
python3 verify.py --mode fast            # 跳过 brutal（迭代用，约 10s）
python3 verify.py --mode suite --suites core,edge
python3 verify.py --no-mcp               # 只跑桥接套件
python3 verify.py --allow-net            # 允许依赖外网的用例（默认记 SKIP，不算失败）
python3 verify.py --json out.json        # 机器可读报告
python3 verify.py --self-test            # 用内置 mock MCP 自检本脚本，不碰真机
```

报告默认写到 `%TEMP%/wumin_verify_<run_id>.json`，含 run_id、机型/SDK/ABI、App 版本号、
git HEAD 与 dirty 标记——结果能归属到具体构建。

`--self-test` 是这套工具的护栏：用本地 HTTP mock 冒充 MCP，钉住"正常 / 卡死 / 汇总早写 /
陈旧文件"四条路径，`10/10` 才算 harness 本身可信。**改动 `verify.py` 后先跑它。**

## 真机踩坑（Android 10 首次安装，2026-12）

换到一台全新设备（Redmi Note 7 Pro / API 29 / arm64）后暴露的问题，都已固化进脚本：

| 现象 | 真因 | 现在 |
|---|---|---|
| 报"设备上没有安装 App"，其实装着且在前台 | 首次启动要把 50MB+ 内置资源解压到 `files/usr`（1~3 分钟），期间 `shell_exec` / `python_eval` 一律报 `No such file or directory` → 指纹全空 → 误判成没装 | `preflight` 只要 MCP 通道应答就认定"已安装"；再加 `wait_env()` 轮询内嵌引擎直到可用（最多 180s），期间打印"环境初始化中" |
| `import wumin.bridge` 报 `No module named 'javabridge'` | `python_eval` 默认引擎是 `usr/bin/python3` **子进程**，没有 JNI 桥；桥只存在于进程内的 `engine="app"` | 桥接用例一律固定 `engine="app"` |
| `null_result` / `null_return` 在老设备失败 | 用例用了 `Objects.requireNonNullElse`，那是 **API 30** 才有的方法 | 改用 `System.getProperty("wumin.absent.key")` 造 null，任何版本都有，且直接断言 Java null → Python None |
| `file_write` 报"缺少参数: content" | App 的 `requireString` 把**空串**当缺参 | 写标记文件给 `"\n"` 而不是 `""` |
| `trigger_run` 返回 run_id 但脚本没跑 | 触发器排队异步执行，刚跑完三个套件时更慢 | 轮询上限提到 25s，超时才判失败并提示"执行队列被占用" |
| full 模式跑到 brutal 中段整轮卡死 420s | Java 线程回调抛 Python 异常 → 引擎硬死锁（真实缺陷，见 `docs/java-py-bridge.md` 坑 8） | 该回归已移出套件，改由 `verify.py` 的 `script_crash_isolated` 从外部驱动（崩一个脚本进程后断言池子仍能执行新脚本） |

## 套件

| 文件 | 内容 | 用例 |
|---|---|---|
| `suite_core.py` | 静态/实例调用、字段、重载、代理、异常、大对象 | 38 |
| `suite_edge.py` | 数值边界、数组/Map、异常与异常压力、生命周期、重载、批量调用、C 层只读诊断、CLOCK-LRU 缓存、弱引用回收、40 参数局部帧、小批量短路与回调 soak | 53 |
| `suite_brutal.py` | 类型边界、20k 对象、10MB 数组、线程回调、GC | 17 |
| `suite_proxy.py` | 故意写错：错签名/错返回/异常/多线程/失效对象 | 15 |

合计 123 项桥接用例，外加 `verify.py` 的 28 项 MCP 检查、崩溃隔离与 14 项微基准。
新增套件照下节协议写即可。

### 崩溃隔离检查（不在套件内）

`script_crash_isolated`（`verify.py:643-713`）由宿主驱动：让一个脚本进程崩溃，再断言
`ScriptProcessPool` 仍能执行新脚本。它取代了早期放在 `suite_brutal` 末尾的
`proxy_exception_survives` 用例——后者会让整个内嵌引擎死锁，连带吞掉同套件后续用例。
`--allow-hang` 参数并未实现，仓库里也不再注册该用例；`--mode full` 会无条件执行崩溃隔离检查。

## 套件协议

套件由 `verify.py` 在设备侧 `exec` 执行，可用的注入名字：

| 名字 | 用途 |
|---|---|
| `pulse(msg)` | 写一行进度，**每个用例恰好一行**（宿主按行数核对用例数，重复会误判） |
| `stage(msg)` | 写一行元信息，不计入用例数，例如 `stage("run xxx")` |
| `RESULT_PATH` | 本次运行专属结果路径，**必须写到这里**，不要写死 `/sdcard/...` |

```python
_pulse = globals().get("pulse") or (lambda _m: None)      # 单独 exec 时退化为无操作
_stage = globals().get("stage") or (lambda _m: None)
_out   = globals().get("RESULT_PATH") or "/sdcard/PYScripts/bridge_x.json"

def t(name, fn, expect=None):
    _stage("run " + name)
    ...
    _pulse("%s %s" % (name, "ok" if ok else "FAIL"))      # 一例一次，别重复
```

结果 JSON 形状：`{"total": N, "passed": N, "failed": N, "results": [...]}`；
`results` 元素可以是 dict（含 `name`/`ok`）或 list（`[name, ok, msg]`），两种都支持。

**汇总必须放在文件末尾。** 宿主会核对 `progress 行数 == total`，对不上就报
"汇总在用例未跑完时写出"——这正是旧 `suite_core.py` 的病。

## 依赖条件

- 设备已安装 App 并开启内置 MCP 服务（端口 8099），PC 上 `adb forward tcp:8099 tcp:8099`
- token 解析顺序见 `device.py`：环境变量 `WUMIN_TOKEN` → 设备 token 文件 → 经 adb 读取 → 本目录 `.wumin_token`

  > token 文件是 **两行**（`token`、`端口`）。整段 `adb exec-out cat` 会拼成一串导致 401。
  > 更隐蔽的是：远端文件不存在时 adb 会把错误文本写进 stdout 而 returncode 仍是 0——
  > `device.py` 已对 token 做格式校验，避免把错误信息当 token 发出去。

## 微基准

```bash
python3 run_bench.py <label>          # 例: before / after
```

在 App 内嵌解释器里测单次调用延迟（热身 300 次 + 连跑 20000 次取均值），输出十四项指标并存为
`%TEMP%/bench_<label>.json`。`verify.py --mode bench` 是它的包装，会把指纹一并写进报告。

## 长稳 soak

```bash
python3 run_soak.py --rounds 100 --proxies 50 --out soak.json
```

每轮创建 50 个 Python 实现的 Java 代理并触发回调，显式释放 Java/Python 句柄后 GC；
每 5 轮调用 `diag_callback_collect()` 并断言缓存归零。默认值下是 100 轮 / 5000 个代理，
检查 `proxy_refs` / `callback_objects` / `callback_types` / `python_proxies` /
`python_java_to_py` 五项峰值不超过阈值。这是有界压力测试，不是小时级时钟长跑。

## 只读诊断接口（engine="app"）

- `javabridge.diag_get()`：返回 `fast_invoke_cache` / `method_cache` / `object_registry` /
  `object_registry_strong` / `object_registry_weak` / `callback_objects` /
  `callback_types` / `proxy_refs` / `python_proxies` / `python_java_to_py` /
  `stats_on` / `gil_release`，全部只读。
  `fast_invoke_cache` 现在是 CLOCK-LRU 中的 **Entry 条目数**（上限 256），不再是 key 数。
- `javabridge.stats_reset()` / `stats_get()`：热路径分段计时（含 `calls`、`jni`、`jni_avg_ns`）。
- `javabridge.set_gil_release(bool)`：切换 GIL 释放策略并返回旧值；测试必须 finally 恢复。
- `javabridge.diag_cache_prime(n)`：测试专用，插入 n 个合成签名，达到 256 条后触发 CLOCK-LRU 淘汰。
- `javabridge.diag_cache_reset()`：测试专用，清 ID 映射；Class 全局引用由 `ClassRefCache` 持有，不释放。
- `javabridge.diag_object_prime(n, weak)`：测试专用，注册 n 个 STRONG/WEAK Java 对象。
- `javabridge.diag_object_collect()`：测试专用，触发 `ObjectRegistry::collectGarbage()`。
- `javabridge.diag_callback_collect()`：测试专用，清空回调对象/类型缓存、重置本线程调用点槽位，并清空 `wumin.proxy` 的 Python 侧代理注册表。

以上诊断入口只在编译宏 `WUMIN_BRIDGE_DIAG` 打开时存在：
`tools/build_native_so.ps1` 默认打开，加 `-Release` 关闭；CMake 用
`-DENABLE_BRIDGE_DIAG=OFF` 关闭。发布版不暴露这些方法，因此 `suite_edge.py`
只适用于诊断版；发布版回归跑 `verify.py --mode suite --suites core,proxy,brutal`。
产物可用 `python3 tests/bridge/check_diag_switch.py --debug <debug.so> --release <release.so>` 校验。

## 已知耗时

`suite_brutal.py` 在 Redmi Note 7 Pro 上实测 2.7s（20k 对象 + 200 次代理 GC）；
旧文档写的「约 4 分钟」是早期设备口径。其余三套合计约 5s。日常迭代仍可用 `--mode fast`。

## CI 真机任务与性能阈值

`.github/workflows/quality.yml` 的 `gate` job 会跑 `check_bench_regression.py --self-test`
（不需真机）。`device-bridge` job 需要带 `self-hosted` / `android-device` 标签的 runner、
已安装 App 并开启 MCP 的设备；通过 `workflow_dispatch` 或仓库变量
`RUN_DEVICE_TESTS=true` 触发。它依次执行：

```bash
adb forward tcp:8099 tcp:8099
python3 tests/bridge/verify.py --mode full
python3 tests/bridge/run_soak.py --rounds 100 --proxies 50 --out ci_out/device_soak.json
python3 tests/bridge/run_bench.py ci_device_1 --out ci_out/bench_ci_device_1.json
python3 tests/bridge/run_bench.py ci_device_2 --out ci_out/bench_ci_device_2.json
python3 tests/bridge/run_bench.py ci_device_3 --out ci_out/bench_ci_device_3.json
python3 tests/bridge/check_bench_regression.py --baseline tests/bridge/bench_baseline.json \
  --current ci_out/bench_ci_device_1.json ci_out/bench_ci_device_2.json ci_out/bench_ci_device_3.json \
  --out ci_out/device_bench_check.json
```

`bench_baseline.json` 是 6 轮真机基准的中位数；当前 3 轮再取中位数，单项慢超过
20% 才判回归（±15% 设备抖动 + 5% 余量）。本机没有自托管 runner，CI job 本身未在这里执行，
但同一命令序列已在真机上跑通并留下证据。

## 2026-12-09~10 真机验证记录（Redmi Note 7 Pro / Android 10 / API 29 / arm64）

| 命令 | 结果 | 证据 |
|---|---|---|
| `python3 tests/bridge/verify.py --self-test` | 10/10，退出码 0 | `wuminpy/backup/selftest_after_fix.txt` |
| `python3 tests/bridge/verify.py --mode full` | PASS 31 / FAIL 0 / SKIP 1；core 38/38、edge 42/42、proxy 15/15、brutal 17/17 | `wuminpy/backup/verify_full_after_fix.txt` |
| `python3 tests/run_all.py --fast` | 8 组 / 0 失败 / 3 跳过；bridge、ui 49/49、auto 31/31、floaty/trigger 均 PASS | `wuminpy/backup/run_all_fast_final.txt` |
| `python3 tools/quality_gate.py --changed` | 0 条新增违规 | 本轮输出 |
| `python3 tests/bridge/verify.py --mode full`（diag 版 `.so`） | PASS 31 / SKIP 1；edge 46/46（含 4 个诊断用例），brutal 17/17 | `wuminpy/backup/verify_full_diag.txt` |
| `python3 tests/bridge/verify.py --mode full`（有界准入版 `.so`） | PASS 31 / SKIP 1；edge 47/47（`diag_cache_bounded` 通过），brutal 17/17 | `wuminpy/backup/verify_full_admission_final.txt` |
| `python3 tests/run_all.py --fast`（有界准入版） | 8 组 / 0 失败 / 3 跳过 | `wuminpy/backup/run_all_fast_admission.txt` |
| `python3 tests/bridge/verify.py --mode full`（WEAK 修复版 `.so`） | PASS 31 / SKIP 1；edge 48/48（`diag_weak_refs_collected` 通过），brutal 17/17 | `wuminpy/backup/verify_full_weakref_final.txt` |
| `python3 tests/run_all.py --fast`（WEAK 修复版） | 8 组 / 0 失败 / 3 跳过 | `wuminpy/backup/run_all_fast_weakref.txt` |
| 回调句柄 A/B（同一设备、同一 `callback_run` 基准，只换 `.so`/Java） | 基线 **6.113 µs** → 句柄版 **6.110 µs**（−0.05%，噪声内）；无收益，已回退 | `wuminpy/backup/bench_callback_baseline.json`、`wuminpy/backup/bench_callback_handle.json` |
| 回退后 `python3 tests/bridge/verify.py --mode full` | PASS 31 / SKIP 1；core 38/38、edge 48/48、proxy 15/15、brutal 17/17 | `wuminpy/backup/verify_full_after_revert2.txt` |
| 回退后 `python3 tests/run_all.py --fast` | 8 组 / 0 失败 / 3 跳过 | `wuminpy/backup/run_all_fast_after_revert.txt` |
| 精确 LRU A/B（同设备、只换 `.so`） | 基线 `static_noargs 1.770` → 精确 LRU `1.956 / 2.002 µs`（约 +11%），两次互斥锁 + 链表移动代价过高，改用 CLOCK-LRU | `wuminpy/backup/bench_lru_baseline_ab.json`、`bench_lru.json`、`bench_lru2.json` |
| CLOCK-LRU A/B（同设备、只换 `.so`） | 基线 `1.774` → 单次查表 CLOCK-LRU `1.860 / 1.901 µs`，其余项互有涨跌，均在 ±15% 抖动内 | `wuminpy/backup/bench_clock_lru_final_baseline.json`、`bench_clock_lru_fast.json`、`bench_clock_lru_final2.json` |
| `python3 tests/bridge/verify.py --mode full`（最终 CLOCK-LRU 版） | PASS 31 / SKIP 1；core 38/38、edge 49/49（`diag_cache_bounded`、`diag_cache_lru_admit_new` 通过）、proxy 15/15、brutal 17/17 | `wuminpy/backup/verify_full_clock_lru_final2.txt` |
| `python3 tests/run_all.py --fast`（最终 CLOCK-LRU 版） | 8 组 / 0 失败 / 3 跳过 | `wuminpy/backup/run_all_fast_clock_lru_final.txt` |
| 回调生命周期 A/B（同设备、只换 `.so`/Java） | 基线 `static_noargs 2.021` → 生命周期版 `1.955 µs`，无回归 | `wuminpy/backup/bench_lifecycle_baseline_ab.json`、`bench_lifecycle_final.json` |
| `python3 tests/bridge/verify.py --mode full`（生命周期治理版） | PASS 31 / SKIP 1；edge 50/50（`proxy_callback_soak` 通过），brutal 17/17 | `wuminpy/backup/verify_full_callback_lifecycle_final.txt` |
| `proxy_callback_soak` 计数 | 300 个代理显式释放后 `object_registry_strong=0`；`System.gc()` 后 `proxy_refs 300→0`；`callback_objects 300→0`、`callback_types 44→0` | `wuminpy/backup/proxy_callback_soak_counts.txt` |
| `python3 tests/run_all.py --fast`（生命周期治理版） | 8 组 / 0 失败 / 3 跳过 | `wuminpy/backup/run_all_fast_callback_lifecycle_final.txt` |
| `python3 tests/bridge/verify.py --mode full`（Python 代理注册表清理版） | PASS 31 / SKIP 1；edge 50/50，brutal 17/17 | `wuminpy/backup/verify_full_pyproxy_registry.txt` |
| `python3 tests/bridge/run_soak.py`（1500 代理） | `ok=True`；`proxy_refs/python_proxies/python_java_to_py` 峰值 0，`callback_objects` 250，`callback_types` 250 | `wuminpy/backup/soak_pyproxy_registry.json` |
| `python3 tests/bridge/run_soak.py`（5000 代理） | `ok=True`；同样五项峰值 `0/250/250/0/0`，全部在阈值内 | `wuminpy/backup/soak_pyproxy_registry_5k.json` |
| `python3 tests/run_all.py --fast`（Python 代理注册表清理版） | 8 组 / 0 失败 / 3 跳过 | `wuminpy/backup/run_all_fast_pyproxy_registry.txt` |
| 独立模板 `.so` 一致性 | 同步前门禁命中 `S1 standalone-native-lib-out-of-sync`；同步后两处 SHA/MD5 一致、门禁 0 违规、JVM 单测 PASS、`template.apk` 无自带 `libwuminpy.so` | `wuminpy/backup/native_sync_gate_before.txt`、`native_sync_gate_after.txt`、`native_sync_hashes.txt`、`native_sync_unit_test.txt`、`template_apk_native_entries.txt` |
| 诊断入口编译开关（二进制） | Debug 版 11 个诊断入口全部存在，Release 版全部不存在，核心入口两版都在；`ok=true` | `wuminpy/backup/diag_switch_binary_check.json`、`diag_switch_binary_check.txt` |
| 诊断入口编译开关（真机 Release） | `verify.py --mode suite --suites core,proxy,brutal` PASS 30 / SKIP 1；`diag_*`/`stats_*`/`set_gil_release` 运行时均 `hasattr=False`，核心入口 `True`，`Math.max(3,7)=7` | `wuminpy/backup/verify_suites_diag_off.txt`、`diag_off_python_check.txt` |
| 诊断入口编译开关（真机 Debug 恢复） | `verify.py --mode full` PASS 31 / SKIP 1；edge 50/50、brutal 17/17 | `wuminpy/backup/verify_full_diag_on_restored.txt` |
| 门禁增量路径修复 | 修复前 `git -C wuminpy diff` 返回的 `wuminpy/` 前缀路径无法被 `ROOT / f` 解析，`--changed` 曾跳过扫描；现在同时保留 `backup/` 等 ROOT 相对路径。诊断开关这种「C 源码变但 Debug .so 字节不变」的提交，需随 PR 附 `diag_switch_binary_check.json` 证据，否则仍按 S0 拦截。修复后 `--changed` / `--all` 均 0 新增违规 | `wuminpy/backup/gate_path_bug_evidence.txt`、`gate_path_fix_after.txt`、`quality_gate_changed.txt`、`quality_gate_all.txt` |
| CI 真机序列（本地同款） | `verify.py --mode full` PASS 31 / SKIP 1；1000 代理 soak `ok=True`；三轮基准中位数门禁 PASS（阈值 20%，最大 `static_noargs +7.57%`） | `wuminpy/backup/verify_full_ci_gate.txt`、`soak_ci_gate.json`、`bench_ci_gate1.json`~`bench_ci_gate3.json`、`bench_gate_ci_pass.json` |
| 性能阈值门禁自检 | `--self-test` 放行正常波动、拦截中位数 +33%；构造 +35% 回归样本时 `FAIL`；workflow YAML 解析出 `gate` / `device-bridge` 两个 job | `wuminpy/backup/bench_gate_self_test.txt`、`bench_gate_fake_fail.txt`、`ci_workflow_yaml_check.txt` |
| 动态局部帧（真机） | `verify.py --mode full` PASS 31 / SKIP 1；edge 52/52，新增 `many_args_primitives`（40 个 int）与 `many_args_objects`（40 个 String）均通过 | `wuminpy/backup/verify_full_dynamic_frame.txt` |
| 动态局部帧（A/B） | 固定 32 容量版 40 参数调用 `28.997 µs` → 动态容量版三轮中位数 `29.120 µs`（+0.42%，噪声内）；本机 ART 未因 32 容量失败，改动的价值是不再依赖 ART 扩容局部引用表；三轮基准门禁 PASS | `wuminpy/backup/bench_fixed_frame_40.json`、`bench_dynamic_frame1.json`~`bench_dynamic_frame3.json`、`bench_gate_dynamic_frame.json` |
| 诊断开关回归 | 动态帧改动后重建 Release `.so`，`check_diag_switch.py` 仍 `ok=true`；宿主/模板 `.so` 同步为同一哈希 | `wuminpy/backup/diag_switch_binary_check.json`、`dynamic_frame_hashes.txt` |
| 小批量短路（真机） | `verify.py --mode full` PASS 31 / SKIP 1；edge 53/53，`batch_single` / `batch_overloads` / `batch_eight` 全通过；brutal 17/17 | `wuminpy/backup/verify_full_batch_shortcut.txt` |
| 小批量短路（A/B） | 基线 `batch_1 18.829 µs`、`batch_8 96.213 µs` → 短路版三轮中位数 `6.347 / 35.044 µs`（−66.29% / −63.58%）；其余指标均在 20% 阈值内，门禁 PASS | `wuminpy/backup/bench_batch_baseline1.json`~`3.json`、`bench_batch_shortcut1.json`~`3.json`、`bench_gate_batch_shortcut.json`、`batch_shortcut_ab.txt` |
| 回调批量取参尝试 | JNI 没有 `GetObjectArrayRegion` API，已撤回该不可编译方案；保留 `callback_run` 微基准作为回调回归指标 | `wuminpy/backup/bench_batch_shortcut_runs.txt` |

3 个 SKIP 均为设备端可选 Python 依赖缺失（`numpy` / `wumin_images`），由
`tests/run_all.py` 的 `optional_modules_available()` 判定后跳过，并在设备结果 JSON 中留下
`ModuleNotFoundError` 证据；`profile.sdk` 断言与本机 API 29 的差异也不计入桥接回归。
改 C 源码或替换 `libwuminpy.so` 时，按 `.github/pull_request_template.md` 必须附 `--mode full` 报告。
