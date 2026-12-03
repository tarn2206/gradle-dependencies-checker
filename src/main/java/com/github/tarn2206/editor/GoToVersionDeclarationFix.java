package com.github.tarn2206.editor;

import com.intellij.codeInspection.LocalQuickFix;
import com.intellij.codeInspection.ProblemDescriptor;
import com.intellij.openapi.editor.ScrollType;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.fileEditor.OpenFileDescriptor;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.SmartPointerManager;
import com.intellij.psi.SmartPsiFileRange;
import lombok.Getter;
import org.jetbrains.annotations.NotNull;

final class GoToVersionDeclarationFix implements LocalQuickFix {
    static final String FAMILY_NAME = "Go to version declaration";
    private final SmartPsiFileRange pointer;
    @Getter
    private final String name;

    GoToVersionDeclarationFix(ChangeDependencyVersionFix.Target target, boolean multiple) {
        pointer = SmartPointerManager.getInstance(target.file().getProject())
                                     .createSmartPsiFileRangePointer(target.file(), target.range());
        var location = target.file().getName();
        var document = PsiDocumentManager.getInstance(target.file().getProject()).getDocument(target.file());
        if (document != null)
            location += ":" + (document.getLineNumber(target.range().getStartOffset()) + 1);
        name = multiple ? FAMILY_NAME + " (" + location + ")" : FAMILY_NAME;
    }

    @Override
    public @NotNull String getFamilyName() {
        return FAMILY_NAME;
    }

    @Override
    public boolean startInWriteAction() {
        return false;
    }

    @Override
    public void applyFix(@NotNull Project project, @NotNull ProblemDescriptor problem) {
        var file = pointer.getContainingFile();
        var range = pointer.getRange();
        if (file == null || !file.isValid() || range == null || file.getVirtualFile() == null) return;

        var descriptor = new OpenFileDescriptor(project, file.getVirtualFile(), range.getStartOffset());
        var editor = FileEditorManager.getInstance(project).openTextEditor(descriptor, true);
        if (editor == null || range.getEndOffset() > editor.getDocument().getTextLength()) return;

        editor.getCaretModel().moveToOffset(range.getStartOffset());
        editor.getSelectionModel().setSelection(range.getStartOffset(), range.getEndOffset());
        editor.getScrollingModel().scrollToCaret(ScrollType.MAKE_VISIBLE);
    }
}
