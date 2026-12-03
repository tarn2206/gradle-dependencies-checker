package com.github.tarn2206.editor;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import com.intellij.codeInsight.FileModificationService;
import com.intellij.codeInspection.LocalQuickFix;
import com.intellij.codeInspection.ProblemDescriptor;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiFile;
import com.intellij.psi.SmartPointerManager;
import com.intellij.psi.SmartPsiFileRange;
import org.jetbrains.annotations.NotNull;

final class ChangeDependencyVersionFix implements LocalQuickFix {
    record Target(PsiFile file, TextRange range, String expected, String replacement) { }

    private record Replacement(SmartPsiFileRange pointer, String expected, String replacement) { }

    private record Change(Document document, int start, int end, String replacement) { }

    static final String UPDATE_ALL = "Update all dependencies in file";
    private final String name;
    private final List<Replacement> replacements;

    ChangeDependencyVersionFix(String version, List<Target> targets) {
        this(version, targets, false);
    }

    private ChangeDependencyVersionFix(String version, List<Target> targets, boolean bulk) {
        this.name = bulk ? UPDATE_ALL : "Change to " + version;
        replacements = targets.stream().distinct().map(target -> new Replacement(
                SmartPointerManager.getInstance(target.file().getProject())
                                   .createSmartPsiFileRangePointer(target.file(), target.range()),
                target.expected(), target.replacement())).toList();
    }

    static ChangeDependencyVersionFix updateAll(List<Target> targets) {
        var unique = targets.stream().distinct().toList();
        if (unique.size() < 2) return null;
        for (int i = 0; i < unique.size(); i++) {
            for (int j = i + 1; j < unique.size(); j++) {
                var first = unique.get(i);
                var second = unique.get(j);
                // A shared variable cannot be updated to two different versions at once.
                if (first.file().equals(second.file()) && first.range().intersects(second.range())) return null;
            }
        }
        return new ChangeDependencyVersionFix(null, unique, true);
    }

    @Override
    public @NotNull String getName() {
        return name;
    }

    @Override
    public @NotNull String getFamilyName() {
        return "Update dependency version";
    }

    @Override
    public boolean startInWriteAction() {
        return false;
    }

    @Override
    public void applyFix(@NotNull Project project, @NotNull ProblemDescriptor descriptor) {
        apply(project);
    }

    void apply(Project project) {
        if (project.isDisposed()) return;
        var files = new ArrayList<PsiFile>();
        for (var replacement : replacements) {
            var file = replacement.pointer().getContainingFile();
            if (file == null || !file.isValid()) return;
            files.add(file);
        }
        if (!FileModificationService.getInstance().preparePsiElementsForWrite(files)) return;
        var changedDocuments = new ArrayList<Document>();
        WriteCommandAction.runWriteCommandAction(project, getName(), null,
                                                 () -> updates(project, changedDocuments),
                                                 files.toArray(PsiFile[]::new));
        DependencyUpdateRefresh.afterEdit(project, changedDocuments);
    }

    private void updates(Project project, List<Document> changedDocuments) {
        var manager = PsiDocumentManager.getInstance(project);
        var changes = new ArrayList<Change>();
        // Validate every target before changing any text. Old tooltip actions must not
        // overwrite a version the user has edited since the inspection ran.
        for (var replacement : replacements) {
            var file = replacement.pointer().getContainingFile();
            var range = replacement.pointer().getRange();
            var document = file == null ? null : manager.getDocument(file);
            if (range == null || document == null || range.getEndOffset() > document.getTextLength()) return;
            var textRange = new TextRange(range.getStartOffset(), range.getEndOffset());
            if (!document.getText(textRange).equals(replacement.expected())) return;
            changes.add(new Change(document, range.getStartOffset(), range.getEndOffset(), replacement.replacement()));
        }
        changes.sort(Comparator.comparingInt(Change::start).reversed());
        for (var change : changes) {
            change.document().replaceString(change.start(), change.end(), change.replacement());
        }
        manager.commitAllDocuments();
        changes.forEach(change -> changedDocuments.add(change.document()));
        DependencyUpdateRefresh.registerUndoRefresh(project, changedDocuments);
    }
}
