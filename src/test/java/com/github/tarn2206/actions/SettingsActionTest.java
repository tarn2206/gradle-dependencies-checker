package com.github.tarn2206.actions;

import java.util.List;

import com.github.tarn2206.AppSettings;
import com.github.tarn2206.editor.DependencyUpdateHighlights;
import com.github.tarn2206.editor.DependencyUpdateRefresh;
import com.github.tarn2206.tooling.Dependency;
import com.github.tarn2206.tooling.DependencyRefreshState;
import com.intellij.openapi.util.Disposer;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;

public class SettingsActionTest extends BasePlatformTestCase {
    public void testEnablingAutoRefreshPreservesLoadedResultsWithoutWaitingForSync() {
        var settings = AppSettings.getInstance();
        boolean previous = settings.isAutoRefresh();
        Disposer.register(getTestRootDisposable(), () -> settings.setAutoRefresh(previous));
        settings.setAutoRefresh(false);
        var state = getProject().getService(DependencyRefreshState.class);
        long revision = state.revision();
        var dependency = new Dependency("example", "library", "1.0");
        dependency.setLatestVersion("2.0");
        var highlights = getProject().getService(DependencyUpdateHighlights.class);
        highlights.publish(getProject(), List.of(dependency));
        getProject().getMessageBus().connect(getTestRootDisposable())
                    .subscribe(DependencyUpdateRefresh.INVALIDATED, () -> fail("Settings must not invalidate loaded results"));

        settings.setAutoRefresh(true);
        SettingsAction.applySavedSettings(getProject());

        assertEquals(revision, state.revision());
        assertFalse(state.isWaitingForSync());
        assertFalse(state.hasAutomaticRefresh());
        assertFalse(highlights.getUpdates().isEmpty());
        state.syncStarted("next-sync");
        assertTrue(state.syncFinished("next-sync", true));
        assertTrue(state.takeAutomaticRefresh(settings.isAutoRefresh(), false, true));
    }
}
