@echo off
setlocal
chcp 65001 >nul

cd /d "%~dp0"

echo WuminPy 发布工具
echo.
echo 请选择发布目标：
echo   1. Gitee（推荐国内更新源）
echo   2. GitHub
echo   3. Gitee + GitHub
echo.
set /p TARGET_INPUT=请输入 1/2/3（默认 1）: 

set "PUBLISH_TARGET=Gitee"
if "%TARGET_INPUT%"=="2" set "PUBLISH_TARGET=GitHub"
if "%TARGET_INPUT%"=="3" set "PUBLISH_TARGET=Both"

echo.
echo Token 只在本次窗口中临时使用，不会写入文件。
echo.

if /I "%PUBLISH_TARGET%"=="GitHub" goto NEED_GITHUB
if /I "%PUBLISH_TARGET%"=="Both" goto NEED_GITHUB
goto AFTER_GITHUB

:NEED_GITHUB
echo GitHub Token 需要当前仓库 Contents read/write 权限。
set /p GITHUB_TOKEN_INPUT=请输入 GitHub Token: 
if "%GITHUB_TOKEN_INPUT%"=="" (
    echo.
    echo 缺少 GitHub Token。
    pause
    exit /b 1
)

:AFTER_GITHUB
if /I "%PUBLISH_TARGET%"=="Gitee" goto NEED_GITEE
if /I "%PUBLISH_TARGET%"=="Both" goto NEED_GITEE
goto AFTER_GITEE

:NEED_GITEE
echo Gitee Token 需要当前仓库发行版/代码写入权限。
set /p GITEE_TOKEN_INPUT=请输入 Gitee Token: 
if "%GITEE_TOKEN_INPUT%"=="" (
    echo.
    echo 缺少 Gitee Token。
    pause
    exit /b 1
)

:AFTER_GITEE
echo.
set /p RELEASE_NOTES_INPUT=单行更新说明（可留空）: 
if "%RELEASE_NOTES_INPUT%"=="" (
    set "RELEASE_NOTES_INPUT=WuminPy update"
)

echo.
echo 多行更新说明请先写到 Markdown 文件，再在下面填写路径。
set /p RELEASE_NOTES_FILE_INPUT=更新说明 Markdown 文件路径（可选）: 

echo.
set /p BUMP_PATCH_INPUT=是否自动递增补丁版本？例如 1.0.2 到 1.0.3（Y/N）: 

echo.
echo 开始构建并发布到 %PUBLISH_TARGET% ...
echo.

set "BUMP_PATCH_ARG="
if /I "%BUMP_PATCH_INPUT%"=="Y" (
    set "BUMP_PATCH_ARG=-BumpPatchVersion"
)

if "%RELEASE_NOTES_FILE_INPUT%"=="" (
    powershell.exe -NoProfile -ExecutionPolicy Bypass -Command "$env:GITHUB_TOKEN=$env:GITHUB_TOKEN_INPUT; $env:GITEE_TOKEN=$env:GITEE_TOKEN_INPUT; & '.\scripts\publish-github-release.ps1' -Target '%PUBLISH_TARGET%' -ReleaseNotes $env:RELEASE_NOTES_INPUT %BUMP_PATCH_ARG%"
) else (
    powershell.exe -NoProfile -ExecutionPolicy Bypass -Command "$env:GITHUB_TOKEN=$env:GITHUB_TOKEN_INPUT; $env:GITEE_TOKEN=$env:GITEE_TOKEN_INPUT; & '.\scripts\publish-github-release.ps1' -Target '%PUBLISH_TARGET%' -ReleaseNotes $env:RELEASE_NOTES_INPUT -ReleaseNotesFile $env:RELEASE_NOTES_FILE_INPUT %BUMP_PATCH_ARG%"
)

echo.
if errorlevel 1 (
    echo 发布失败，请查看上面的错误信息。
) else (
    echo 发布完成。
)
pause
