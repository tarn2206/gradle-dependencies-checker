package com.github.tarn2206.actions;

import com.github.tarn2206.AppSettings;
import com.github.tarn2206.tooling.GradleDependencyCache;
import com.github.tarn2206.ui.SettingsDialog;
import com.intellij.icons.AllIcons.General;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.project.Project;
import org.jetbrains.annotations.NotNull;

public class SettingsAction extends AnAction {
    public SettingsAction() {
        super("Settings", "Configure repositories and dependency update preferences", General.GearPlain);
    }

    @Override
    public void actionPerformed(@NotNull AnActionEvent e) {
        var dialog = new SettingsDialog();
        if (dialog.showAndGet()) {
            dialog.saveSettings();
            applySavedSettings(e.getProject());
        }
    }

    static void applySavedSettings(Project project) {
        // Enabling auto refresh only subscribes to future syncs; it does not change build inputs.
        if (project != null && AppSettings.getInstance().isAutoRefresh()) {
            GradleDependencyCache.getInstance(project);
        }
    }
}
