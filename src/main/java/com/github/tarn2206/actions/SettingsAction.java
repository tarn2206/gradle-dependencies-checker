package com.github.tarn2206.actions;

import com.github.tarn2206.AppSettings;
import com.github.tarn2206.editor.DependencyUpdateRefresh;
import com.github.tarn2206.ui.SettingsDialog;
import com.intellij.icons.AllIcons.General;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.project.Project;
import org.jetbrains.annotations.NotNull;

public class SettingsAction extends AnAction {
    private final Project project;

    public SettingsAction(Project project) {
        super("Settings", "Configure repositories and dependency update preferences", General.GearPlain);
        this.project = project;
    }

    @Override
    public void actionPerformed(@NotNull AnActionEvent e) {
        var dialog = new SettingsDialog();
        var autoRefresh = AppSettings.getInstance().isAutoRefresh();
        if (dialog.showAndGet()) {
            dialog.saveSettings();
            if (!autoRefresh && AppSettings.getInstance().isAutoRefresh()) {
                DependencyUpdateRefresh.refresh(project);
            }
        }
    }
}
