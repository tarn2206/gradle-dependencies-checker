package com.github.tarn2206.ui;

import java.io.File;
import java.util.List;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.TreePath;

import com.github.tarn2206.tooling.BuildSnapshot;
import com.github.tarn2206.tooling.Dependency;
import com.google.gson.Gson;
import com.intellij.openapi.actionSystem.ActionUiKind;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.DataContext;
import com.intellij.openapi.application.impl.NonBlockingReadActionImpl;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.testFramework.fixtures.impl.TempDirTestFixtureImpl;
import com.intellij.util.ui.UIUtil;

public class DependenciesTreeTest extends BasePlatformTestCase {
    public void testWaitingAndBackgroundLoadingPreserveExistingTree() {
        var tree = new DependenciesTree();
        tree.showSnapshot(snapshot(), (dependency, node) -> dependency.setStatus("check for updates..."));
        var root = (DefaultMutableTreeNode)tree.getModel().getRoot();
        var project = root.getUserObject();
        var firstChild = root.getFirstChild();
        var selection = new TreePath(((DefaultMutableTreeNode)firstChild).getPath());
        tree.setSelectionPath(selection);
        int rows = tree.getRowCount();

        tree.showWaitingForSync();
        tree.showLoading("test-project");

        assertSame(project, root.getUserObject());
        assertSame(firstChild, root.getFirstChild());
        assertEquals(selection, tree.getSelectionPath());
        assertEquals(rows, tree.getRowCount());
        var nodes = root.depthFirstEnumeration();
        while (nodes.hasMoreElements()) {
            var node = (DefaultMutableTreeNode)nodes.nextElement();
            if (node.getUserObject() instanceof Dependency dependency) assertNull(dependency.getStatus());
        }
        tree.showSnapshot(snapshot(), (dependency, node) -> { });
        assertNotSame(firstChild, root.getFirstChild());
    }

    public void testWaitingWithoutDataShowsSyncMessage() {
        var tree = new DependenciesTree();
        tree.showWaitingForSync();
        var root = (DefaultMutableTreeNode)tree.getModel().getRoot();
        assertEquals("Waiting for Gradle sync", root.getUserObject());
        assertEquals(0, root.getChildCount());
    }

    public void testWaitingNeverReturnsAfterInitialLoadEvenIfLaterLoadHasNoSnapshot() {
        var tree = new DependenciesTree();
        tree.showWaitingForSync();
        tree.showSnapshot(snapshot(), (dependency, node) -> { });
        tree.showSnapshot(null, (dependency, node) -> { });
        var root = (DefaultMutableTreeNode)tree.getModel().getRoot();
        var message = root.getUserObject();

        tree.showWaitingForSync();
        tree.showWaitingForSync();

        assertEquals("Cannot load project info", message);
        assertEquals(message, root.getUserObject());
    }

    public void testNavigationAvailabilityTracksSourceAndSelection() throws Exception {
        assertAvailabilityTracksSourceAndSelection(false);
    }

    public void testVersionAvailabilityTracksSourceAndSelection() throws Exception {
        assertAvailabilityTracksSourceAndSelection(true);
    }

