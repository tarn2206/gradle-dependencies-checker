package com.github.tarn2206.ui;

import java.util.Arrays;
import java.util.List;

import com.github.tarn2206.AppSettings;
import com.github.tarn2206.state.AppSettingsState;
import com.github.tarn2206.state.Repo;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.util.Disposer;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.ui.table.JBTable;
import com.intellij.util.ui.UIUtil;

public class SettingsDialogTest extends BasePlatformTestCase {
    public void testExistingDialogReadsChangedAndReloadedSettings() {
        var settings = AppSettings.getInstance();
        var dialog = dialog();
        var autoRefresh = UIUtil.findComponentOfType(dialog.createCenterPanel(), JBCheckBox.class);
        assertNotNull(autoRefresh);
        assertTrue(autoRefresh.isSelected());

        settings.setAutoRefresh(false);
        dialog.loadSettings();
        assertFalse(autoRefresh.isSelected());

        var loaded = new AppSettingsState();
        loaded.setAutoRefresh(true);
        ApplicationManager.getApplication().getService(AppSettings.class).loadState(loaded);
        assertSame(settings, AppSettings.getInstance());
        dialog.loadSettings();
        assertTrue(autoRefresh.isSelected());
    }

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        var settings = AppSettings.getInstance();
        var repos = settings.getRepos();
        var autoRefresh = settings.isAutoRefresh();
        var previewImpact = settings.isPreviewImpact();
        var ignoreUnstable = settings.isIgnoreUnstable();
        var patterns = settings.getUnstablePatterns();
        Disposer.register(getTestRootDisposable(), () -> {
            settings.setRepos(repos);
            settings.setAutoRefresh(autoRefresh);
            settings.setPreviewImpact(previewImpact);
            settings.setIgnoreUnstable(ignoreUnstable);
            settings.setUnstablePatterns(patterns);
        });
        settings.setRepos(List.of(new Repo(true, "Central", "https://repo.example")));
        settings.setAutoRefresh(true);
        settings.setPreviewImpact(true);
    }

    public void testPreviewImpactSettingLoadsAndSaves() {
        assertTrue(new AppSettingsState().isPreviewImpact());
        var dialog = dialog();
        var panel = dialog.createCenterPanel();
        assertNotNull(panel);
        var preview = Arrays.stream(panel.getComponents())
                            .filter(JBCheckBox.class::isInstance)
                            .map(JBCheckBox.class::cast)
                            .filter(box -> box.getText().equals("Preview impact before apply"))
                            .findFirst().orElseThrow();
        assertTrue(preview.isSelected());
        preview.setSelected(false);
        assertTrue(AppSettings.getInstance().isPreviewImpact());
        dialog.saveSettings();
        assertFalse(AppSettings.getInstance().isPreviewImpact());
        preview.setSelected(true);
        dialog.loadSettings();
        assertFalse(preview.isSelected());
        preview.setSelected(true);
        dialog.saveSettings();
        assertTrue(AppSettings.getInstance().isPreviewImpact());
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
        assertFalse(AppSettings.getInstance().isAutoRefresh());

        dialog.saveSettings();
        assertFalse(AppSettings.getInstance().isAutoRefresh());
    }

    public void testRepositoriesAreComparedByValueAndDoNotMutateSavedSettings() {
        var dialog = dialog();
        var table = UIUtil.findComponentOfType(dialog.createCenterPanel(), RepositoryTable.class);
        assertNotNull(table);
        table.setRepos(List.of(new Repo(true, "Central", "https://repo.example")));
        dialog.saveSettings();
        assertEquals("Central", AppSettings.getInstance().getRepos().getFirst().getName());

        var editorTable = UIUtil.findComponentOfType(table, JBTable.class);
        assertNotNull(editorTable);
        editorTable.getModel().setValueAt(false, 0, 0);
        editorTable.getModel().setValueAt("Private", 0, 1);
        editorTable.getModel().setValueAt("https://private.example", 0, 2);
        assertEquals("Central", AppSettings.getInstance().getRepos().getFirst().getName());
        dialog.saveSettings();
        assertEquals("Private", AppSettings.getInstance().getRepos().getFirst().getName());
        assertFalse(AppSettings.getInstance().getRepos().getFirst().isActive());
        assertEquals("https://private.example", AppSettings.getInstance().getRepos().getFirst().getUrl());
    }

    private SettingsDialog dialog() {
        var dialog = new SettingsDialog();
        Disposer.register(getTestRootDisposable(), dialog.getDisposable());
        return dialog;
    }
}
