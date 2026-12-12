package com.wumin.core.ai;

public class ChatEvent {

    public enum Type {
        RESULT,
        STATUS,
        RUN_SCRIPT,
        CHUNK,
        IMAGE,
        CODE,
        ERROR,
        INTERRUPT,
        TOOL_CONFIRM,
        PLAN,
        TODO,
        CHOICE,
        TOOL_HISTORY
    }

    public final Type type;
    public final String taskId;
    public final String text;
    public final String toolsUsed;
    public final String extra;

    private ChatEvent(Type type, String taskId, String text, String toolsUsed, String extra) {
        this.type = type;
        this.taskId = taskId;
        this.text = text;
        this.toolsUsed = toolsUsed;
        this.extra = extra;
    }

    public static ChatEvent result(String taskId, String text, String toolsUsed) {
        return new ChatEvent(Type.RESULT, taskId, text, toolsUsed, null);
    }

    public static ChatEvent status(String taskId, String statusText) {
        return new ChatEvent(Type.STATUS, taskId, statusText, null, null);
    }

    public static ChatEvent status(String taskId, String statusText, String extraJson) {
        return new ChatEvent(Type.STATUS, taskId, statusText, null, extraJson);
    }

    public static ChatEvent runScript(String filePath) {
        return new ChatEvent(Type.RUN_SCRIPT, null, filePath, null, null);
    }

    public static ChatEvent chunk(String taskId, String chunk) {
        return new ChatEvent(Type.CHUNK, taskId, chunk, null, null);
    }

    public static ChatEvent image(String taskId, String description, String extraJson) {
        return new ChatEvent(Type.IMAGE, taskId, description, null, extraJson);
    }

    public static ChatEvent code(String taskId, String codeContent, String extraJson) {
        return new ChatEvent(Type.CODE, taskId, codeContent, null, extraJson);
    }

    public static ChatEvent error(String taskId, String errorMessage, String extraJson) {
        return new ChatEvent(Type.ERROR, taskId, errorMessage, null, extraJson);
    }

    public static ChatEvent interrupt(String taskId) {
        return new ChatEvent(Type.INTERRUPT, taskId, null, null, null);
    }

    public static ChatEvent toolConfirm(String taskId, String toolInfo, String extraJson) {
        return new ChatEvent(Type.TOOL_CONFIRM, taskId, toolInfo, null, extraJson);
    }

    public static ChatEvent plan(String taskId, String planText, String extraJson) {
        return new ChatEvent(Type.PLAN, taskId, planText, null, extraJson);
    }

    public static ChatEvent todo(String taskId, String todoText, String extraJson) {
        return new ChatEvent(Type.TODO, taskId, todoText, null, extraJson);
    }

    public static ChatEvent choice(String taskId, String choiceText, String extraJson) {
        return new ChatEvent(Type.CHOICE, taskId, choiceText, null, extraJson);
    }

    public static ChatEvent toolHistory(String taskId, String extraJson) {
        return new ChatEvent(Type.TOOL_HISTORY, taskId, null, null, extraJson);
    }
}
