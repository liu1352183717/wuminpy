"""通过已安装应用的 MCP，在 Android WebView 中测试本地编辑器文档切换逻辑。"""
import argparse
from pathlib import Path
import subprocess
import sys
import time

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "tests/bridge"))
import device

ASSETS = ROOT / "modules/feature/codeeditor/src/main/assets/editor"
# Android 通知接口只收事件。测试使用应用资产中的 CodeMirror 模块和本地的文档管理脚本。
TESTS = r"""
document.addEventListener("DOMContentLoaded", () => {
    let count = 0;
    function check(ok, name) {
        if (!ok) throw Error(name);
        count++;
    }
    try {
        const view = window.wuminDocument;
        check(!!window.editor, "CodeMirror initialization");
        check(view.replace("first\r\nnext", true, false, 1), "load");
        check(view.dirty() === false, "clean after load");
        check(view.capture(1) === "first\nnext", "line endings");
        check(view.stats().join(",") === "10,2,2", "line and word counts");
        window.insertText("typing");
        check(!view.finishSave(true) && view.dirty(), "edit during save");
        check(!view.replace("lost", false, false, 2), "stale load");
        const text = view.capture(1);
        check(text.includes("typing"), "preserve edit");
        check(!view.finishSave(false) && view.dirty(), "cancel");
        check(view.capture(1) === text && view.finishSave(true), "save");
        check(view.replace("", false, false, 3) && view.capture(3) === "", "empty file");
        check(view.finishSave(true), "save empty");
        check(view.stats().join(",") === "0,1,0", "empty stats");
        const set = window.setContent;
        window.setContent = () => set("partial");
        check(!view.replace("wanted", false, false, 4), "reject partial load");
        window.setContent = set;
        check(window.getContent() === "" && !view.dirty(), "restore previous state");
        const chunk = "🐍汉字\n".repeat(20000);
        for (let i = 0; i < 12; i++) view.append(chunk, i === 0);
        check(view.replace(null, false, false, 5), "large file");
        check(view.capture(5) === chunk.repeat(12), "large content");
        check(view.stats().join(",") === "1200000,240001,240000", "large stats");
        check(view.finishSave(true), "save large");
        check(view.replace("draft", false, true, 6) && view.dirty(), "restore draft");
        check(!view.replace("later", false, false, 7) && view.capture(6) === "draft", "keep draft");
        // Simulate a completed replacement whose callback has not reached Android.
        check(view.isCurrent(6) && !view.isCurrent(5), "recover missed acknowledgement");
        check(view.capture(5) === null, "reject stale save");
        check(view.draft(5) === null && view.draft(6) === "draft", "reject stale draft");
        check(!view.replace("late", true, false, 5) && view.capture(6) === "draft", "late forced load");
        document.title = "PASS " + count;
    } catch (e) {
        document.title = "FAIL " + count + " " + e.message;
    }
});
"""

RUNNER = r'''
def test_editor(html):
    import threading
    import time
    from wumin.util.context import get_application_context, run_on_ui_thread
    from wumin.bridge import JavaClass

    def ui(action):
        done = threading.Event()
        result = []
        def call():
            try:
                result.append(action())
            except Exception as exc:
                result.append(exc)
            finally:
                done.set()
        run_on_ui_thread(call)
        if not done.wait(8):
            raise TimeoutError("WebView UI timeout")
        if isinstance(result[0], Exception):
            raise result[0]
        return result[0]

    context = get_application_context()
    # 旧包里的脚本进程会抢占主进程的 WebView 目录，销毁控件也不会释放锁。
    try:
        context.getClassLoader().loadClass("com.wumin.core.WebViewProcess")
    except Exception:
        raise RuntimeError("请先安装已隔离 WebView 数据目录的新包") from None
    webview = ui(lambda: JavaClass("android.webkit.WebView")(context))
    try:
        def load():
            settings = webview.getSettings()
            settings.setJavaScriptEnabled(True)
            settings.setDomStorageEnabled(True)
            settings.setAllowFileAccessFromFileURLs(True)
            webview.loadDataWithBaseURL("file:///android_asset/editor/index.html",
                                        html, "text/html", "utf-8", None)
        ui(load)
        for _ in range(100):
            time.sleep(0.15)
            title = ui(lambda: webview.getTitle()) or ""
            if title.startswith(("PASS ", "FAIL ")):
                break
        else:
            raise TimeoutError("WebView document test: " + title)
    finally:
        ui(lambda: webview.destroy())
    if OPEN_EDITOR and title.startswith("PASS "):
        import os
        import tempfile
        package = context.getPackageName()
        process = JavaClass("android.app.Application").getProcessName()
        if not process.startswith(package + ":"):
            raise RuntimeError("Expected an independent script process")
        folder = tempfile.mkdtemp(prefix="editor_test_", dir=context.getCacheDir().getAbsolutePath())
        for name, value in [("a.py", 101), ("b.py", 202)]:
            with open(os.path.join(folder, name), "w") as f:
                f.write(f"print({value})\n")
        intent = JavaClass("android.content.Intent")()
        intent.setClassName(package, "com.wumin.codeeditor.EditorActivity")
        intent.putExtra("file_path", os.path.join(folder, "a.py"))
        intent.addFlags(0x10000000)
        print("OPEN", package, process, os.getpid())
        ui(lambda: context.startActivity(intent))
    print(title)
test_editor(HTML)
'''


def check_activity(output):
    _, package, process, pid = next(line.split() for line in output.splitlines()
                                    if line.startswith("OPEN "))

    def shell(*args):
        return subprocess.check_output(["adb", "shell", *args], timeout=12).decode(errors="replace")

    component = package + "/com.wumin.codeeditor.EditorActivity"
    for _ in range(12):
        time.sleep(0.5)
        activities = shell("dumpsys", "activity", "activities")
        if any("ResumedActivity" in line and component in line for line in activities.splitlines()):
            time.sleep(1)
            top = shell("dumpsys", "activity", "top").rsplit("ACTIVITY ", 1)[-1]
            if component in top and "android.webkit.WebView{" in top and pid in shell("pidof", process).split():
                print("PASS EditorActivity +", process)
                return
    raise RuntimeError("编辑器和脚本 WebView 未同时保持运行，请检查前台页面和崩溃日志")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--open-editor", action="store_true", help="Android 9+ 在脚本测试后打开真实编辑器")
    args = parser.parse_args()
    page = (ASSETS / "index.html").read_text(encoding="utf8")
    helper = (ASSETS / "document.js").read_text(encoding="utf8")
    page = page.replace('<script src="./document.js"></script>', (
        "<script>window.Android=new Proxy({},{get:()=>()=>{}});\n" + helper + "</script>"))
    page = page.replace("</body>", "<script>" + TESTS + "</script></body>")
    device.ensure_forward()
    scope = {"HTML": page, "OPEN_EDITOR": args.open_editor}
    result = device.call("python_eval", engine="app", timeout_ms=40000,
                         code=f"import builtins\nbuiltins.exec({RUNNER!r}, {scope!r})")
    output = result.get("output", "").strip()
    print(output[:500])
    if not result.get("ok") or not output.endswith("PASS 25"):
        print(result.get("error", "文档测试失败"))
        return 1
    if args.open_editor:
        check_activity(output)
    return 0


if __name__ == "__main__":
    sys.exit(main())
