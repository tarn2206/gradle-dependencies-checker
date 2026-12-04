package com.github.tarn2206.tooling;

import org.junit.Test;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

public class DependencyRefreshStateTest {
    @Test
    public void repeatedEditsWaitForOneSuccessfulSync() {
        var state = new DependencyRefreshState();
        long oldLoad = state.revision();
        state.inputsChanged();
        state.inputsChanged();
        assertNotEquals(oldLoad, state.revision());
        assertTrue(state.isWaitingForSync());
        assertFalse(state.takeAutomaticRefresh(true, false, true));
        state.syncStarted("sync");
        assertTrue(state.syncFinished("sync", true));
        assertTrue(state.takeAutomaticRefresh(true, false, true));
        assertFalse(state.takeAutomaticRefresh(true, false, true));
        assertFalse(state.syncFinished("sync", true));
    }

    @Test
    public void overlappingSyncsWaitForAllAndAnIdleWorker() {
        var state = new DependencyRefreshState();
        state.syncStarted("root");
        state.syncStarted("included");
        assertFalse(state.syncFinished("root", true));
        assertFalse(state.takeAutomaticRefresh(true, false, true));
        assertTrue(state.syncFinished("included", true));
        assertFalse(state.takeAutomaticRefresh(true, true, true));
        assertFalse(state.takeAutomaticRefresh(true, false, false));
        assertTrue(state.takeAutomaticRefresh(true, false, true));
        assertFalse(state.takeAutomaticRefresh(true, false, true));
    }

    @Test
    public void failureOrCancellationRequiresAnotherSuccessfulSync() {
        var state = new DependencyRefreshState();
        state.syncStarted("failed");
        state.syncStarted("successful");
        assertFalse(state.syncFinished("failed", false));
        assertFalse(state.syncFinished("successful", true));
        assertTrue(state.isWaitingForSync());
        assertFalse(state.takeAutomaticRefresh(true, false, true));
        state.syncStarted("retry");
        assertTrue(state.syncFinished("retry", true));
        assertTrue(state.takeAutomaticRefresh(true, false, true));
    }

    @Test
    public void editsDuringSyncOrDebounceRequireANewerSync() {
        var state = new DependencyRefreshState();
        state.syncStarted("old");
        state.inputsChanged();
        assertFalse(state.syncFinished("old", true));
        state.syncStarted("new");
        assertTrue(state.syncFinished("new", true));
        state.inputsChanged();
        assertFalse(state.takeAutomaticRefresh(true, false, true));
        assertTrue(state.isWaitingForSync());
    }

    @Test
    public void manualRefreshConsumesQueuedAutomaticWorkButDoesNotPretendToSyncEdits() {
        var state = new DependencyRefreshState();
        state.inputsChanged();
        state.manualRefresh();
        assertTrue(state.isWaitingForSync());
        assertFalse(state.takeAutomaticRefresh(true, false, true));
        state.syncStarted("sync");
        state.syncFinished("sync", true);
        state.manualRefresh();
        assertFalse(state.takeAutomaticRefresh(true, false, true));
    }

    @Test
    public void disablingAutoRefreshDropsQueuedWork() {
        var state = new DependencyRefreshState();
        state.syncStarted("sync");
        state.syncFinished("sync", true);
        assertFalse(state.takeAutomaticRefresh(false, false, true));
        assertFalse(state.hasAutomaticRefresh());
        assertFalse(state.takeAutomaticRefresh(true, false, true));
    }

    @Test
    public void observesSyncAlreadyRunningWhenTheServiceWasCreated() {
        var state = new DependencyRefreshState();
        assertTrue(state.syncFinished("already-running", true));
        assertTrue(state.takeAutomaticRefresh(true, false, true));
    }

    @Test
    public void initialLoadResumesAfterSyncWithAutoRefreshDisabled() {
        var state = new DependencyRefreshState();
        assertTrue(state.syncFinished("already-running", true));
        assertFalse(state.takeAutomaticRefresh(false, true, true, true));
        assertTrue(state.hasAutomaticRefresh());
        assertFalse(state.takeAutomaticRefresh(false, true, false, false));
        assertTrue(state.takeAutomaticRefresh(false, true, false, true));
        assertFalse(state.takeAutomaticRefresh(false, true, false, true));

        state.syncStarted("next");
        assertTrue(state.syncFinished("next", true));
        assertFalse(state.takeAutomaticRefresh(false, false, false, true));
        assertFalse(state.hasAutomaticRefresh());
    }

    @Test
    public void initialLoadWaitsForSuccessfulSyncWithAutoRefreshDisabled() {
        var state = new DependencyRefreshState();
        state.syncStarted("failed");
        assertFalse(state.syncFinished("failed", false));
        assertFalse(state.takeAutomaticRefresh(false, true, false, true));
        state.syncStarted("retry");
        assertTrue(state.syncFinished("retry", true));
        assertTrue(state.takeAutomaticRefresh(false, true, false, true));
    }
}
