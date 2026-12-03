package com.github.tarn2206.editor;

import java.util.List;

import com.github.tarn2206.AppSettings;
import com.github.tarn2206.tooling.Dependency;
import com.github.tarn2206.tooling.DependencyRefreshState;
import com.github.tarn2206.tooling.GradleDependencyCache;
import com.intellij.openapi.application.PathManager;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.externalSystem.model.task.ExternalSystemTaskId;
import com.intellij.openapi.externalSystem.model.task.ExternalSystemTaskType;
import com.intellij.openapi.externalSystem.service.remote.ExternalSystemProgressNotificationManagerImpl;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.util.ui.UIUtil;
import org.jetbrains.plugins.gradle.util.GradleConstants;

public class DependencySyncRefreshTest extends BasePlatformTestCase {
    private int successfulSyncs;

    public void testSavingBuildFileDoesNotRequestRefreshOrInvalidateResults() {
        var file = myFixture.addFileToProject("build.gradle", "dependencies { implementation 'example:library:1.0' }");
        var document = PsiDocumentManager.getInstance(getProject()).getDocument(file);
        assertNotNull(document);
        var state = getProject().getService(DependencyRefreshState.class);
        long revision = state.revision();
        WriteCommandAction.runWriteCommandAction(getProject(),
                                                 () -> document.setText("dependencies { implementation 'example:library:2.0' }"));
        FileDocumentManager.getInstance().saveDocument(document);
        UIUtil.dispatchAllInvocationEvents();
        assertEquals(revision, state.revision());
        assertEquals(0, successfulSyncs);
    }

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        VfsRootAccess.allowRootAccess(getTestRootDisposable(), PathManager.getPluginsPath());
        var settings = AppSettings.getInstance();
        boolean previous = settings.isAutoRefresh();
        settings.setAutoRefresh(true);
        Disposer.register(getTestRootDisposable(), () -> settings.setAutoRefresh(previous));
        GradleDependencyCache.getInstance(getProject());
        getProject().getMessageBus().connect(getTestRootDisposable())
                    .subscribe(GradleDependencyCache.SYNC_COMPLETED, () -> successfulSyncs++);
    }

    public void testEditsClearHighlightsButOnlySuccessfulSyncEnablesOneRefresh() {
        var dependency = new Dependency("example", "library", "1.0");
        dependency.setLatestVersion("2.0");
        var highlights = getProject().getService(DependencyUpdateHighlights.class);
        highlights.publish(getProject(), List.of(dependency));
        assertFalse(highlights.getUpdates().isEmpty());
        DependencyUpdateRefresh.refresh(getProject());
        DependencyUpdateRefresh.refresh(getProject());
        var state = getProject().getService(DependencyRefreshState.class);
        assertTrue(highlights.getUpdates().isEmpty());
        assertTrue(state.isWaitingForSync());
        assertEquals(0, successfulSyncs);
        assertFalse(state.takeAutomaticRefresh(true, false, true));
        var id = syncId();
        var events = ExternalSystemProgressNotificationManagerImpl.getInstanceImpl();
        events.onStart("build", id);
        events.onSuccess("build", id);
        assertEquals(1, successfulSyncs);
        assertTrue(state.takeAutomaticRefresh(true, false, true));
        assertFalse(state.takeAutomaticRefresh(true, false, true));
    }

    public void testFailedAndCancelledSyncsDoNotReleasePendingEdits() {
        DependencyUpdateRefresh.refresh(getProject());
        var events = ExternalSystemProgressNotificationManagerImpl.getInstanceImpl();
        var failed = syncId();
        events.onStart("build", failed);
        events.onFailure("build", failed, new IllegalStateException("test failure"));
        var cancelled = syncId();
        events.onStart("build", cancelled);
        events.onCancel("build", cancelled);
        assertEquals(0, successfulSyncs);
        var state = getProject().getService(DependencyRefreshState.class);
        assertTrue(state.isWaitingForSync());
        assertFalse(state.takeAutomaticRefresh(true, false, true));
        var retry = syncId();
        events.onStart("build", retry);
        events.onSuccess("build", retry);
        assertEquals(1, successfulSyncs);
    }

    private ExternalSystemTaskId syncId() {
        return ExternalSystemTaskId.create(GradleConstants.SYSTEM_ID, ExternalSystemTaskType.RESOLVE_PROJECT, getProject());
    }
}
