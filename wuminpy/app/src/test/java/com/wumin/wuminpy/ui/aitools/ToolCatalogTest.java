package com.wumin.wuminpy.ui.aitools;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/** 工具列表搜索过滤的回归测试。 */
public class ToolCatalogTest {

    private static AIToolItem tool(String name, String function, String desc, String category) {
        return new AIToolItem("k", name, function, desc, category, 0);
    }

    private static List<Object> sample() {
        List<Object> items = new ArrayList<>();
        items.add(new AIToolsFragment.CategoryHeader("代码", "builtin"));
        items.add(tool("创建文件", "create_file", "在设备上创建或覆盖文本文件", "代码"));
        items.add(tool("读取文件", "read_file", "读取设备上的文本文件内容", "代码"));
        items.add(new AIToolsFragment.CategoryHeader("执行", "builtin"));
        items.add(tool("执行脚本", "execute_script", "让主进程执行 Python 脚本", "执行"));
        return items;
    }

    @Test
    public void emptyFilterReturnsEverything() {
        List<Object> all = sample();
        List<Object> filtered = ToolCatalog.filter(all, "");
        assertEquals(all.size(), filtered.size());
        assertSame(all.get(0), filtered.get(0));
    }

    @Test
    public void matchesFunctionName() {
        List<Object> filtered = ToolCatalog.filter(sample(), "read_file");
        assertEquals(2, filtered.size()); // 分组头 + 命中项
        assertTrue(filtered.get(0) instanceof AIToolsFragment.CategoryHeader);
        assertTrue(filtered.get(1) instanceof AIToolItem);
        assertEquals("read_file", ((AIToolItem) filtered.get(1)).functionName);
    }

    @Test
    public void matchesChineseName() {
        List<Object> filtered = ToolCatalog.filter(sample(), "执行");
        // "执行" 命中：分类头「执行」不单独产出，脚本项的 name/desc 命中
        boolean hasScript = filtered.stream()
                .anyMatch(o -> o instanceof AIToolItem
                        && "execute_script".equals(((AIToolItem) o).functionName));
        assertTrue(hasScript);
    }

    @Test
    public void noMatchReturnsEmpty() {
        List<Object> filtered = ToolCatalog.filter(sample(), "不存在的工具名");
        assertTrue(filtered.isEmpty());
    }

    @Test
    public void filterIsCaseInsensitiveForLatin() {
        List<Object> filtered = ToolCatalog.filter(sample(), "CREATE_FILE");
        assertEquals(2, filtered.size());
    }
}
