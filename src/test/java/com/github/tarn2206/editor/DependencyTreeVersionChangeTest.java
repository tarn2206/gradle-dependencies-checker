package com.github.tarn2206.editor;

import java.util.List;

import com.github.tarn2206.AppSettings;
import com.github.tarn2206.tooling.Dependency;
import com.intellij.openapi.actionSystem.IdeActions;
import com.intellij.openapi.application.PathManager;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiFile;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.util.ui.UIUtil;

public class DependencyTreeVersionChangeTest extends BasePlatformTestCase {
    private int invalidations;

    public void testJacocoCatalogUpdatesOnlyVersionAndPreservesReferencesInBothDialects() {
        for (var dialect : List.of("gradle", "gradle.kts")) {
            var directory = dialect.replace('.', '-') + "/";
            myFixture.addFileToProject(directory + "settings." + dialect, "");
            var catalogSource = """
                                [versions]
                                coverage-tool = '0.8.11' # keep comment
                                unrelated = '0.8.11'
                                [libraries]
                                agent = { module = 'org.jacoco:org.jacoco.agent', version.ref = 'coverage-tool' }
                                """;
            var catalog = myFixture.addFileToProject(directory + "gradle/libs.versions.toml", catalogSource);
            var source = "jacoco { toolVersion = libs.versions.coverage.tool.get() }";
            var file = myFixture.addFileToProject(directory + "app/build." + dialect, source);
            var options = jacocoChoices(file);
            assertEquals(1, options.size());
            var choice = options.getFirst();
            assertEquals(catalog, choice.target().file());
            assertEquals("0.8.11", choice.target().expected());
            var consumers = SharedVersionPreview.consumers(List.of(file, catalog), choice.target());
            assertEquals(2, consumers.size());
            assertTrue(consumers.stream().anyMatch(value -> value.contains("org.jacoco:org.jacoco.core")));
            assertTrue(consumers.stream().anyMatch(value -> value.contains("org.jacoco:org.jacoco.agent")));
            choice.fix().apply(getProject());
            assertEquals(catalogSource.replace("coverage-tool = '0.8.11'", "coverage-tool = '0.8.12'"), catalog.getText());
            assertEquals(source, file.getText());
        }
    }

    public void testJacocoCustomCatalogAndRenamedDefaultResolveToCorrectFiles() {
        myFixture.addFileToProject("settings.gradle.kts", """
                dependencyResolutionManagement {
                    defaultLibrariesExtensionName = "deps"
                    versionCatalogs { create("tools") { from(files("gradle/tools.toml")) } }
                }
                """);
        var defaults = myFixture.addFileToProject("gradle/libs.versions.toml", "[versions]\njacoco='0.8.11'\n");
        var custom = myFixture.addFileToProject("gradle/tools.toml", "[versions]\njacoco='0.8.11'\n");
        var file = myFixture.addFileToProject("build.gradle.kts", """
                jacoco { toolVersion = tools.versions.jacoco.get() }
                subprojects { jacoco { toolVersion = deps.versions.jacoco.get() } }
                """);
        var options = jacocoChoices(file);
        assertEquals(2, options.size());
        options.stream().filter(option -> option.target().file().equals(custom)).findFirst().orElseThrow().fix().apply(getProject());
        assertEquals("[versions]\njacoco='0.8.12'\n", custom.getText());
        assertEquals("[versions]\njacoco='0.8.11'\n", defaults.getText());
        assertTrue(file.getText().contains("tools.versions.jacoco.get()"));
    }

    public void testChangesJacocoLiteralInGroovyAndKotlinAndSupportsUndo() {
        VfsRootAccess.allowRootAccess(getTestRootDisposable(), PathManager.getPluginsPath());
        for (var name : List.of("build.gradle", "build.gradle.kts")) {
            var source = """
                         plugins { id("jacoco") }
                         jacoco { toolVersion = "0.8.11" }
                         other { toolVersion = "0.8.11" }
                         """;
            var file = myFixture.addFileToProject(name, source);
            myFixture.configureFromExistingVirtualFile(file.getVirtualFile());
            var options = jacocoChoices(file);
            assertEquals(1, options.size());
            options.getFirst().fix().apply(getProject());
            assertEquals(source.replace("jacoco { toolVersion = \"0.8.11\"", "jacoco { toolVersion = \"0.8.12\""), file.getText());
            assertFalse(FileDocumentManager.getInstance().isDocumentUnsaved(myFixture.getEditor().getDocument()));
            myFixture.performEditorAction(IdeActions.ACTION_UNDO);
            UIUtil.dispatchAllInvocationEvents();
            assertEquals(source, file.getText());
        }
    }

