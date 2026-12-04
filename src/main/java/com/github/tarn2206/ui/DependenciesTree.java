package com.github.tarn2206.ui;

import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.File;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Predicate;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.ToolTipManager;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.TreePath;

import com.github.tarn2206.editor.DependencyDeclarationNavigation;
import com.github.tarn2206.editor.DependencyTreeVersionChange;
import com.github.tarn2206.tooling.BuildSnapshot;
import com.github.tarn2206.tooling.Dependency;
import com.github.tarn2206.tooling.ProjectInfo;
import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.CustomShortcutSet;
import com.intellij.openapi.actionSystem.DefaultActionGroup;
import com.intellij.openapi.actionSystem.KeyboardShortcut;
import com.intellij.openapi.actionSystem.Shortcut;
import com.intellij.openapi.fileEditor.OpenFileDescriptor;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.util.PsiModificationTracker;
import com.intellij.ui.treeStructure.Tree;
import org.jetbrains.annotations.NotNull;

/**
 * Owns tree structure and rendering. All methods run on the EDT.
 */
final class DependenciesTree extends Tree {
    private final DefaultMutableTreeNode root = new DefaultMutableTreeNode();
    private final UpdatesTreeModel model = new UpdatesTreeModel(root);
    private final Map<DefaultMutableTreeNode, List<File>> declarationFiles = new IdentityHashMap<>();
    private final Map<DefaultMutableTreeNode, File> moduleBuildFiles = new IdentityHashMap<>();
    private DeclarationSelection checkedSelection;
    private long checkedModification = -1;
    private long availabilityRequest;
    private boolean declarationAvailable;
    private boolean availabilityPending;
    private DeclarationSelection checkedVersionSelection;
    private String checkedVersion;
    private long versionModification = -1;
    private long versionRequest;
    private boolean versionAvailable;
    private boolean versionPending;
    private boolean hasSnapshot;
    private boolean initialLoadComplete;

    record DeclarationSelection(Dependency dependency, List<File> buildFiles) { }

    DependenciesTree() {
        setModel(model);
        setCellRenderer(new MyTreeCellRenderer());
        ToolTipManager.sharedInstance().registerComponent(this);
    }

    void installNavigation(Project project) {
        addTreeSelectionListener(event -> {
            canNavigate(project);
            canChangeVersion(project);
        });
        var action = navigationAction(project);
        var shortcuts = new ArrayList<Shortcut>();
        shortcuts.add(new KeyboardShortcut(KeyStroke.getKeyStroke("ENTER"), null));
        shortcuts.add(new KeyboardShortcut(KeyStroke.getKeyStroke("F4"), null));
        var goToDeclaration = ActionManager.getInstance().getAction("GotoDeclaration");
        if (goToDeclaration != null) shortcuts.addAll(List.of(goToDeclaration.getShortcutSet().getShortcuts()));
        action.registerCustomShortcutSet(new CustomShortcutSet(shortcuts.toArray(Shortcut[]::new)), this);
        setComponentPopupMenu(ActionManager.getInstance()
                                          .createActionPopupMenu("DependencyUpdatesTree",
                                                                 new DefaultActionGroup(action, versionChangeAction(project)))
                                          .getComponent());
        addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent event) {
                selectPopupRow(event);
            }

            @Override
            public void mouseReleased(MouseEvent event) {
                selectPopupRow(event);
            }

