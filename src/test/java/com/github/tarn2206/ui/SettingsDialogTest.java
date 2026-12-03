package com.github.tarn2206.ui;

import java.util.List;

import com.github.tarn2206.AppSettings;
import com.intellij.openapi.util.Disposer;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.ui.table.JBTable;
import com.intellij.util.ui.UIUtil;

public class SettingsDialogTest extends BasePlatformTestCase {
    @Override
    protected void setUp() throws Exception {
        super.setUp();
        var settings = AppSettings.load();
        var repos = settings.getRepos();
        var autoRefresh = settings.isAutoRefresh();
        var ignoreUnstable = settings.isIgnoreUnstable();
        var patterns = settings.getUnstablePatterns();
        Disposer.register(getTestRootDisposable(), () -> {
            settings.setRepos(repos);
            settings.setAutoRefresh(autoRefresh);
            settings.setIgnoreUnstable(ignoreUnstable);
            settings.setUnstablePatterns(patterns);
        });
        settings.setRepos(List.of(new AppSettings.Repo(true, "Central", "https://repo.example")));
        settings.setAutoRefresh(true);
    }

    public void testSettingsAreSavedFromDialog() {
        var dialog = dialog();
        var panel = dialog.createCenterPanel();
        var autoRefresh = UIUtil.findComponentOfType(panel, JBCheckBox.class);
        assertNotNull(autoRefresh);
        assertEquals("Automatically refresh dependency updates", autoRefresh.getText());
        assertTrue(autoRefresh.isSelected());

        autoRefresh.setSelected(false);
        dialog.saveSettings();
        assertFalse(AppSettings.load().isAutoRefresh());

        dialog.saveSettings();
        assertFalse(AppSettings.load().isAutoRefresh());
    }

    public void testRepositoriesAreComparedByValueAndDoNotMutateSavedSettings() {
        var dialog = dialog();
        var table = UIUtil.findComponentOfType(dialog.createCenterPanel(), RepositoryTable.class);
        assertNotNull(table);
        table.setRepos(List.of(new AppSettings.Repo(true, "Central", "https://repo.example")));
        dialog.saveSettings();
        assertEquals("Central", AppSettings.load().getRepos().getFirst().getName());

        var editorTable = UIUtil.findComponentOfType(table, JBTable.class);
        assertNotNull(editorTable);
        editorTable.getModel().setValueAt(false, 0, 0);
        editorTable.getModel().setValueAt("Private", 0, 1);
        editorTable.getModel().setValueAt("https://private.example", 0, 2);
        assertEquals("Central", AppSettings.load().getRepos().getFirst().getName());
        dialog.saveSettings();
        assertEquals("Private", AppSettings.load().getRepos().getFirst().getName());
        assertFalse(AppSettings.load().getRepos().getFirst().isActive());
        assertEquals("https://private.example", AppSettings.load().getRepos().getFirst().getUrl());
    }

    private SettingsDialog dialog() {
        var dialog = new SettingsDialog();
        Disposer.register(getTestRootDisposable(), dialog.getDisposable());
        return dialog;
    }
}
