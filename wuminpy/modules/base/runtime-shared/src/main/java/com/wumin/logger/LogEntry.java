package com.wumin.logger;

import android.os.Parcel;
import android.os.Parcelable;
import androidx.annotation.NonNull;

public class LogEntry implements Parcelable {
    private final long timestamp;
    private final String tag;
    private final String text;
    private final boolean isError;
    private final LogSource source;
    private final String crashStack;
    private final String processName;

    public LogEntry(long timestamp, String tag, String text, boolean isError,
                    LogSource source, String crashStack, String processName) {
        this.timestamp = timestamp;
        this.tag = tag != null ? tag : "";
        this.text = text != null ? text : "";
        this.isError = isError;
        this.source = source != null ? source : LogSource.SYSTEM;
        this.crashStack = crashStack;
        this.processName = processName != null ? processName : "";
    }

    public LogEntry(long timestamp, String tag, String text, boolean isError) {
        this(timestamp, tag, text, isError, LogSource.SYSTEM, null, "");
    }

    public LogEntry(long timestamp, String tag, String text, boolean isError, LogSource source) {
        this(timestamp, tag, text, isError, source, null, "");
    }

    protected LogEntry(Parcel in) {
        timestamp = in.readLong();
        tag = in.readString();
        text = in.readString();
        isError = in.readByte() != 0;
        String srcName = in.readString();
        source = srcName != null ? LogSource.fromString(srcName) : LogSource.SYSTEM;
        crashStack = in.readString();
        processName = in.readString();
    }

    public static final Creator<LogEntry> CREATOR = new Creator<LogEntry>() {
        @Override
        public LogEntry createFromParcel(Parcel in) { return new LogEntry(in); }
        @Override
        public LogEntry[] newArray(int size) { return new LogEntry[size]; }
    };

    @Override
    public int describeContents() { return 0; }

    @Override
    public void writeToParcel(Parcel dest, int flags) {
        dest.writeLong(timestamp);
        dest.writeString(tag);
        dest.writeString(text);
        dest.writeByte((byte) (isError ? 1 : 0));
        dest.writeString(source.name());
        dest.writeString(crashStack);
        dest.writeString(processName);
    }

    private static final String PIPE_MARKER = "\u0001";

    public String toFileLine() {
        String safeText = escapeField(text);
        String safeStack = (crashStack != null) ? escapeField(crashStack) : "";
        String safeTag = tag.replace("|", PIPE_MARKER);
        String safeProc = processName.replace("|", PIPE_MARKER);
        return timestamp + "|" + (isError ? "ERROR" : "INFO") + "|"
                + source.name() + "|" + safeTag + "|" + safeProc + "|"
                + safeText + "|" + safeStack;
    }

    public static LogEntry fromFileLine(String line) {
        try {
            String[] parts = line.split("\\|", 7);
            if (parts.length >= 6) {
                LogSource src = LogSource.fromString(parts[2]);
                String text = unescapeField(parts[5]);
                String stack = (parts.length > 6 && !parts[6].isEmpty())
                        ? unescapeField(parts[6]) : null;
                String tag = parts[3].replace(PIPE_MARKER, "|");
                String proc = parts[4].replace(PIPE_MARKER, "|");
                return new LogEntry(Long.parseLong(parts[0]), tag, text,
                        "ERROR".equals(parts[1]), src, stack, proc);
            }
            if (parts.length == 4) {
                return new LogEntry(Long.parseLong(parts[0]), parts[2],
                        parts[3].replace("\\n", "\n"),
                        "ERROR".equals(parts[1]));
            }
        } catch (Exception ignored) {}
        return null;
    }

    private static String escapeField(String s) {
        return s.replace("\\", "\\\\")
                .replace("\n", "\\n")
                .replace("\r", "\\r")
                .replace("|", "\u0001");
    }

    private static String unescapeField(String s) {
        return s.replace("\\n", "\n")
                .replace("\\r", "\r")
                .replace("\\\\", "\\")
                .replace("\u0001", "|");
    }

    public String getText() { return text; }
    public boolean isError() { return isError; }
    public long getTimestamp() { return timestamp; }
    public String getTag() { return tag; }
    public LogSource getSource() { return source; }
    public String getCrashStack() { return crashStack; }
    public String getProcessName() { return processName; }
    public boolean isCrash() { return source == LogSource.CRASH || crashStack != null; }
}
