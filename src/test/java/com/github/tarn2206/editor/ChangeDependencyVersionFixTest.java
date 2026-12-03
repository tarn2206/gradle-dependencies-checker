package com.github.tarn2206.editor;

import java.util.List;
import java.util.stream.Stream;

import com.github.tarn2206.AppSettings;
import com.github.tarn2206.tooling.Dependency;
import com.intellij.codeInspection.InspectionManager;
import com.intellij.codeInspection.LocalInspectionEP;
import com.intellij.codeInspection.ProblemDescriptor;
import com.intellij.codeInspection.ProblemsHolder;
import com.intellij.codeInspection.ex.LocalInspectionToolWrapper;
import com.intellij.openapi.actionSystem.IdeActions;
import com.intellij.openapi.application.PathManager;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.ui.TestDialogManager;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiFile;
import com.intellij.testFramework.InspectionsKt;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.util.ui.UIUtil;

import static org.junit.Assert.assertNotEquals;

public class ChangeDependencyVersionFixTest extends BasePlatformTestCase {
    private int invalidations;

    public void testUpdateAllFromEditorAndUndoInOneStep() {
        publishTwoUpdates();
        VfsRootAccess.allowRootAccess(getTestRootDisposable(), PathManager.getPluginsPath());
        var extension = LocalInspectionEP.LOCAL_INSPECTION.getExtensionList().stream()
                                                          .filter(ep -> "GradleDependencyUpdate".equals(ep.getShortName()))
                                                          .findFirst().orElseThrow();
        InspectionsKt.enableInspectionTool(getProject(), new LocalInspectionToolWrapper(extension), getTestRootDisposable());
        var original = "dependencies { implementation 'example:library:1.0'; implementation 'example:other:1.0' }";
        myFixture.configureByText("build.gradle", original.replace("library:1.0", "library:<caret>1.0"));
        myFixture.launchAction(myFixture.findSingleIntention(ChangeDependencyVersionFix.UPDATE_ALL));
        assertEquals(1, invalidations);
        assertTrue(getProject().getService(DependencyUpdateHighlights.class).getUpdates().isEmpty());
        myFixture.checkResult(original.replace("library:1.0", "library:2.0").replace("other:1.0", "other:3.0"));
        myFixture.performEditorAction(IdeActions.ACTION_UNDO);
        UIUtil.dispatchAllInvocationEvents();
        myFixture.checkResult(original);
        assertEquals(2, invalidations);
        assertFalse(FileDocumentManager.getInstance().isDocumentUnsaved(myFixture.getEditor().getDocument()));
        myFixture.performEditorAction(IdeActions.ACTION_REDO);
        UIUtil.dispatchAllInvocationEvents();
        myFixture.checkResult(original.replace("library:1.0", "library:2.0").replace("other:1.0", "other:3.0"));
        assertEquals(3, invalidations);
        assertFalse(FileDocumentManager.getInstance().isDocumentUnsaved(myFixture.getEditor().getDocument()));
    }

    public void testUpdateAllResolvesCatalogAndPropertiesButLeavesUnusedLibraries() {
        publishTwoUpdates();
        myFixture.addFileToProject("settings.gradle.kts", "");
        var properties = myFixture.addFileToProject("gradle.properties", "libraryVersion=1.0\n");
        var catalog = myFixture.addFileToProject("gradle/libs.versions.toml", """
                                                                              [libraries]
                                                                              other = "example:other:1.0"
                                                                              unused = "example:library:1.0"
                                                                              """);
        var script = myFixture.addFileToProject("app/build.gradle.kts", """
                                                                        dependencies {
                                                                            implementation("example:library:$libraryVersion")
                                                                            implementation(libs.other)
                                                                            testImplementation(libs.other)
                                                                        }
                                                                        """);
        var before = script.getText();
        myFixture.configureFromExistingVirtualFile(catalog.getVirtualFile());
        TestDialogManager.setTestDialog(message -> {
            assertTrue(message, message.contains(ChangeDependencyVersionFix.UPDATE_ALL));
            return Messages.OK;
        }, getTestRootDisposable());
        applyAll(firstProblem(script));
        assertEquals(1, invalidations);
        assertFalse(FileDocumentManager.getInstance().isDocumentUnsaved(PsiDocumentManager.getInstance(getProject())
                                                                                          .getDocument(properties)));
        assertFalse(FileDocumentManager.getInstance().isDocumentUnsaved(PsiDocumentManager.getInstance(getProject())
                                                                                          .getDocument(catalog)));
        assertEquals("libraryVersion=2.0\n", properties.getText());
        assertTrue(catalog.getText().contains("other = \"example:other:3.0\""));
        assertTrue(catalog.getText().contains("unused = \"example:library:1.0\""));
        assertEquals(before, script.getText());
        myFixture.performEditorAction(IdeActions.ACTION_UNDO);
        UIUtil.dispatchAllInvocationEvents();
        assertEquals(2, invalidations);
        assertEquals("libraryVersion=1.0\n", properties.getText());
        assertTrue(catalog.getText().contains("other = \"example:other:1.0\""));
        assertFalse(FileDocumentManager.getInstance().isDocumentUnsaved(PsiDocumentManager.getInstance(getProject())
                                                                                          .getDocument(properties)));
        assertFalse(FileDocumentManager.getInstance().isDocumentUnsaved(PsiDocumentManager.getInstance(getProject())
                                                                                          .getDocument(catalog)));
        myFixture.performEditorAction(IdeActions.ACTION_REDO);
        UIUtil.dispatchAllInvocationEvents();
        assertEquals(3, invalidations);
        assertEquals("libraryVersion=2.0\n", properties.getText());
        assertTrue(catalog.getText().contains("other = \"example:other:3.0\""));
        assertEquals(before, script.getText());
    }