    private void assertAvailabilityTracksSourceAndSelection(boolean versionChange) throws Exception {
        var directory = new TempDirTestFixtureImpl();
        directory.setUp();
        try {
            var virtualFile = directory.createFile("build.gradle", "dependencies { implementation('example:library:1.0') }");
            var file = PsiManager.getInstance(getProject()).findFile(virtualFile);
            assertNotNull(file);
            var gson = new Gson();
            var data = gson.toJson(snapshot()).replace("\"build.gradle\"", gson.toJson(file.getVirtualFile().getPath()));
            var tree = new DependenciesTree();
            tree.showSnapshot(gson.fromJson(data, BuildSnapshot.class), (dependency, node) -> dependency.setLatestVersion("2.0"));
            var action = versionChange ? tree.versionChangeAction(getProject()) : tree.navigationAction(getProject());
            var event = AnActionEvent.createEvent(action, DataContext.EMPTY_CONTEXT, null, "test", ActionUiKind.NONE, null);
            var root = (DefaultMutableTreeNode)tree.getModel().getRoot();
            var nodes = root.depthFirstEnumeration();
            DefaultMutableTreeNode library = null;
            while (nodes.hasMoreElements()) {
                var node = (DefaultMutableTreeNode)nodes.nextElement();
                if (node.getUserObject() instanceof Dependency dependency && "library".equals(dependency.getName())) {
                    library = node;
                    break;
                }
            }
            assertNotNull(library);
            tree.setSelectionPath(new TreePath(library.getPath()));
            action.update(event);
            assertFalse(event.getPresentation().isEnabled());
            finishAvailabilityCheck();
            action.update(event);
            assertTrue(event.getPresentation().isEnabled());

            if (versionChange) {
                assertVersionAvailabilityTracksUpdateState((Dependency)library.getUserObject(), action, event);
            }

            assertAvailabilityTracksSourceEditsAndSelection(tree, file, library, action, event);
        } finally {
            directory.tearDown();
        }
    }

    private static void assertVersionAvailabilityTracksUpdateState(Dependency dependency, AnAction action, AnActionEvent event) {
        dependency.setLatestVersion("3.0");
        action.update(event);
        assertFalse(event.getPresentation().isEnabled());
        assertEquals("Change to 3.0", event.getPresentation().getText());
        dependency.setStatus("checking");
        finishAvailabilityCheck();
        action.update(event);
        assertFalse(event.getPresentation().isEnabledAndVisible());
        dependency.setStatus(null);
        action.update(event);
        finishAvailabilityCheck();
        action.update(event);
        assertTrue(event.getPresentation().isEnabledAndVisible());
    }

    private void assertAvailabilityTracksSourceEditsAndSelection(DependenciesTree tree, PsiFile file,
                                                                 DefaultMutableTreeNode library, AnAction action,
                                                                 AnActionEvent event) {
        var root = (DefaultMutableTreeNode)tree.getModel().getRoot();
        var document = PsiDocumentManager.getInstance(getProject()).getDocument(file);
        assertNotNull(document);
        WriteCommandAction.runWriteCommandAction(getProject(), () -> document.setText("dependencies { implementation('example:library') }"));
        action.update(event);
        assertFalse(event.getPresentation().isEnabled());
        PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
        finishAvailabilityCheck();
        action.update(event);
        finishAvailabilityCheck();
        action.update(event);
        assertFalse(event.getPresentation().isEnabled());

        WriteCommandAction.runWriteCommandAction(getProject(), () -> document.setText("dependencies { implementation('example:library:1.0') }"));
        PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
        action.update(event);
        tree.setSelectionPath(new TreePath(((DefaultMutableTreeNode)root.getFirstChild()).getPath()));
        action.update(event);
        finishAvailabilityCheck();
        action.update(event);
        assertFalse(event.getPresentation().isEnabled());
        tree.setSelectionPath(new TreePath(library.getPath()));
        action.update(event);
        finishAvailabilityCheck();
        action.update(event);
        assertTrue(event.getPresentation().isEnabled());
    }

    private static void finishAvailabilityCheck() {
        NonBlockingReadActionImpl.waitForAsyncTaskCompletion();
        UIUtil.dispatchAllInvocationEvents();
    }

