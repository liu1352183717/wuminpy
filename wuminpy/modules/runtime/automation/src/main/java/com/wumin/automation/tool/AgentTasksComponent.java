package com.wumin.automation.tool;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import com.wumin.wuminpy.components.ComponentManager;

import static com.wumin.automation.tool.AgentShellRuntime.*;
import static com.wumin.automation.tool.AgentTools.ParamException;
import static com.wumin.automation.tool.AgentTools.ok;

/**
 * 组件工具：列出可下载组件、安装、删除。
 *
 * 从 AgentTools 拆出。安装是异步的（复用 AgentShellRuntime 的
 * EXEC / JOBS / Job 跑后台任务），wait_ms>0 时转为同步等待。
 */
final class AgentTasksComponent {

    private AgentTasksComponent() {
    }

    static JSONObject components(Context context) throws Exception {
        JSONArray arr = new JSONArray();
        for (ComponentManager.Component c : ComponentManager.load(context)) {
            JSONObject o = new JSONObject();
            o.put("id", c.id);
            o.put("name", c.name);
            o.put("version", c.version);
            o.put("size", c.size);
            o.put("installed", ComponentManager.isInstalled(context, c));
            arr.put(o);
        }
        JSONObject o = new JSONObject();
        o.put("ok", true);
        o.put("count", arr.length());
        o.put("components", arr);
        return o;
    }

    static JSONObject componentRemove(Context context, String id) throws Exception {
        ComponentManager.Component c = ComponentManager.find(context, id);
        if (c == null) throw new ParamException("未知组件: " + id);
        if (!ComponentManager.isInstalled(context, c)) {
            return ok("not-installed").put("id", id);
        }
        if (!ComponentManager.canRemove(context, c)) {
            throw new IllegalStateException("该组件位于共享目录且没有文件清单，禁止删除");
        }
        ComponentManager.remove(context, c);
        return ok("removed").put("id", id);
    }

    /** 组件安装：默认异步；wait_ms>0 时同步等待（上限 90s）。 */
    static JSONObject componentInstall(Context context, String id, long waitMs) throws Exception {
        ComponentManager.Component c = ComponentManager.find(context, id);
        if (c == null) throw new ParamException("未知组件: " + id);
        if (ComponentManager.isInstalled(context, c)) {
            return ok("already-installed").put("id", id);
        }
        final Job job = new Job(newJobId(), "install:" + id);
        JOBS.put(job.id, job);
        EXEC.execute(() -> {
            try {
                ComponentManager.install(context, c, new ComponentManager.Listener() {
                    @Override
                    public void onProgress(String stage, long done, long total) {
                        job.stage = "running:" + stage + (total > 0 ? " " + (done * 100 / total) + "%" : "");
                    }

                    @Override
                    public void onDone(String message) {
                        job.output.append(message);
                        job.rc = 0;
                        job.stage = "done";
                    }

                    @Override
                    public void onError(String message) {
                        job.output.append(message);
                        job.rc = 1;
                        job.stage = "failed";
                    }
                });
            } catch (Exception e) {
                job.output.append(String.valueOf(e.getMessage()));
                job.rc = 1;
                job.stage = "failed";
            } finally {
                job.endedAt = System.currentTimeMillis();
            }
        });
        long wait = Math.min(90_000, Math.max(0, waitMs));
        if (wait > 0) {
            long deadline = System.currentTimeMillis() + wait;
            while (job.running() && System.currentTimeMillis() < deadline) {
                Thread.sleep(300);
            }
            JSONObject o = jobStatus(job.id, 0);
            o.put("id", id);
            return o;
        }
        JSONObject o = new JSONObject();
        o.put("ok", true);
        o.put("jobId", job.id);
        o.put("id", id);
        o.put("async", true);
        return o;
    }
}