    public void testUpdateAllCatalogDeduplicatesAliasAndVersionWarnings() {
        publishTwoUpdates();
        var file = myFixture.addFileToProject("libs.versions.toml", """
                                                                    [versions]
                                                                    shared = "1.0"
                                                                    [libraries]
                                                                    lib = { module = "example:library", version.ref = "shared" }
                                                                    libAgain = { module = "example:library", version.ref = "shared" }
                                                                    other = "example:other:1.0"
                                                                    """);
        applyAll(firstProblem(file));
        assertTrue(file.getText().contains("shared = \"2.0\""));
        assertTrue(file.getText().contains("example:other:3.0"));
    }

    public void testConflictingSharedVersionDoesNotOfferUpdateAll() {
        publishTwoUpdates();
        var file = myFixture.addFileToProject("build.gradle.kts", """
                                                                  val shared = "1.0"
                                                                  implementation("example:library:$shared")
                                                                  implementation("example:other:$shared")
                                                                  """);
        var holder = new ProblemsHolder(InspectionManager.getInstance(getProject()), file, true);
        file.accept(new DependencyUpdateInspection().buildVisitor(holder, true));
        for (var problem : holder.getResults()) {
            if (problem.getFixes() == null) continue;
            for (var fix : problem.getFixes()) assertNotEquals(ChangeDependencyVersionFix.UPDATE_ALL, fix.getName());
        }
    }

    public void testStaleBulkActionDoesNotPartiallyApply() {
        publishTwoUpdates();
        var file = myFixture.addFileToProject("build.gradle", "implementation 'example:library:1.0'\nimplementation 'example:other:1.0'");
        var problem = firstProblem(file);
        var manager = PsiDocumentManager.getInstance(getProject());
        WriteCommandAction.runWriteCommandAction(getProject(), () -> {
            var document = manager.getDocument(file);
            int offset = document.getText().lastIndexOf("1.0");
            document.replaceString(offset, offset + 3, "4.0");
            manager.commitAllDocuments();
        });
        var before = file.getText();
        applyAll(problem);
        assertEquals(before, file.getText());
        assertEquals(0, invalidations);
    }

    private void publishTwoUpdates() {
        var first = new Dependency("example", "library", "1.0");
        first.setLatestVersion("2.0");
        var second = new Dependency("example", "other", "1.0");
        second.setLatestVersion("3.0");
        getProject().getService(DependencyUpdateHighlights.class).publish(getProject(), List.of(first, second));
    }