    public void testJacocoUpdatesLocalVariableAndPreviewsSharedConsumers() {
        var file = myFixture.addFileToProject("build.gradle.kts", """
                val coverageVersion = "0.8.11"
                jacoco { toolVersion = coverageVersion }
                dependencies { implementation("example:library:$coverageVersion") }
                """);
        var options = jacocoChoices(file);
        assertEquals(1, options.size());
        var consumers = SharedVersionPreview.consumers(List.of(file), options.getFirst().target());
        assertEquals(2, consumers.size());
        assertTrue(consumers.stream().anyMatch(value -> value.contains("org.jacoco:org.jacoco.core")));
        options.getFirst().fix().apply(getProject());
        assertTrue(file.getText().contains("val coverageVersion = \"0.8.12\""));
        assertTrue(file.getText().contains("toolVersion = coverageVersion"));
    }

    public void testJacocoUpdatesSharedPropertyAndOnlySelectedModuleVersion() {
        myFixture.addFileToProject("settings.gradle", "");
        var properties = myFixture.addFileToProject("gradle.properties", "coverageVersion=0.8.11\n");
        var first = myFixture.addFileToProject("one/build.gradle", "jacoco { toolVersion = \"$coverageVersion\" }");
        var second = myFixture.addFileToProject("two/build.gradle", "jacoco { toolVersion = '0.8.10' }");
        assertEmpty(jacocoChoices(second));
        var options = jacocoChoices(first);
        assertEquals(1, options.size());
        options.getFirst().fix().apply(getProject());
        assertEquals("coverageVersion=0.8.12\n", properties.getText());
        assertTrue(first.getText().contains("$coverageVersion"));
        assertTrue(second.getText().contains("'0.8.10'"));
    }

    public void testJacocoSkipsCommentsUnrelatedToolsComputedExpressionsAndDefault() {
        var file = myFixture.addFileToProject("build.gradle", """
                plugins { id 'jacoco' }
                // jacoco { toolVersion = '0.8.11' }
                def example = "jacoco { toolVersion = '0.8.11' }"
                other { toolVersion = '0.8.11' }
                jacoco {
                    val toolVersion = "0.8.11"
                    nested { toolVersion = '0.8.11' }
                    toolVersion = '0.8.11' + suffix
                    toolVersion = '0.8.11'
                        + suffix
                    toolVersion = lookupVersion()
                }
                """);
        assertEmpty(jacocoChoices(file));
    }

    public void testJacocoDirectAssignmentStaleChoiceDoesNotOverwriteEdit() {
        var file = myFixture.addFileToProject("build.gradle", "jacoco.toolVersion = '0.8.11'");
        var choice = jacocoChoices(file).getFirst();
        var manager = PsiDocumentManager.getInstance(getProject());
        var document = manager.getDocument(file);
        assertNotNull(document);
        WriteCommandAction.runWriteCommandAction(getProject(), () -> {
            int start = document.getText().indexOf("0.8.11");
            document.replaceString(start, start + 6, "0.8.13");
            manager.commitAllDocuments();
        });
        choice.fix().apply(getProject());
        assertEquals("jacoco.toolVersion = '0.8.13'", file.getText());
        assertEquals(0, invalidations);
    }

    private List<DependencyTreeVersionChange.Choice> jacocoChoices(PsiFile file) {
        var dependency = new Dependency("org.jacoco", "org.jacoco.core", "0.8.11");
        dependency.setPluginId("jacoco");
        return DependencyTreeVersionChange.choices(List.of(file), dependency, "0.8.12");
    }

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
