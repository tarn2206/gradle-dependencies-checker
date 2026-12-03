package com.github.tarn2206.editor;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import javax.swing.JComponent;

import com.github.tarn2206.tooling.Dependency;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.editor.ScrollType;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.fileEditor.OpenFileDescriptor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.popup.JBPopupFactory;
import com.intellij.openapi.util.TextRange;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import com.intellij.psi.SmartPointerManager;
import com.intellij.psi.SmartPsiFileRange;
import com.intellij.ui.SimpleListCellRenderer;
import com.intellij.util.concurrency.AppExecutorUtil;

/**
 * Resolves tree selections from current source without running Gradle or checking for updates.
 */
@Service(Service.Level.PROJECT)
public final class DependencyDeclarationNavigation implements Disposable {
    private static final Pattern PLUGIN = Pattern.compile(
            "\\b(?:id|kotlin)\\s*+(?:\\(\\s*+)?(['\"])([^'\"\\r\\n]++)\\1\\s*+\\)?"
            + "(?:\\s*+version\\s*+(?:\\(\\s*+)?(['\"])([^'\"\\r\\n]*+)\\3)?");

    private DependencyDeclarationNavigation() { }

    public static void checkAvailability(Project project, List<File> buildFiles, Dependency dependency,
                                         Object owner, Consumer<Boolean> callback) {
        if (project.isDisposed()) return;
        ReadAction.nonBlocking(() -> !findDeclarations(project, buildFiles, dependency).isEmpty())
                  .withDocumentsCommitted(project)
                  .expireWith(project.getService(DependencyDeclarationNavigation.class))
                  .coalesceBy(owner, "availability")
                  .finishOnUiThread(ModalityState.any(), callback)
                  .submit(AppExecutorUtil.getAppExecutorService());
    }

    public static void navigate(Project project, List<File> buildFiles, Dependency dependency, JComponent component) {
        if (project.isDisposed()) return;
        ReadAction.nonBlocking(() -> findDeclarations(project, buildFiles, dependency))
                  .withDocumentsCommitted(project)
                  .expireWith(project.getService(DependencyDeclarationNavigation.class))
                  .coalesceBy(component)
                  .finishOnUiThread(ModalityState.defaultModalityState(), targets -> showTargets(project, component, targets))
                  .submit(AppExecutorUtil.getAppExecutorService());
    }

    @Override
    public void dispose() {
        // Pending navigation tasks are cancelled through expireWith when this service is disposed.
    }

    static List<Target> findDeclarations(Project project, List<File> buildFiles, Dependency dependency) {
        return findDeclarations(sourceFiles(project, buildFiles, dependency), dependency);
    }

    static List<PsiFile> sourceFiles(Project project, List<File> buildFiles, Dependency dependency) {
        var files = new ArrayList<PsiFile>();
        for (var buildFile : buildFiles) {
            var virtualFile = LocalFileSystem.getInstance().findFileByIoFile(buildFile);
            if (virtualFile != null) {
                var file = PsiManager.getInstance(project).findFile(virtualFile);
                if (file != null) {
                    files.add(file);
                    if (dependency.getPluginId() != null) addSettingsFiles(files, file);
                }
            }
        }
        return files.stream().distinct().toList();
    }

    static List<ChangeDependencyVersionFix.Target> pluginVersionTargets(PsiFile file, Dependency dependency, String latest) {
        var text = DependencyDeclarations.withoutComments(file.getText(), false);
        var code = DependencyDeclarations.maskStrings(text);
        var matcher = PLUGIN.matcher(text);
        var targets = new ArrayList<ChangeDependencyVersionFix.Target>();
        while (matcher.find()) {
            var id = matcher.group(2);
            if (code.startsWith("kotlin", matcher.start())) id = "org.jetbrains.kotlin." + id;
            else if (!code.startsWith("id", matcher.start())) continue;
            if (dependency.getPluginId().equals(id) && dependency.getVersion().equals(matcher.group(4))) {
                targets.add(new ChangeDependencyVersionFix.Target(file,
                        new TextRange(matcher.start(4), matcher.end(4)), matcher.group(4), latest));
            }
        }
        return targets;
    }

