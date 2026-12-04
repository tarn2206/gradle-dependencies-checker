package com.github.tarn2206.editor;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import javax.swing.JComponent;

import com.github.tarn2206.tooling.Dependency;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.popup.JBPopupFactory;
import com.intellij.psi.PsiFile;
import com.intellij.ui.SimpleListCellRenderer;
import com.intellij.util.concurrency.AppExecutorUtil;

/**
 * Applies the editor's version quick fix to a declaration selected from the tree.
 */
public final class DependencyTreeVersionChange {
    private DependencyTreeVersionChange() { }

    public static String availableVersion(Dependency dependency) {
        if (dependency == null || !dependency.hasGroup() || dependency.getVersion() == null
            || dependency.getStatus() != null || dependency.getError() != null || dependency.getLatestVersion() == null)
            return null;
        var details = dependency.availableUpdatesText();
        var version = details.isEmpty() ? dependency.getLatestVersion() : details;
        return version.matches("[A-Za-z0-9][\\w.+-]*") && !version.equals(dependency.getVersion()) ? version : null;
    }

    public static void change(Project project, List<File> buildFiles, Dependency dependency, JComponent component) {
        var version = availableVersion(dependency);
        if (project.isDisposed() || version == null) return;
        ReadAction.nonBlocking(() -> choices(DependencyDeclarationNavigation.sourceFiles(project, buildFiles, dependency),
                                             dependency, version))
                  .withDocumentsCommitted(project)
                  .expireWith(project.getService(DependencyDeclarationNavigation.class))
                  .coalesceBy(component, DependencyTreeVersionChange.class)
                  .finishOnUiThread(ModalityState.defaultModalityState(), options -> showChoices(project, component, options))
                  .submit(AppExecutorUtil.getAppExecutorService());
    }

    public static void checkAvailability(Project project, List<File> buildFiles, Dependency dependency,
                                         String version, Object owner, Consumer<Boolean> callback) {
        if (project.isDisposed()) return;
        ReadAction.nonBlocking(() -> !choices(DependencyDeclarationNavigation.sourceFiles(project, buildFiles, dependency),
                                              dependency, version).isEmpty())
                  .withDocumentsCommitted(project)
                  .expireWith(project.getService(DependencyDeclarationNavigation.class))
                  .coalesceBy(owner, DependencyTreeVersionChange.class, "availability")
                  .finishOnUiThread(ModalityState.any(), callback)
                  .submit(AppExecutorUtil.getAppExecutorService());
    }

    static List<Choice> choices(List<PsiFile> files, Dependency dependency, String version) {
        var coordinate = dependency.getGroup() + ":" + dependency.getName() + ":" + dependency.getVersion();
        var targets = new ArrayList<ChangeDependencyVersionFix.Target>();
        var inspection = new DependencyUpdateInspection();
        for (var file : files) {
            targets.addAll(inspection.versionChangeTargets(file, coordinate, version));
            if (dependency.getPluginId() != null) {
                targets.addAll(DependencyDeclarationNavigation.pluginVersionTargets(file, dependency, version));
            }
        }
        return targets.stream().distinct().map(target -> new Choice(
                new DependencyDeclarationNavigation.Target(target.file(), target.range()).label,
                new ChangeDependencyVersionFix(version, List.of(target)), target)).toList();
    }

    private static void showChoices(Project project, JComponent component, List<Choice> options) {
        if (project.isDisposed() || !component.isShowing()) return;
        if (options.isEmpty()) {
            JBPopupFactory.getInstance().createMessage("No editable version declaration found.")
                          .showUnderneathOf(component);
        } else if (options.size() == 1) {
            SharedVersionPreview.show(project, options.getFirst());
        } else {
            JBPopupFactory.getInstance().createPopupChooserBuilder(options)
                          .setTitle("Choose Version Declaration to Update")
                          .setRenderer(SimpleListCellRenderer.create("", Choice::label))
                          .setItemChosenCallback(choice -> SharedVersionPreview.show(project, choice))
                          .createPopup().showUnderneathOf(component);
        }
    }

    record Choice(String label, ChangeDependencyVersionFix fix, ChangeDependencyVersionFix.Target target) { }
}
