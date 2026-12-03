package com.github.tarn2206.ui;

import java.awt.Dimension;
import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.plaf.FontUIResource;

import com.github.tarn2206.AppSettings;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.util.SystemInfo;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.ui.components.JBTextField;
import com.intellij.ui.scale.JBUIScale;
import com.intellij.uiDesigner.core.GridConstraints;
import com.intellij.uiDesigner.core.GridLayoutManager;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.UIUtil;

public class SettingsDialog extends DialogWrapper {
    private JBCheckBox ignoreUnstable;
    private JBCheckBox autoRefresh;
    private JBCheckBox previewImpact;
    private JBTextField unstablePatterns;
    private RepositoryTable table;

    public SettingsDialog() {
        super(true);
        setResizable(false);
        setTitle("Dependency Updates");
        init();
    }

    @Override
    protected JComponent createCenterPanel() {
        var layout = new GridLayoutManager(8, 1);
        layout.setMargin(JBUI.insets(5));
        var panel = new JPanel(layout);

        panel.add(new JLabel("Maven Repository"), gridConstraints(0, 0, 0));
        table = new RepositoryTable();
        table.setPreferredSize(new Dimension(810, 240));
        panel.add(table, gridConstraints(1, 0, 0));
        var hint = createHintLabel("To authenticate the private maven repository, include the credentials in the URL, e.g., https://username:password@your-repo.com");
        panel.add(hint, gridConstraints(2, 0, 1));

        autoRefresh = new JBCheckBox("Automatically refresh dependency updates");
        autoRefresh.setToolTipText("Refresh once after Gradle sync completes successfully");
        autoRefresh.setBorder(BorderFactory.createEmptyBorder(12, 0, 0, 0));
        panel.add(autoRefresh, gridConstraints(3, 0, 0));

        previewImpact = new JBCheckBox("Preview impact before apply");
        previewImpact.setToolTipText("Review affected declarations before changing a shared version");
        panel.add(previewImpact, gridConstraints(4, 0, 0));

        ignoreUnstable = new JBCheckBox("Ignore unstable version");
        ignoreUnstable.addActionListener(e -> unstablePatterns.setEnabled(ignoreUnstable.isSelected()));
        panel.add(ignoreUnstable, gridConstraints(5, 0, 0));
        unstablePatterns = new JBTextField();
        panel.add(unstablePatterns, gridConstraints(6, 0, 3));
        hint = createHintLabel("Comma separated list of unstable version patterns");
        panel.add(hint, gridConstraints(7, 0, 4));

        loadSettings();

        return panel;
    }

    private GridConstraints gridConstraints(int row, int column, int indent) {
        var constraints = new GridConstraints();
        constraints.setRow(row);
        constraints.setColumn(column);
        constraints.setFill(GridConstraints.FILL_BOTH);
        constraints.setAnchor(GridConstraints.ANCHOR_NORTHWEST);
        constraints.setIndent(indent);
        return constraints;
    }

    private JLabel createHintLabel(String text) {
        var hint = new JLabel(text);
        hint.setForeground(UIUtil.getContextHelpForeground());
        if (SystemInfo.isMac) {
            var font = hint.getFont();
            var size = font.getSize2D();
            font = new FontUIResource(font.deriveFont(size - JBUIScale.scale(1))); // Allow to reset the font by UI
            hint.setFont(font);
        }
        return hint;
    }

    public void loadSettings() {
        var settings = AppSettings.getInstance();
        table.setRepos(settings.getRepos());
        autoRefresh.setSelected(settings.isAutoRefresh());
        previewImpact.setSelected(settings.isPreviewImpact());
        ignoreUnstable.setSelected(settings.isIgnoreUnstable());
        unstablePatterns.setEnabled(settings.isIgnoreUnstable());
        unstablePatterns.setText(settings.getUnstablePatterns());
    }

    public void saveSettings() {
        var settings = AppSettings.getInstance();
        settings.setRepos(table.getRepos());
        settings.setAutoRefresh(autoRefresh.isSelected());
        settings.setPreviewImpact(previewImpact.isSelected());
        settings.setIgnoreUnstable(ignoreUnstable.isSelected());
        settings.setUnstablePatterns(unstablePatterns.getText());
    }
}