            @Override
            public void mouseClicked(MouseEvent event) {
                if (event.getClickCount() == 2 && SwingUtilities.isLeftMouseButton(event)
                    && getPathForLocation(event.getX(), event.getY()) != null
                    && declarationSelection() != null) navigateSelected(project);
            }
        });
    }

    DumbAwareAction navigationAction(Project project) {
        return new DumbAwareAction("Go to Declaration") {
            @Override
            public void actionPerformed(@NotNull AnActionEvent event) {
                navigateSelected(project);
            }

            @Override
            public void update(@NotNull AnActionEvent event) {
                event.getPresentation().setEnabled(canNavigate(project));
            }

            @Override
            public @NotNull ActionUpdateThread getActionUpdateThread() {
                return ActionUpdateThread.EDT;
            }
        };
    }

    private boolean canNavigate(Project project) {
        if (project.isDisposed()) return false;
        var selection = declarationSelection();
        var modification = PsiModificationTracker.getInstance(project).getModificationCount();
        var uncommitted = PsiDocumentManager.getInstance(project).hasUncommitedDocuments();
        if (selection == null) {
            checkedSelection = null;
            availabilityRequest++;
            declarationAvailable = false;
            availabilityPending = false;
            return selectedModuleBuildFile() != null;
        }
        if (!selection.equals(checkedSelection) || modification != checkedModification
            || (uncommitted && !availabilityPending)) {
            checkedSelection = selection;
            checkedModification = modification;
            declarationAvailable = false;
            availabilityPending = true;
            var request = ++availabilityRequest;
            DependencyDeclarationNavigation.checkAvailability(project, selection.buildFiles(), selection.dependency(), this, available -> {
                if (request != availabilityRequest) return;
                availabilityPending = false;
                if (!selection.equals(declarationSelection())
                    || modification != PsiModificationTracker.getInstance(project).getModificationCount()
                    || PsiDocumentManager.getInstance(project).hasUncommitedDocuments()) {
                    checkedModification = -1;
                    return;
                }
                declarationAvailable = available;
            });
        }
        return declarationAvailable && !uncommitted;
    }
    private void selectPopupRow(MouseEvent event) {
        if (event.isPopupTrigger() || SwingUtilities.isRightMouseButton(event)) {
            setSelectionPath(getPathForLocation(event.getX(), event.getY()));
        }
    }

    DumbAwareAction versionChangeAction(Project project) {
        return new DumbAwareAction("Change Version") {
            @Override
            public void actionPerformed(@NotNull AnActionEvent event) {
                var selection = declarationSelection();
                if (selection != null && canChangeVersion(project)) {
                    DependencyTreeVersionChange.change(project, selection.buildFiles(), selection.dependency(), DependenciesTree.this);
                }
            }

            @Override
            public void update(@NotNull AnActionEvent event) {
                var selection = declarationSelection();
                var version = selection == null ? null : DependencyTreeVersionChange.availableVersion(selection.dependency());
                event.getPresentation().setVisible(version != null);
                event.getPresentation().setEnabled(canChangeVersion(project));
                event.getPresentation().setText(version == null ? "Change Version" : "Change to " + version);
            }

            @Override
            public @NotNull ActionUpdateThread getActionUpdateThread() {
                return ActionUpdateThread.EDT;
            }
        };
    }

    private boolean canChangeVersion(Project project) {
        if (project.isDisposed()) return false;
        var selection = declarationSelection();
        var version = selection == null ? null : DependencyTreeVersionChange.availableVersion(selection.dependency());
        if (version == null) {
            checkedVersionSelection = null;
            versionRequest++;
            versionAvailable = false;
            versionPending = false;
            return false;
        }
        var modification = PsiModificationTracker.getInstance(project).getModificationCount();
        var uncommitted = PsiDocumentManager.getInstance(project).hasUncommitedDocuments();
        if (!selection.equals(checkedVersionSelection) || !version.equals(checkedVersion)
            || modification != versionModification || (uncommitted && !versionPending)) {
            checkedVersionSelection = selection;
            checkedVersion = version;
            versionModification = modification;
            versionAvailable = false;
            versionPending = true;
            var request = ++versionRequest;
            DependencyTreeVersionChange.checkAvailability(project, selection.buildFiles(), selection.dependency(), version, this, available -> {
                if (request != versionRequest) return;
                versionPending = false;
                if (!selection.equals(declarationSelection())
                    || !version.equals(DependencyTreeVersionChange.availableVersion(selection.dependency()))
                    || modification != PsiModificationTracker.getInstance(project).getModificationCount()
                    || PsiDocumentManager.getInstance(project).hasUncommitedDocuments()) {
                    versionModification = -1;
                    return;
                }
                versionAvailable = available;
            });
        }
        return versionAvailable && !uncommitted;
    }

    DeclarationSelection declarationSelection() {
        if (getSelectionCount() != 1 || !(getLastSelectedPathComponent() instanceof DefaultMutableTreeNode node)) return null;
        var files = declarationFiles.get(node);
        if (files == null || !(node.getUserObject() instanceof Dependency dependency)) return null;
        return new DeclarationSelection(dependency, files);
    }

    private void navigateSelected(Project project) {
        if (project.isDisposed()) return;
        var buildFile = selectedModuleBuildFile();
        if (buildFile != null) {
            new OpenFileDescriptor(project, buildFile, 0).navigate(true);
            return;
        }
        var selection = declarationSelection();
        if (selection != null && canNavigate(project)) {
            DependencyDeclarationNavigation.navigate(project, selection.buildFiles(), selection.dependency(), this);
        }
    }

    private VirtualFile selectedModuleBuildFile() {
        if (getSelectionCount() != 1 || !(getLastSelectedPathComponent() instanceof DefaultMutableTreeNode node)
            || !(node.getUserObject() instanceof Dependency dependency) || dependency.hasGroup()) return null;
        var file = moduleBuildFiles.get(node);
        // Consult the VFS cache only; action updates must not refresh the filesystem on the EDT.
        var virtualFile = file == null ? null : LocalFileSystem.getInstance().findFileByIoFile(file);
        return virtualFile != null && virtualFile.isValid() && !virtualFile.isDirectory() ? virtualFile : null;
    }

    boolean isOnlyUpdatable() {
        return model.isOnlyUpdatable();
    }

    void setOnlyUpdatable(boolean value) {
        model.setOnlyUpdatable(value);
        for (int row = 0; row < getRowCount(); row++) expandRow(row);
    }

    boolean hasUpdates() {
        return UpdatesTreeModel.updateCount(root) > 0;
    }

    void showLoading(String projectName) {
        if (hasSnapshot) return;
        declarationFiles.clear();
        moduleBuildFiles.clear();
        root.removeAllChildren();
        root.setUserObject("Load project " + projectName);
        model.reload();
    }

    void showWaitingForSync() {
        if (initialLoadComplete) {
            // Waiting is only an initial-load placeholder, never a replacement for existing results.
            var nodes = root.depthFirstEnumeration();
            while (nodes.hasMoreElements()) {
                var node = (DefaultMutableTreeNode)nodes.nextElement();
                if (node.getUserObject() instanceof Dependency dependency) dependency.setStatus(null);
            }
            repaint();
            return;
        }
        declarationFiles.clear();
        moduleBuildFiles.clear();
        root.removeAllChildren();
        root.setUserObject("Waiting for Gradle sync");
        model.reload();
    }

    void refreshRow(DefaultMutableTreeNode node) {
        if (model.isOnlyUpdatable()) {
            refreshFilteredRows();
            return;
        }
        for (var current = node; current != null; current = (DefaultMutableTreeNode) current.getParent()) {
            model.nodeChanged(current);
        }
    }

    void refreshRows(Predicate<Dependency> matches) {
        if (model.isOnlyUpdatable()) {
            refreshFilteredRows();
            return;
        }
        var nodes = root.depthFirstEnumeration();
        while (nodes.hasMoreElements()) {
            var node = (DefaultMutableTreeNode)nodes.nextElement();
            if (node.getUserObject() instanceof Dependency dependency && matches.test(dependency)) {
                refreshRow(node);
            }
        }
        repaint();
    }

    private void refreshFilteredRows() {
        // A completed check can make a previously hidden dependency and its modules visible.
        model.reload();
        for (var row = 0; row < getRowCount(); row++) expandRow(row);
    }

    void showSnapshot(BuildSnapshot snapshot, BiConsumer<Dependency, DefaultMutableTreeNode> checkUpdate) {
        hasSnapshot = snapshot != null;
        if (hasSnapshot) initialLoadComplete = true;
        declarationFiles.clear();
        moduleBuildFiles.clear();
        root.removeAllChildren();
        if (snapshot == null) {
            root.setUserObject("Cannot load project info");
            model.reload();
            return;
        }
        var plugins = snapshot.plugins();
        var info = snapshot.projectInfo();
        if (!plugins.isEmpty()) {
            var pluginsNode = new DefaultMutableTreeNode("Plugins");
            root.add(pluginsNode);
            var buildFiles = allBuildFiles(info);
            plugins.forEach(plugin -> addDependency(pluginsNode, plugin, buildFiles));
        }
        addProject(root, info, snapshot, List.of());
        model.reload();
        for (int row = 0; row < getRowCount(); row++) expandRow(row);

        // Build the entire tree before scheduling checks so rendering never sees a partial model.
        var nodes = root.depthFirstEnumeration();
        while (nodes.hasMoreElements()) {
            var node = (DefaultMutableTreeNode)nodes.nextElement();
            if (node.getUserObject() instanceof Dependency dependency
                && dependency.hasGroup() && dependency.getVersion() != null) {
                checkUpdate.accept(dependency, node);
            }
        }
    }

    private void addProject(DefaultMutableTreeNode node, ProjectInfo info, BuildSnapshot snapshot, List<File> ancestors) {
        node.setUserObject(new Dependency(info.name()));
        moduleBuildFiles.put(node, info.buildFile());
        var files = new ArrayList<File>();
        files.add(info.buildFile());
        files.addAll(ancestors);
        var buildFiles = List.copyOf(files);
        snapshot.dependencies(info).forEach(dependency -> addDependency(node, dependency, buildFiles));
        for (var childInfo : info.children()) {
            var child = new DefaultMutableTreeNode();
            node.add(child);
            addProject(child, childInfo, snapshot, buildFiles);
        }
    }

    private static List<File> allBuildFiles(ProjectInfo info) {
        var files = new ArrayList<File>();
        files.add(info.buildFile());
        for (var child : info.children()) files.addAll(allBuildFiles(child));
        return List.copyOf(files);
    }

    private void addDependency(DefaultMutableTreeNode parent, Dependency dependency, List<File> buildFiles) {
        var node = new DefaultMutableTreeNode(dependency);
        parent.add(node);
        if (dependency.hasGroup()) declarationFiles.put(node, buildFiles);
    }

    void showError(DefaultMutableTreeNode node, Throwable error) {
        if (node == null) {
            root.setUserObject(error);
            model.nodeChanged(root);
        } else {
            if (model.isOnlyUpdatable()) {
                node.insert(new DefaultMutableTreeNode(error), 0);
                refreshFilteredRows();
                return;
            }
            model.insertNodeInto(new DefaultMutableTreeNode(error), node, 0);
            model.nodeChanged(node);
            expandPath(new TreePath(node.getPath()));
        }
    }
}
