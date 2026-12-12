package com.wumin.codeeditor.log;

import android.app.Application;

import androidx.annotation.NonNull;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.LiveData;

import com.wumin.logger.LogEntry;
import com.wumin.logger.LogManager;

import java.util.List;

public class LogViewModel extends AndroidViewModel {
    private final LogManager logManager = LogManager.getInstance();

    public LogViewModel(@NonNull Application application) {
        super(application);
    }

    public LiveData<List<LogEntry>> getLogs() {
        return logManager.getLiveLogs();
    }

    public LiveData<List<LogEntry>> getScriptLogs() {
        return logManager.getLiveScriptLogs();
    }

    public LiveData<List<LogEntry>> getAILogs() {
        return logManager.getLiveAILogs();
    }

    public LiveData<List<LogEntry>> getPluginLogs() {
        return logManager.getLivePluginLogs();
    }

    public LiveData<List<LogEntry>> getSystemLogs() {
        return logManager.getLiveSystemLogs();
    }

    public void clear() {
        logManager.clearAll();
    }
}
