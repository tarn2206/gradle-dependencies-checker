package com.github.tarn2206.tooling;

import java.util.HashMap;
import java.util.Map;

import com.intellij.openapi.components.Service;

/**
 * Coordinates source invalidation, overlapping syncs, and one automatic refresh.
 */
@Service(Service.Level.PROJECT)
public final class DependencyRefreshState {
    private final Map<String, Long> syncs = new HashMap<>();
    private long revision;
    private long inputRevision;
    private boolean waitingForSync;
    private boolean failedBatch;
    private boolean automaticRefresh;

    public synchronized void inputsChanged() {
        inputRevision++;
        revision++;
        waitingForSync = true;
        automaticRefresh = false;
    }

    public synchronized void syncStarted(String id) {
        if (syncs.isEmpty()) failedBatch = false;
        syncs.put(id, inputRevision);
        revision++;
        waitingForSync = true;
        automaticRefresh = false;
    }

    public synchronized boolean syncFinished(String id, boolean success) {
        var started = syncs.remove(id);
        // A tool window may first be opened while a sync is already running.
        if (started == null && revision != 0) return false;
        if (started == null) started = inputRevision;
        revision++;
        failedBatch |= !success || started != inputRevision;
        if (!syncs.isEmpty()) return false;
        waitingForSync = failedBatch;
        automaticRefresh = !failedBatch;
        return automaticRefresh;
    }

    public synchronized boolean takeAutomaticRefresh(boolean enabled, boolean syncing, boolean idle) {
        return takeAutomaticRefresh(enabled, false, syncing, idle);
    }

    public synchronized boolean takeAutomaticRefresh(boolean enabled, boolean initialLoadPending, boolean syncing, boolean idle) {
        // Opening the view requests its first load independently of subsequent auto refreshes.
        if (!enabled && !initialLoadPending) automaticRefresh = false;
        if (!automaticRefresh || waitingForSync || syncing || !idle) return false;
        automaticRefresh = false;
        return true;
    }

    public synchronized void manualRefresh() {
        automaticRefresh = false;
        revision++;
    }

    public synchronized boolean hasAutomaticRefresh() {
        return automaticRefresh;
    }

    public synchronized boolean isWaitingForSync() {
        return waitingForSync;
    }

    public synchronized long revision() {
        return revision;
    }
}