    public void testModuleNavigationRemainsAvailableWhileWaitingForSync() throws Exception {
        var directory = new TempDirTestFixtureImpl();
        directory.setUp();
        try {
            var rootFile = directory.createFile("build.gradle", "// root\n");
            var childFile = directory.createFile("app/build.gradle.kts", "// app\n");
            var gson = new Gson();
            var data = gson.toJson(snapshot())
                           .replace("\"build.gradle\"", gson.toJson(rootFile.getPath()))
                           .replace("\"app/build.gradle\"", gson.toJson(childFile.getPath()));
            var tree = new DependenciesTree();
            tree.showSnapshot(gson.fromJson(data, BuildSnapshot.class), (dependency, node) -> { });
            var action = tree.navigationAction(getProject());
            var event = AnActionEvent.createEvent(action, DataContext.EMPTY_CONTEXT, null, "test", ActionUiKind.NONE, null);
            var root = (DefaultMutableTreeNode)tree.getModel().getRoot();
            assertModulesOpenOwnBuildFiles(tree, action, event, rootFile, childFile);
            tree.setSelectionPaths(new TreePath[] { new TreePath(root.getPath()), new TreePath(((DefaultMutableTreeNode)root.getFirstChild()).getPath()) });
            action.update(event);
            assertFalse(event.getPresentation().isEnabled());
            tree.showWaitingForSync();
            tree.setSelectionPath(new TreePath(root.getPath()));
            action.update(event);
            assertTrue(event.getPresentation().isEnabled());
            tree.showSnapshot(null, (dependency, node) -> { });
            action.update(event);
            assertFalse(event.getPresentation().isEnabled());
        } finally {
            directory.tearDown();
        }
    }

    private void assertModulesOpenOwnBuildFiles(DependenciesTree tree, AnAction action, AnActionEvent event,
                                                VirtualFile rootFile, VirtualFile childFile) {
        var root = (DefaultMutableTreeNode)tree.getModel().getRoot();
        var nodes = root.depthFirstEnumeration();
        int opened = 0;
        while (nodes.hasMoreElements()) {
            var node = (DefaultMutableTreeNode)nodes.nextElement();
            if (!(node.getUserObject() instanceof Dependency dependency) || dependency.hasGroup()) continue;
            tree.setSelectionPath(new TreePath(node.getPath()));
            action.update(event);
            if (dependency.getName().equals("other")) {
                assertFalse(event.getPresentation().isEnabled());
                continue;
            }
            assertTrue(event.getPresentation().isEnabled());
            assertNull(tree.declarationSelection());
            action.actionPerformed(event);
            var editor = FileEditorManager.getInstance(getProject()).getSelectedTextEditor();
            assertNotNull(editor);
            var expected = dependency.getName().equals("root") ? rootFile : childFile;
            var expectedFile = PsiManager.getInstance(getProject()).findFile(expected);
            assertNotNull(expectedFile);
            assertSame(PsiDocumentManager.getInstance(getProject()).getDocument(expectedFile), editor.getDocument());
            assertEquals(0, editor.getCaretModel().getOffset());
            opened++;
        }
        assertEquals(2, opened);
    }

    public void testVersionMenuTracksSelectionAndUpdateState() {
        var tree = new DependenciesTree();
        tree.showSnapshot(snapshot(), (dependency, node) -> { });
        var action = tree.versionChangeAction(getProject());
        var event = AnActionEvent.createEvent(action, DataContext.EMPTY_CONTEXT, null, "test", ActionUiKind.NONE, null);
        action.update(event);
        assertFalse(event.getPresentation().isVisible());
        var root = (DefaultMutableTreeNode)tree.getModel().getRoot();
        var nodes = root.depthFirstEnumeration();
        while (nodes.hasMoreElements()) {
            var node = (DefaultMutableTreeNode)nodes.nextElement();
            if ((node.getUserObject() instanceof Dependency dependency) && dependency.hasGroup()) {
                tree.setSelectionPath(new TreePath(node.getPath()));
                action.update(event);
                assertFalse(event.getPresentation().isVisible());
                dependency.setLatestVersion("2.0");
                action.update(event);
                assertTrue(event.getPresentation().isVisible());
                assertFalse(event.getPresentation().isEnabled());
                finishAvailabilityCheck();
                action.update(event);
                assertFalse(event.getPresentation().isEnabled());
                assertEquals("Change to 2.0", event.getPresentation().getText());
                dependency.setLatestVersion("3.0");
                action.update(event);
                assertEquals("Change to 3.0", event.getPresentation().getText());
                dependency.setStatus("checking");
                action.update(event);
                assertFalse(event.getPresentation().isVisible());
                break;
            }
        }
        tree.showLoading("test-project");
        action.update(event);
        assertFalse(event.getPresentation().isVisible());
    }

