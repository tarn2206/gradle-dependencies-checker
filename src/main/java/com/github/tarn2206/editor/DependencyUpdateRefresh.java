package com.github.tarn2206.editor;

import java.util.List;

import com.github.tarn2206.AppSettings;
import com.github.tarn2206.tooling.DependencyRefreshState;
import com.github.tarn2206.tooling.GradleDependencyCache;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.command.undo.BasicUndoableAction;
import com.intellij.openapi.command.undo.UndoManager;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.util.messages.Topic;

/**
 * Saves version edits and invalidates results until Gradle sync succeeds.
 */
public final class DependencyUpdateRefresh {
    public static final Topic<Runnable> INVALIDATED = Topic.create("Dependency inputs invalidated", Runnable.class);

    private DependencyUpdateRefresh() { }

    static void registerUndoRefresh(Project project, List<Document> documents) {
        var affected = documents.stream().distinct().toList();
        if (affected.isEmpty()) return;
        UndoManager.getInstance(project)
                   .undoableActionPerformed(new BasicUndoableAction(affected.toArray(Document[]::new)) {
                       @Override
                       public void undo() {
                           scheduleRefresh();
                       }

                       @Override
                       public void redo() {
                           scheduleRefresh();
                       }

                       private void scheduleRefresh() {
                           // Undo visits this action before the document edits; redo visits it after.
                           // Defer both until the entire operation has restored all affected files.
                           ApplicationManager.getApplication().invokeLater(() -> {
                               if (project.isDisposed()) return;
                               PsiDocumentManager.getInstance(project).commitAllDocuments();
                               afterEdit(project, affected);
                           }, project.getDisposed());
                       }
                   });
    }

    static void afterEdit(Project project, List<Document> documents) {
        if (project.isDisposed() || documents.isEmpty()) return;
        // Mark this edit before saving can start an IDE auto-sync.
        refresh(project);
        // The Gradle loader reads files from disk, not the editor's document buffers.
        var fileManager = FileDocumentManager.getInstance();
        for (var document : documents.stream().distinct().toList()) {
            fileManager.saveDocument(document);
        }
    }

    public static void refresh(Project project) {
        if (project.isDisposed() || !AppSettings.getInstance().isAutoRefresh()) return;
        // Install the sync listener, but do not invalidate a cache load in progress:
        // get() would otherwise start another Gradle invocation before the IDE sync.
        GradleDependencyCache.getInstance(project);
        project.getService(DependencyRefreshState.class).inputsChanged();
        project.getService(DependencyUpdateHighlights.class).publish(project, List.of());
        project.getMessageBus().syncPublisher(INVALIDATED).run();
    }
}
