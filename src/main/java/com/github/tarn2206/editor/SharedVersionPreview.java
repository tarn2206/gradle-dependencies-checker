package com.github.tarn2206.editor;

import java.awt.BorderLayout;
import java.util.LinkedHashSet;
import java.util.List;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;

import com.github.tarn2206.AppSettings;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ProjectFileIndex;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.ui.Messages;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import com.intellij.psi.util.PsiModificationTracker;
import com.intellij.util.concurrency.AppExecutorUtil;

/**
 * Resolves shared consumers only after choosing a version declaration, outside the UI thread.
 */
final class SharedVersionPreview {
    private static final Object PREVIEW_TASK = new Object();

    private SharedVersionPreview() { }

    private record Preview(List<String> consumers, long modification) { }

    static void show(Project project, DependencyTreeVersionChange.Choice choice) {
        if (!AppSettings.getInstance().isPreviewImpact()) {
            choice.fix().apply(project);
            return;
        }
        ReadAction.nonBlocking(() -> createPreview(project, choice.target()))
                  .withDocumentsCommitted(project)
                  .expireWith(project.getService(DependencyDeclarationNavigation.class))
                  .coalesceBy(project.getService(DependencyDeclarationNavigation.class), PREVIEW_TASK)
                  .finishOnUiThread(ModalityState.defaultModalityState(), preview -> applyPreview(project, choice, preview))
                  .submit(AppExecutorUtil.getAppExecutorService());
    }

    private static Preview createPreview(Project project, ChangeDependencyVersionFix.Target target) {
        var files = new LinkedHashSet<PsiFile>();
        files.add(target.file());
        ProjectFileIndex.getInstance(project).iterateContent(file -> {
            ProgressManager.checkCanceled();
            if (!file.isDirectory() && (file.getName().endsWith(".gradle") || file.getName().endsWith(".gradle.kts"))) {
                var psi = PsiManager.getInstance(project).findFile(file);
                if (psi != null) files.add(psi);
            }
            return true;
        });
        return new Preview(consumers(List.copyOf(files), target), PsiModificationTracker.getInstance(project).getModificationCount());
    }

    private static void applyPreview(Project project, DependencyTreeVersionChange.Choice choice, Preview preview) {
        if (project.isDisposed()) return;
        if (!isCurrent(project, preview.modification())) return;
        if (preview.consumers().size() > 1 && !new Confirmation(project, choice, preview.consumers()).showAndGet()) return;
        if (isCurrent(project, preview.modification())) {
            choice.fix().apply(project);
        } else {
            Messages.showInfoMessage(project, "Build sources changed. Run Change Version again to review the current impact.",
                                     "Version Preview out of Date");
        }
    }

    static boolean isCurrent(Project project, long modification) {
        return !project.isDisposed() && !PsiDocumentManager.getInstance(project).hasUncommitedDocuments()
               && modification == PsiModificationTracker.getInstance(project).getModificationCount();
    }

    static List<String> consumers(List<PsiFile> files, ChangeDependencyVersionFix.Target target) {
        var inspection = new DependencyUpdateInspection();
        var result = new LinkedHashSet<String>();
        for (var file : files) {
            ProgressManager.checkCanceled();
            result.addAll(inspection.versionConsumers(file, target));
        }
        return result.stream().sorted().toList();
    }

    private static final class Confirmation extends DialogWrapper {
        private final DependencyTreeVersionChange.Choice choice;
        private final List<String> consumers;

        Confirmation(Project project, DependencyTreeVersionChange.Choice choice, List<String> consumers) {
            super(project);
            this.choice = choice;
            this.consumers = consumers;
            setTitle("Change Shared Version");
            setOKButtonText("Change Version");
            init();
        }

        @Override
        protected JComponent createCenterPanel() {
            var panel = new JPanel(new BorderLayout(0, 8));
            panel.add(new JLabel("Changing " + choice.target().expected() + " to " + choice.target().replacement()
                                 + " affects these declarations:"), BorderLayout.NORTH);
            var text = new JTextArea(
                    choice.label() + "\n\n" + String.join("\n", consumers), Math.min(15, consumers.size() + 3), 70);
            text.setEditable(false);
            text.setCaretPosition(0);
            panel.add(new JScrollPane(text), BorderLayout.CENTER);
            panel.add(new JLabel("Statically resolved library/plugin references; computed references may also be affected."), BorderLayout.SOUTH);
            return panel;
        }
    }
}
