# Gitee / GitHub Release 更新发布配置

主 App 的“检查更新”会优先读取 Gitee，失败后回退 GitHub：

```text
https://gitee.com/api/v5/repos/liu1352183717/wuminpy/releases/latest
```

```text
https://api.github.com/repos/liu1352183717/wuminpy/releases/latest
```

更新器会读取 Release 信息，并从附件中选择 `.apk` 下载。

仓库配置在 `app/src/main/res/values/strings.xml`：

```xml
<string name="app_update_gitee_owner">liu1352183717</string>
<string name="app_update_gitee_repo">wuminpy</string>
<string name="app_update_github_owner">liu1352183717</string>
<string name="app_update_github_repo">wuminpy</string>
```

国内用户建议优先维护 Gitee Release，GitHub 作为备用源。

## 1. 准备 Token

GitHub Token 需要当前仓库的 `Contents read/write` 权限。

PowerShell 临时配置：

```powershell
$env:GITHUB_TOKEN="你的_GitHub_token"
```

Gitee Token 需要当前仓库的发行版/代码写入权限。

PowerShell 临时配置：

```powershell
$env:GITEE_TOKEN="你的_Gitee_token"
```

不要把 token 写进源码、文档、bat 或提交记录。Token 泄露后要立即删除并重新生成。

## 2. 双击发布

可以直接双击项目根目录的：

```text
publish-github-release.bat
```

脚本会让你选择：

1. Gitee
2. GitHub
3. Gitee + GitHub

然后输入对应平台的 token、更新说明、是否自动递增版本号。

多行更新说明建议写入 Markdown 文件，例如：

```text
release-notes.md
```

双击脚本时在“更新说明 Markdown 文件路径”中填写这个文件路径。

## 3. 命令行发布

当前 App 版本在 `app/build.gradle.kts` 的 `versionName` 中配置。

只发布到 Gitee：

```powershell
.\scripts\publish-github-release.ps1 -Target Gitee -ReleaseNotes "更新说明"
```

只发布到 GitHub：

```powershell
.\scripts\publish-github-release.ps1 -Target GitHub -ReleaseNotes "更新说明"
```

同时发布到 Gitee 和 GitHub：

```powershell
.\scripts\publish-github-release.ps1 -Target Both -ReleaseNotesFile .\release-notes.md
```

发布时自动递增补丁版本，例如 `1.0.2` 到 `1.0.3`：

```powershell
.\scripts\publish-github-release.ps1 -Target Gitee -BumpPatchVersion -ReleaseNotesFile .\release-notes.md
```

如果只想本地构建并整理 APK，不上传：

```powershell
.\scripts\publish-github-release.ps1 -PrepareOnly
```

脚本会执行：

1. 构建 `:app:assembleRelease`
2. 复制 APK 到 `releases/wuminpy-v版本.apk`
3. 创建或更新 Release
4. 上传 APK 附件

如果 Gitee 仓库还是空仓库，脚本会先通过 Gitee API 创建一个 `README.md` 初始化 `master` 分支。Gitee Release 必须绑定已有分支或提交，否则无法创建。

## 4. API 上传说明

发布脚本已经使用 API 上传，不需要手动打开网页上传。

GitHub 使用：

```text
https://api.github.com/repos/{owner}/{repo}/releases
https://uploads.github.com/repos/{owner}/{repo}/releases/{release_id}/assets
```

Gitee 使用：

```text
https://gitee.com/api/v5/repos/{owner}/{repo}/releases
https://gitee.com/api/v5/repos/{owner}/{repo}/releases/{release_id}/attach_files
```

Gitee 附件上传使用 `curl.exe` 发送 multipart 表单。Windows 10/11 通常自带 `curl.exe`。

## 5. 覆盖安装要求

上传的 APK 必须满足：

- 包名和当前主 App 一致
- 使用同一个签名证书
- `versionName` 高于当前 App 版本
- Release tag 使用 `v版本号`，例如 `v1.0.3`
- Release 附件中包含 `.apk`

如果签名不同，Android 会拒绝覆盖安装。
