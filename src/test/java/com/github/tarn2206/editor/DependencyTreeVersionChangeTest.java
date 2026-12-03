package com.github.tarn2206.editor;

import java.util.List;

import com.github.tarn2206.AppSettings;
import com.github.tarn2206.tooling.Dependency;
import com.intellij.openapi.actionSystem.IdeActions;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.util.Disposer;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiFile;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.util.ui.UIUtil;

public class DependencyTreeVersionChangeTest extends BasePlatformTestCase {
    private int invalidations;

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        var settings = AppSettings.getInstance();
        boolean previous = settings.isAutoRefresh();
        Disposer.register(getTestRootDisposable(), () -> settings.setAutoRefresh(previous));
        settings.setAutoRefresh(true);
        getProject().getMessageBus().connect(getTestRootDisposable())
                    .subscribe(DependencyUpdateRefresh.INVALIDATED, () -> invalidations++);
    }

    public void testLiteralChangeSavesRefreshesAndSupportsUndoRedo() {
        var file = myFixture.addFileToProject("build.gradle", "implementation 'example:library:1.0'");
        myFixture.configureFromExistingVirtualFile(file.getVirtualFile());
        var choice = choices(file).getFirst();
        assertEquals("Change to 2.0", choice.fix().getName());
        choice.fix().apply(getProject());
        assertEquals("implementation 'example:library:2.0'", file.getText());
        assertFalse(FileDocumentManager.getInstance().isDocumentUnsaved(myFixture.getEditor().getDocument()));
        assertEquals(1, invalidations);
        myFixture.performEditorAction(IdeActions.ACTION_UNDO);
        UIUtil.dispatchAllInvocationEvents();
        assertEquals("implementation 'example:library:1.0'", file.getText());
        assertEquals(2, invalidations);
        myFixture.performEditorAction(IdeActions.ACTION_REDO);
        UIUtil.dispatchAllInvocationEvents();
        assertEquals("implementation 'example:library:2.0'", file.getText());
        assertEquals(3, invalidations);
    }

    public void testChangesSharedCatalogDeclarationOnceWithoutChangingReferences() {
        myFixture.addFileToProject("settings.gradle.kts", "");
        var catalog = myFixture.addFileToProject("gradle/libs.versions.toml",
                                                 """
                                                 [versions]
                                                 v='1.0'
                                                 [libraries]
                                                 lib={module='example:library',version.ref='v'}
                                                 """);
        var source = "dependencies { implementation(libs.lib); testImplementation(libs.lib) }";
        var script = myFixture.addFileToProject("app/build.gradle.kts", source);
        var options = choices(script);
        assertEquals(1, options.size());
        options.getFirst().fix().apply(getProject());
        assertTrue(catalog.getText().contains("v='2.0'"));
        assertEquals(source, script.getText());
        assertEquals(1, invalidations);
    }

    public void testOffersSeparateDeclarationsAndOnlyChangesTheChosenOne() {
        myFixture.addFileToProject("settings.gradle", "");
        var properties = myFixture.addFileToProject("gradle.properties", "v=1.0\n");
        var root = myFixture.addFileToProject("build.gradle", "ext.other = '1.0'");
        var script = myFixture.addFileToProject("app/build.gradle",
                                                """
                                                implementation("example:library:$v");
                                                implementation("example:library:$other")
                                                """);
        var options = choices(script);
        assertEquals(2, options.size());
        options.stream().filter(option -> option.label().contains("gradle.properties")).findFirst().orElseThrow()
               .fix().apply(getProject());
        assertEquals("v=2.0\n", properties.getText());
        assertEquals("ext.other = '1.0'", root.getText());
        assertTrue(script.getText().contains("$v"));
    }

    public void testStaleChoiceDoesNotOverwriteManualEdit() {
        var file = myFixture.addFileToProject("build.gradle", """
                                                              def v = '1.0'
                                                              implementation("example:library:$v")
                                                              """);
        var choice = choices(file).getFirst();
        var manager = PsiDocumentManager.getInstance(getProject());
        var document = manager.getDocument(file);
        assertNotNull(document);
        WriteCommandAction.runWriteCommandAction(getProject(), () -> {
            document.replaceString(9, 12, "3.0");
            manager.commitAllDocuments();
        });
        choice.fix().apply(getProject());
        assertTrue(file.getText().contains("'3.0'"));
        assertEquals(0, invalidations);
    }

    public void testOnlyOffersSingleUsableVersionAndSkipsUnknownExpressions() {
        var dependency = dependency();
        assertEquals("2.0", DependencyTreeVersionChange.availableVersion(dependency));
        dependency.setLatestVersion("2.0, 3.0");
        assertNull(DependencyTreeVersionChange.availableVersion(dependency));
        dependency.setLatestVersion("2.0");
        dependency.setStatus("checking");
        assertNull(DependencyTreeVersionChange.availableVersion(dependency));
        dependency.setStatus(null);
        dependency.setError("failed");
        assertNull(DependencyTreeVersionChange.availableVersion(dependency));
        var script = myFixture.addFileToProject("build.gradle", "implementation(computedDependency())");
        assertEmpty(choices(script));
    }

    public void testChangesLiteralPluginVersionButNotPluginIdOrOtherVersion() {
        var file = myFixture.addFileToProject("build.gradle.kts", """
                                                                  plugins {
                                                                    kotlin("jvm") version "1.0";
                                                                    kotlin("jvm") version "9.0"
                                                                  }
                                                                  """);
        var dependency = Dependency.plugin("org.jetbrains.kotlin.jvm", "1.0");
        var options = DependencyTreeVersionChange.choices(List.of(file), dependency, "2.0");
        assertEquals(1, options.size());
        options.getFirst().fix().apply(getProject());
        assertEquals("""
                     plugins {
                       kotlin("jvm") version "2.0";
                       kotlin("jvm") version "9.0"
                     }
                     """, file.getText());
    }

    private List<DependencyTreeVersionChange.Choice> choices(PsiFile file) {
        return DependencyTreeVersionChange.choices(List.of(file), dependency(), "2.0");
    }

    private static Dependency dependency() {
        var dependency = new Dependency("example", "library", "1.0");
        dependency.setLatestVersion("2.0");
        return dependency;
    }
}
