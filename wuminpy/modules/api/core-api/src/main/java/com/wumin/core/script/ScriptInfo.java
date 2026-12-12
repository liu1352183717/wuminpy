package com.wumin.core.script;

public class ScriptInfo {
    public enum State { RUNNING, STOPPING, FINISHED }

    public final String id;
    public final String filePath;
    public final String displayName;
    public final boolean isUI;
    public final long startTimeMs;
    public volatile State state;

    public ScriptInfo(String id, String filePath, boolean isUI) {
        this.id = id;
        this.filePath = filePath;
        this.displayName = filePath.substring(filePath.lastIndexOf('/') + 1);
        this.isUI = isUI;
        this.startTimeMs = System.currentTimeMillis();
        this.state = State.RUNNING;
    }

    public long elapsedSeconds() {
        return (System.currentTimeMillis() - startTimeMs) / 1000;
    }

    @Override
    public String toString() {
        return displayName + " [" + state + "]";
    }
}