    private static void addSettingsFiles(List<PsiFile> files, PsiFile buildFile) {
        var parent = buildFile.getParent();
        if (parent == null) return;
        for (var name : List.of("settings.gradle", "settings.gradle.kts")) {
            var settings = parent.findFile(name);
            if (settings != null) files.add(settings);
        }
    }

    static List<Target> findDeclarations(List<PsiFile> files, Dependency dependency) {
        var targets = new ArrayList<Target>();
        var inspection = new DependencyUpdateInspection();
        for (var file : files) {
            var coordinate = dependency.getGroup() + ":" + dependency.getName();
            if (dependency.getVersion() != null) coordinate += ":" + dependency.getVersion();
            targets.addAll(inspection.declarationTargets(file, coordinate));
            if (dependency.getPluginId() != null) addPluginDeclarations(targets, file, dependency);
        }
        var unique = new LinkedHashMap<String, Target>();
        for (var target : targets) unique.putIfAbsent(target.key, target);
        return List.copyOf(unique.values());
    }

    private static void addPluginDeclarations(List<Target> targets, PsiFile file, Dependency dependency) {
        var text = DependencyDeclarations.withoutComments(file.getText(), false);
        var code = DependencyDeclarations.maskStrings(text);
        var matcher = PLUGIN.matcher(text);
        while (matcher.find()) {
            var kotlin = code.startsWith("kotlin", matcher.start());
            if (kotlin || code.startsWith("id", matcher.start())) {
                var id = kotlin ? "org.jetbrains.kotlin." + matcher.group(2) : matcher.group(2);
                if (dependency.getPluginId().equals(id)) {
                    var version = matcher.group(4);
                    if (version == null || dependency.getVersion() == null || version.equals(dependency.getVersion())) {
                        targets.add(new Target(file, new TextRange(matcher.start(2), matcher.end(2))));
                    }
                }
            }
        }
    }

    private static void showTargets(Project project, JComponent component, List<Target> targets) {
        if (project.isDisposed() || !component.isShowing()) return;
        if (targets.isEmpty()) {
            JBPopupFactory.getInstance().createMessage("No declaration found in the build sources.")
                          .showUnderneathOf(component);
        } else if (targets.size() == 1) {
            targets.getFirst().navigate();
        } else {
            JBPopupFactory.getInstance().createPopupChooserBuilder(targets)
                          .setTitle("Choose Dependency Declaration")
                          .setRenderer(SimpleListCellRenderer.create("", e -> e.label))
                          .setItemChosenCallback(Target::navigate)
                          .createPopup().showUnderneathOf(component);
        }
    }

    static final class Target {
        private final SmartPsiFileRange pointer;
        final String label;
        final String key;

        Target(PsiFile file, TextRange range) {
            pointer = SmartPointerManager.getInstance(file.getProject()).createSmartPsiFileRangePointer(file, range);
            var document = PsiDocumentManager.getInstance(file.getProject()).getDocument(file);
            var path = file.getVirtualFile().getPresentableUrl();
            int line = document == null ? 1 : document.getLineNumber(range.getStartOffset()) + 1;
            label = path + ":" + line;
            key = path + ":" + range.getStartOffset() + ":" + range.getEndOffset();
        }

        void navigate() {
            var file = pointer.getContainingFile();
            var range = pointer.getRange();
            if (file == null || !file.isValid() || range == null || file.getVirtualFile() == null) return;
            var descriptor = new OpenFileDescriptor(file.getProject(), file.getVirtualFile(), range.getStartOffset());
            var editor = FileEditorManager.getInstance(file.getProject()).openTextEditor(descriptor, true);
            if (editor == null || range.getEndOffset() > editor.getDocument().getTextLength()) return;
            editor.getCaretModel().moveToOffset(range.getStartOffset());
            editor.getSelectionModel().setSelection(range.getStartOffset(), range.getEndOffset());
            editor.getScrollingModel().scrollToCaret(ScrollType.MAKE_VISIBLE);
        }
    }
}
