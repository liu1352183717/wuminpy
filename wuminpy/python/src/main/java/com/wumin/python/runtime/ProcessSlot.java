package com.wumin.python.runtime;

import com.wumin.plugin.sdk.IPluginHost;

import android.content.ServiceConnection;
import android.os.IBinder;

/**
 * 进程池中的一个槽位（对应一个独立脚本进程 :script_1 .. :script_6）。
 *
 * <p>最后两个字段（generation / taskId）是「归属令牌」：槽位每次分配和释放都会
 * 递增 generation，所有异步回调（ServiceConnection、binder 死亡、看门狗、
 * 结束广播）都带上触发时的 generation，只有对得上当前槽位才允许改动状态，
 * 从而杜绝「旧进程的延迟回调把新任务的槽位释放掉」。</p>
 */
public final class ProcessSlot {
    public enum State { IDLE, STARTING, RUNNING, STOPPING }

    public final int index;
    /** 进程名，例如 ":script_1"。 */
    public final String name;
    /** 用来 startService/bindService 的 Service 类。 */
    public final Class<?> serviceClass;
    /** 保留槽：只给 MCP 常驻会话用（inline python session）。 */
    public final boolean session;

    public State state = State.IDLE;
    public long generation = 0L;
    public String taskId;
    public String filePath;
    public boolean debug;
    public IPluginHost host;
    public ServiceConnection connection;
    public IBinder.DeathRecipient deathRecipient;
    public long startedAtMs;
    public long stoppedAtMs;

    public ProcessSlot(int index, String name, Class<?> serviceClass, boolean session) {
        this.index = index;
        this.name = name;
        this.serviceClass = serviceClass;
        this.session = session;
    }

    public boolean isIdle() {
        return state == State.IDLE;
    }

    public boolean isBusy() {
        return state != State.IDLE;
    }

    /** 清空归属信息（不重置 generation：由调用方负责递增）。 */
    public void clear() {
        state = State.IDLE;
        taskId = null;
        filePath = null;
        debug = false;
        host = null;
        connection = null;
        deathRecipient = null;
        startedAtMs = 0L;
        stoppedAtMs = 0L;
    }
}