    private void applyAll(ProblemDescriptor problem) {
        assertNotNull(problem.getFixes());
        for (var fix : problem.getFixes()) {
            if (ChangeDependencyVersionFix.UPDATE_ALL.equals(fix.getName())) {
                fix.applyFix(getProject(), problem);
                return;
            }
        }
        fail("Missing update-all action");
    }

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        var settings = AppSettings.getInstance();
        boolean previous = settings.isAutoRefresh();
        Disposer.register(getTestRootDisposable(), () -> settings.setAutoRefresh(previous));
        settings.setAutoRefresh(true);
        invalidations = 0;
        getProject().getMessageBus().connect(getTestRootDisposable()).subscribe(
                DependencyUpdateRefresh.INVALIDATED, () -> invalidations++);
        VfsRootAccess.allowRootAccess(getTestRootDisposable(), PathManager.getPluginsPath());
        var dependency = new Dependency("example", "library", "1.0");
        dependency.setLatestVersion("2.0");
        getProject().getService(DependencyUpdateHighlights.class).publish(getProject(), List.of(dependency));
    }

    public void testTooltipActionUpdatesLiteralAndSupportsUndo() {
        VfsRootAccess.allowRootAccess(getTestRootDisposable(), PathManager.getPluginsPath());
        var extension = LocalInspectionEP.LOCAL_INSPECTION.getExtensionList().stream()
                                                          .filter(ep -> "GradleDependencyUpdate".equals(ep.getShortName()))
                                                          .findFirst().orElseThrow();
        InspectionsKt.enableInspectionTool(getProject(), new LocalInspectionToolWrapper(extension), getTestRootDisposable());
        myFixture.configureByText("build.gradle", "dependencies { implementation 'example:library:<caret>1.0' }");
        myFixture.launchAction(myFixture.findSingleIntention("Change to 2.0"));
        assertEquals(1, invalidations);
        assertTrue(getProject().getService(DependencyUpdateHighlights.class).getUpdates().isEmpty());
        myFixture.checkResult("dependencies { implementation 'example:library:2.0' }");
        myFixture.performEditorAction(IdeActions.ACTION_UNDO);
        UIUtil.dispatchAllInvocationEvents();
        myFixture.checkResult("dependencies { implementation 'example:library:1.0' }");
        assertEquals(2, invalidations);
        assertFalse(FileDocumentManager.getInstance().isDocumentUnsaved(myFixture.getEditor().getDocument()));
        myFixture.performEditorAction(IdeActions.ACTION_REDO);
        UIUtil.dispatchAllInvocationEvents();
        myFixture.checkResult("dependencies { implementation 'example:library:2.0' }");
        assertEquals(3, invalidations);
        assertFalse(FileDocumentManager.getInstance().isDocumentUnsaved(myFixture.getEditor().getDocument()));
    }

    public void testDisabledAutoRefreshStillAllowsEditUndoAndRedo() {
        AppSettings.getInstance().setAutoRefresh(false);
        var file = myFixture.addFileToProject("build.gradle", "implementation 'example:library:1.0'");
        myFixture.configureFromExistingVirtualFile(file.getVirtualFile());
        apply(firstProblem(file));
        assertEquals("implementation 'example:library:2.0'", file.getText());
        UIUtil.dispatchAllInvocationEvents();
        assertEquals(0, invalidations);
        myFixture.performEditorAction(IdeActions.ACTION_UNDO);
        UIUtil.dispatchAllInvocationEvents();
        assertEquals("implementation 'example:library:1.0'", file.getText());
        assertEquals(0, invalidations);
        myFixture.performEditorAction(IdeActions.ACTION_REDO);
        UIUtil.dispatchAllInvocationEvents();
        assertEquals("implementation 'example:library:2.0'", file.getText());
        assertEquals(0, invalidations);
    }

    public void testUpdatesLocalVariableWithoutReplacingReference() {
        var file = myFixture.addFileToProject("build.gradle.kts", """
                                                                  val libraryVersion = "1.0"
                                                                  dependencies { implementation("example:library:$libraryVersion") }
                                                                  """);
        navigate(firstProblem(file), file);
        apply(versionProblem(file));
        assertTrue(file.getText().contains("val libraryVersion = \"2.0\""));
        assertTrue(file.getText().contains("example:library:$libraryVersion"));
    }

    public void testNavigatesToPropertyInAnotherFileWithoutChangingIt() {
        myFixture.addFileToProject("settings.gradle", "");
        var properties = myFixture.addFileToProject("gradle.properties", "libraryVersion = 1.0  \nother=unchanged\n");
        var file = myFixture.addFileToProject("app/build.gradle", "implementation(\"example:library:$libraryVersion\")");
        navigate(firstProblem(file), properties);
        assertEquals("libraryVersion = 1.0  \nother=unchanged\n", properties.getText());
        assertTrue(file.getText().contains("$libraryVersion"));
    }

    public void testUpdatesCustomCatalogReferenceFromBuildScript() {
        myFixture.addFileToProject("settings.gradle.kts", """
                                                          dependencyResolutionManagement {
                                                              versionCatalogs { create("deps") { from(files("gradle/custom.toml")) } }
                                                          }
                                                          """);
        var catalog = myFixture.addFileToProject("gradle/custom.toml", """
                                                                       [versions]
                                                                       shared = "1.0"
                                                                       [libraries]
                                                                       lib = { module = "example:library", version.ref = "shared" }
                                                                       """);
        var file = myFixture.addFileToProject("build.gradle.kts", "dependencies { implementation(deps.lib) }");
        navigate(firstProblem(file), catalog);
        apply(versionProblem(catalog));
        assertTrue(catalog.getText().contains("shared = \"2.0\""));
        assertTrue(catalog.getText().contains("version.ref = \"shared\""));
        assertEquals("dependencies { implementation(deps.lib) }", file.getText());
    }

    public void testCatalogShorthandKeepsCoordinate() {
        var file = myFixture.addFileToProject("libs.versions.toml", "[libraries]\nlib = 'example:library:1.0'\n");
        navigate(firstProblem(file), file);
        apply(versionProblem(file));
        assertEquals("[libraries]\nlib = 'example:library:2.0'\n", file.getText());
    }

    public void testStaleActionDoesNotOverwriteManualVersionEdit() {
        var file = myFixture.addFileToProject("build.gradle", "implementation 'example:library:1.0'");
        var problem = firstProblem(file);
        var manager = PsiDocumentManager.getInstance(getProject());
        WriteCommandAction.runWriteCommandAction(getProject(), () -> {
            var document = manager.getDocument(file);
            int offset = document.getText().indexOf("1.0");
            document.replaceString(offset, offset + 3, "3.0");
            manager.commitAllDocuments();
        });
        apply(problem);
        assertEquals("implementation 'example:library:3.0'", file.getText());
        assertEquals(0, invalidations);
    }

    public void testDoesNotOfferSummaryAsVersion() {
        var dependency = new Dependency("example", "library", "1.0");
        dependency.setLatestVersion("2.0, 3.0");
        getProject().getService(DependencyUpdateHighlights.class).publish(getProject(), List.of(dependency));
        var file = myFixture.addFileToProject("build.gradle", "implementation 'example:library:1.0'");
        var fixes = firstProblem(file).getFixes();
        assertTrue(fixes == null || fixes.length == 0);
    }

    private ProblemDescriptor firstProblem(PsiFile file) {
        var holder = new ProblemsHolder(InspectionManager.getInstance(getProject()), file, true);
        file.accept(new DependencyUpdateInspection().buildVisitor(holder, true));
        assertFalse(holder.getResults().isEmpty());
        return holder.getResults().getFirst();
    }

    private ProblemDescriptor versionProblem(PsiFile file) {
        var holder = new ProblemsHolder(InspectionManager.getInstance(getProject()), file, true);
        file.accept(new DependencyUpdateInspection().buildVisitor(holder, true));
        return holder.getResults().stream().filter(problem -> problem.getFixes() != null
                                                              && Stream.of(problem.getFixes())
                                                                       .anyMatch(fix -> fix.getName().equals("Change to 2.0")))
                     .findFirst().orElseThrow();
    }

    private void navigate(ProblemDescriptor problem, PsiFile target) {
        assertNotNull(problem.getFixes());
        assertEquals(1, problem.getFixes().length);
        var fix = problem.getFixes()[0];
        assertEquals(GoToVersionDeclarationFix.FAMILY_NAME, fix.getName());
        var before = target.getText();
        int invalidationsBefore = invalidations;
        fix.applyFix(getProject(), problem);
        assertEquals(invalidationsBefore, invalidations);
        var editor = FileEditorManager.getInstance(getProject()).getSelectedTextEditor();
        assertNotNull(editor);
        assertSame(PsiDocumentManager.getInstance(getProject()).getDocument(target), editor.getDocument());
        assertEquals("1.0", editor.getSelectionModel().getSelectedText());
        assertEquals(before, target.getText());
    }

    private void apply(ProblemDescriptor problem) {
        var fixes = problem.getFixes();
        assertNotNull(fixes);
        assertEquals(1, fixes.length);
        assertEquals("Change to 2.0", fixes[0].getName());
        fixes[0].applyFix(getProject(), problem);
    }
}
