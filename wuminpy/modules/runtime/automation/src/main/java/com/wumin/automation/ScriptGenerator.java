package com.wumin.automation;

import org.json.JSONObject;

import java.util.List;

/** 把录制的步骤生成 wumin_auto 脚本。 */
final class ScriptGenerator {

    private ScriptGenerator() {}

    static String generate(String name, List<JSONObject> steps) {
        StringBuilder sb = new StringBuilder();
        sb.append("# -*- coding: utf-8 -*-\n");
        sb.append("\"\"\"由操作录制生成：").append(name).append("，共 ")
                .append(steps.size()).append(" 步。\n\n");
        sb.append("运行：先确认无障碍已开启，再执行本脚本。\"\"\"\n");
        sb.append("import time\n\n");
        sb.append("import wumin_auto as auto\n\n\n");
        sb.append("def main():\n");
        sb.append("    auto.require_service()\n");
        if (steps.isEmpty()) {
            sb.append("    print(\"没有录到操作\")\n");
            sb.append("    return False\n");
        }
        int index = 0;
        long prevTs = 0;
        for (JSONObject step : steps) {
            long ts = step.optLong("ts", 0);
            if (prevTs > 0 && ts > prevTs) {
                double delay = Math.min(3.0, Math.max(0.3, (ts - prevTs) / 1000.0));
                sb.append("    time.sleep(").append(String.format(java.util.Locale.US, "%.1f", delay))
                        .append(")\n");
            }
            prevTs = ts;
            index++;
            String action = step.optString("a");
            if ("click".equals(action)) {
                appendClick(sb, step, index);
            } else if ("long".equals(action)) {
                appendLong(sb, step, index);
            } else if ("app".equals(action)) {
                sb.append("    # ").append(index).append(". 启动应用 ")
                        .append(step.optString("package")).append("\n");
                sb.append("    auto.launch(").append(py(step.optString("package")))
                        .append(", delay=1500)\n");
            } else if ("input".equals(action)) {
                appendInput(sb, step, index);
            } else if ("scroll".equals(action)) {
                sb.append("    # ").append(index).append(". 滚动\n");
                sb.append("    auto.").append("down".equals(step.optString("dir"))
                        ? "scrollDown()" : "scrollUp()").append("\n");
            }
        }
        sb.append("    print(\"录制脚本执行完成\")\n");
        sb.append("    return True\n\n\n");
        sb.append("if __name__ == \"__main__\":\n");
        sb.append("    main()\n");
        return sb.toString();
    }

    private static void appendClick(StringBuilder sb, JSONObject step, int index) {
        String text = step.optString("text", "");
        String desc = step.optString("desc", "");
        String id = step.optString("id", "");
        sb.append("    # ").append(index).append(". 点击")
                .append(text.isEmpty() ? (desc.isEmpty() ? "坐标" : "「" + desc + "」")
                        : "「" + text + "」").append("\n");
        String selector = null;
        if (!text.isEmpty()) selector = "auto.text(" + py(text) + ")";
        else if (!desc.isEmpty()) selector = "auto.desc(" + py(desc) + ")";
        else if (!id.isEmpty()) selector = "auto.id(" + py(id) + ")";
        if (step.optBoolean("lc", false)) {
            sb.append("    # 该控件支持长按：需要长按的话把 click() 改成 longClick()\n");
        }
        if (selector != null) {
            sb.append("    node = ").append(selector).append(".findOne(3)\n");
            sb.append("    if node is not None:\n");
            sb.append("        node.click()\n");
            sb.append("    else:\n");
            sb.append("        auto.click(").append(step.optInt("x", 540)).append(", ")
                    .append(step.optInt("y", 1200)).append(")\n");
        } else {
            sb.append("    auto.click(").append(step.optInt("x", 540)).append(", ")
                    .append(step.optInt("y", 1200)).append(")\n");
        }
    }

    private static void appendLong(StringBuilder sb, JSONObject step, int index) {
        String text = step.optString("text", "");
        String desc = step.optString("desc", "");
        sb.append("    # ").append(index).append(". 长按")
                .append(text.isEmpty() ? (desc.isEmpty() ? "坐标" : "「" + desc + "」")
                        : "「" + text + "」").append("\n");
        String selector = null;
        if (!text.isEmpty()) selector = "auto.text(" + py(text) + ")";
        else if (!desc.isEmpty()) selector = "auto.desc(" + py(desc) + ")";
        if (step.optBoolean("lc", false)) {
            sb.append("    # 该控件支持长按：需要长按的话把 click() 改成 longClick()\n");
        }
        if (selector != null) {
            sb.append("    node = ").append(selector).append(".findOne(3)\n");
            sb.append("    if node is not None:\n");
            sb.append("        node.longClick()\n");
            sb.append("    else:\n");
            sb.append("        auto.longClick(").append(step.optInt("x", 540)).append(", ")
                    .append(step.optInt("y", 1200)).append(", 1000)\n");
        } else {
            sb.append("    auto.longClick(").append(step.optInt("x", 540)).append(", ")
                    .append(step.optInt("y", 1200)).append(", 1000)\n");
        }
    }

    private static void appendInput(StringBuilder sb, JSONObject step, int index) {
        String text = step.optString("text", "");
        String id = step.optString("id", "");
        sb.append("    # ").append(index).append(". 输入「").append(text).append("」\n");
        if (!id.isEmpty()) {
            sb.append("    node = auto.id(").append(py(id)).append(").findOne(2)\n");
        } else {
            sb.append("    node = auto.className(\"android.widget.EditText\").findOne(2)\n");
        }
        sb.append("    if node is None:\n");
        sb.append("        auto.click(").append(step.optInt("x", 540)).append(", ")
                .append(step.optInt("y", 1200)).append(")\n");
        sb.append("    else:\n");
        sb.append("        node.click()\n");
        sb.append("    time.sleep(0.3)\n");
        sb.append("    auto.inputText(").append(py(text)).append(")\n");
    }

    private static String py(String value) {
        String escaped = value.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "");
        return "\"" + escaped + "\"";
    }
}
