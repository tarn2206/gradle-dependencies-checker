package com.github.tarn2206.actions;

import com.github.tarn2206.ui.DependenciesView;
import com.intellij.icons.AllIcons;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.ToggleAction;
import org.jetbrains.annotations.NotNull;

public final class ShowOnlyUpdatableAction extends ToggleAction {
    private final DependenciesView view;

    public ShowOnlyUpdatableAction(DependenciesView view) {
        super("Show Only Updatable", "Show only dependencies and plugins with available updates", AllIcons.Ide.Notification.PluginUpdate);
        this.view = view;
    }

    @Override
    public boolean isSelected(@NotNull AnActionEvent event) {
        return view.isOnlyUpdatable();
    }

    @Override
    public void setSelected(@NotNull AnActionEvent event, boolean selected) {
        view.setOnlyUpdatable(selected);
    }

    @Override
    public void update(@NotNull AnActionEvent event) {
        super.update(event);
        event.getPresentation().setEnabled(view.canFilterUpdates());
    }

    @Override
    public @NotNull ActionUpdateThread getActionUpdateThread() {
        return ActionUpdateThread.EDT;
    }
}
