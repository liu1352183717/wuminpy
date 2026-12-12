# 发版与发布流程

## 仓库里有什么、没有什么

| 内容 | 位置 | 是否入库 | 说明 |
|---|---|---|---|
| 源码 | 仓库根 | ✅ 约 22 MB / 1765 文件 | 只放能读能改的东西 |
| CPython 运行时 `prefix/` | 仓库根 `prefix/` | ❌ 123 MB | 走 Release 附件，`tools/fetch_prefix.py` 取回 |
| 终端运行时（coreutils/字体/原生程序） | `modules/feature/merminal/prebuilt/assets` | ✅ | 干净克隆能直接构建 |
| 独立打包模板的 so | `standalone-template/jniLibs` | ✅ 14 MB | `:standalone-template` 独立构建要用 |
| 构建产物 / 签名文件 | `build/`、`*.jks`、`local.properties` | ❌ | 自己配 |
| APK | Release 附件 | ❌ | 不进 Git |

克隆后第一件事：

```bash
python wuminpy/tools/fetch_prefix.py        # 下载 prefix 运行时包并校验 sha256
./gradlew :app:assembleDebug
```

`tools/prefix.lock` 记录压缩包名、sha256、体积和两个下载镜像；换 CPython 版本时用
`python wuminpy/tools/pack_prefix.py` 重新出包，把新的 sha256/size 写回 lock。

## 版本号规则

- `app/build.gradle.kts` 的 `versionName` 必须等于 Release 的 tag（`2.6.4` ↔ `v2.6.4`）。
  `publish_release.py` 会先校验，不一致直接拒绝发布。
- `versionCode` 由构建时间自动生成（每分钟一变），保证覆盖安装能升级。
- 发一个新版本 = 改 `versionName` + 提交 + 打 tag + 发 Release。

## 发版步骤

```bash
# 1. 构建 release APK（签名默认取 local.properties 里的 KEYSTORE_FILE_PATH）
./gradlew :app:assembleRelease

# 2. 只有换了 CPython 运行时/依赖才需要重打 prefix 包（并在那一次发布上传）
python wuminpy/tools/pack_prefix.py

# 3. 写更新说明（用户打开 App 弹窗里看到的就是它）
$EDITOR wuminpy/release-notes-v2.6.4.md

# 4. 演练：只打印要上传什么，不改远端
#    默认只传 APK；prefix 只在换运行时的那次加 --with-prefix
GITHUB_TOKEN=... GITEE_TOKEN=... python wuminpy/tools/publish_release.py \
    --version v2.6.4

# 5. 真发：同一条命令加 --apply
#    GitHub 侧若已登录 gh，可直接 GITHUB_TOKEN=$(gh auth token)
#    重复执行是幂等的：已存在的附件会跳过，不会报失败
```

脚本会：校验版本对齐 → 算 sha256 → 在 Gitee/GitHub 创建（或复用）Release →
上传 APK（加 `--with-prefix` 时连 prefix 一起传）。令牌只从环境变量读，不写入仓库。

`tools/prefix.lock` 的 `release = v2.6.4` 是固定的运行时锚点：`fetch_prefix.py` 永远去那一版取，
所以日常发版不需要重复上传 35 MB 的运行时包。

## 代码推送（双仓）

```bash
git remote add gitee  https://gitee.com/liu1352183717/wuminpy.git
git remote add github https://github.com/liu1352183717/wuminpy.git

git push gitee master --tags
git push github master --tags
```

两个仓库内容一致；先推代码再发 Release，Release 才能找到 tag。

## 自检清单

- [ ] `versionName` == tag
- [ ] `./gradlew checkNoHardcodedColors checkRuntimeModularization checkPageShell :app:testDebugUnitTest` 全绿
- [ ] release APK 里 `assets/python` 只剩 `.pyc`（`unzip -l app-debug.apk | grep "\.py$"` 无框架命中）
- [ ] 附件打上 sha256，写进 `prefix.lock`（仅 prefix）
- [ ] 装到真机验证：启动、示例脚本、更新弹窗