    public void testNavigationKeepsModuleScopeAndWorksWithoutUpdates() {
        var tree = new DependenciesTree();
        tree.installNavigation(getProject());
        tree.showSnapshot(snapshot(), (dependency, node) -> { });
        var root = (DefaultMutableTreeNode)tree.getModel().getRoot();
        tree.setSelectionPath(new TreePath(root.getPath()));
        assertNull(tree.declarationSelection());
        var nodes = root.depthFirstEnumeration();
        int dependencies = 0;
        while (nodes.hasMoreElements()) {
            var node = (DefaultMutableTreeNode)nodes.nextElement();
            if (!(node.getUserObject() instanceof Dependency dependency) || !dependency.hasGroup()) continue;
            tree.setSelectionPath(new TreePath(node.getPath()));
            var selection = tree.declarationSelection();
            assertNotNull(selection);
            assertSame(dependency, selection.dependency());
            assertNull(dependency.getLatestVersion());
            if (dependency.getPluginId() != null) {
                assertEquals(List.of(new File("build.gradle"), new File("app/build.gradle"), new File("other/build.gradle")),
                             selection.buildFiles());
            } else {
                var parent = (Dependency)((DefaultMutableTreeNode)node.getParent()).getUserObject();
                assertEquals(List.of(new File(parent.getName() + "/build.gradle"), new File("build.gradle")),
                             selection.buildFiles());
            }
            dependencies++;
        }
        assertEquals(3, dependencies);
        var selection = tree.declarationSelection();
        tree.showLoading("test-project");
        assertEquals(selection, tree.declarationSelection());
    }

    public void testFilteredDependencyRetainsDeclarationAndRefreshClearsIt() {
        var tree = new DependenciesTree();
        tree.showSnapshot(snapshot(), (dependency, node) -> dependency.setLatestVersion("2.0"));
        tree.setOnlyUpdatable(true);
        var root = (DefaultMutableTreeNode)tree.getModel().getRoot();
        var nodes = root.depthFirstEnumeration();
        while (nodes.hasMoreElements()) {
            var node = (DefaultMutableTreeNode)nodes.nextElement();
            if (node.getUserObject() instanceof Dependency dependency && dependency.hasGroup()) {
                tree.setSelectionPath(new TreePath(node.getPath()));
                assertNotNull(tree.declarationSelection());
            }
        }
        tree.showSnapshot(null, (dependency, node) -> { });
        assertNull(tree.declarationSelection());
    }

    private static BuildSnapshot snapshot() {
        return new Gson().fromJson("""
                                   {
                                     "modules":[{
                                       "path":":",
                                       "name":"root",
                                       "buildFile":"build.gradle",
                                       "dependencies":[],
                                       "plugins":[{
                                         "id":"example.plugin",
                                         "version":"1.0"
                                       }]
                                     }, {
                                       "path":":app",
                                       "parentPath":":",
                                       "name":"app",
                                       "buildFile":"app/build.gradle",
                                       "dependencies":[{
                                         "group":"example",
                                         "name":"library",
                                         "version":"1.0"
                                       }],
                                       "plugins":[]
                                     }, {
                                       "path":":other",
                                       "parentPath":":",
                                       "name":"other",
                                       "buildFile":"other/build.gradle",
                                       "dependencies":[{
                                         "group":"example",
                                         "name":"library",
                                         "version":"1.0"
                                       }],
                                       "plugins":[]
                                     }]
                                   }
                                   """, BuildSnapshot.class);
    }
}
