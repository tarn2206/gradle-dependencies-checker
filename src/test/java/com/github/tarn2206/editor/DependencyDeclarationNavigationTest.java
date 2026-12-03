package com.github.tarn2206.editor;

import java.util.List;

import com.github.tarn2206.tooling.Dependency;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiFile;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;

public class DependencyDeclarationNavigationTest extends BasePlatformTestCase {
    public void testNavigatesLiteralWithoutAnUpdateCheckOrChangingSource() {
        getProject().getService(DependencyUpdateHighlights.class).publish(getProject(), List.of());
        var source = """
                     dependencies {
                       implementation("example:library:1.0")
                     }
                     """;
        var file = myFixture.addFileToProject("build.gradle.kts", source);
        var targets = find(file);
        assertEquals(1, targets.size());
        assertTrue(getProject().getService(DependencyUpdateHighlights.class).getUpdates().isEmpty());
        assertNavigation(targets.getFirst(), file, "1.0");
        assertEquals(source, file.getText());
    }

    public void testDeduplicatesRepeatedReferencesToLocalVersion() {
        var file = myFixture.addFileToProject("build.gradle",
                                              """
                                              def v = '1.0'
                                              dependencies {
                                                implementation("example:library:$v");
                                                testImplementation("example:library:$v")
                                              }
                                              """);
        var targets = find(file);
        assertEquals(1, targets.size());
        assertNavigation(targets.getFirst(), file, "1.0");
    }

    public void testFindsPropertiesAndCustomCatalogDeclarationsAcrossFiles() {
        myFixture.addFileToProject("settings.gradle.kts",
                                   """
                                   dependencyResolutionManagement {
                                     versionCatalogs {
                                       create("tools") {
                                         from(files("versions/tools.toml"))
                                       }
                                     }
                                   }
                                   """);
        var properties = myFixture.addFileToProject("gradle.properties", "v=1.0\n");
        var catalog = myFixture.addFileToProject("versions/tools.toml",
                                                 """
                                                 [versions]
                                                 shared='1.0'
                                                 [libraries]
                                                 lib={module='example:library',version.ref='shared'}
                                                 """);
        var file = myFixture.addFileToProject("app/build.gradle.kts",
                                              """
                                              dependencies {
                                                implementation("example:library:$v");
                                                implementation(tools.lib)
                                              }
                                              """);
        var targets = find(file);
        assertEquals(2, targets.size());
        var propertyTarget = targets.stream().filter(target -> target.label.contains("gradle.properties")).findFirst()
                                    .orElseThrow();
        var catalogTarget = targets.stream().filter(target -> target.label.contains("tools.toml")).findFirst()
                                   .orElseThrow();
        assertNavigation(propertyTarget, properties, "1.0");
        assertNavigation(catalogTarget, catalog, "1.0");
    }

    public void testFindsRootExtraAndUsesCurrentUnsavedSource() {
        myFixture.addFileToProject("settings.gradle", "");
        var root = myFixture.addFileToProject("build.gradle", "ext.v = '1.0'");
        var child = myFixture.addFileToProject("app/build.gradle", """
                                                                   dependencies {
                                                                     implementation("example:library:$v")
                                                                   }
                                                                   """);
        assertNavigation(find(child).getFirst(), root, "1.0");
        var document = PsiDocumentManager.getInstance(getProject()).getDocument(root);
        assertNotNull(document);
        WriteCommandAction.runWriteCommandAction(getProject(), () -> document.setText("ext.v = '2.0'"));
        PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
        assertEmpty(find(child));
        var targets = DependencyDeclarationNavigation.findDeclarations(List.of(child), new Dependency("example", "library", "2.0"));
        assertEquals(1, targets.size());
        assertNavigation(targets.getFirst(), root, "2.0");
    }

    public void testHandlesPluginsAndIgnoresCommentsStringsAndOtherVersions() {
        var file = myFixture.addFileToProject("build.gradle.kts",
                                              """
                                              plugins {
                                                id("example.plugin") version "1.0";
                                                id("example.plugin") version "9.0";
                                                kotlin("jvm") version "2.0"
                                              }
                                              // id("example.plugin") version "1.0"
                                              val text = "id('example.plugin') version '1.0'"
                                              """);
        var targets = DependencyDeclarationNavigation.findDeclarations(List.of(file), Dependency.plugin("example.plugin", "1.0"));
        assertEquals(1, targets.size());
        assertNavigation(targets.getFirst(), file, "example.plugin");
        var kotlin = DependencyDeclarationNavigation.findDeclarations(List.of(file), Dependency.plugin("org.jetbrains.kotlin.jvm", "2.0"));
        assertEquals(1, kotlin.size());
        assertNavigation(kotlin.getFirst(), file, "jvm");
        var settings = myFixture.addFileToProject("settings.gradle", "pluginManagement { plugins { id 'example.plugin' version '1.0' } }");
        assertEquals(2, DependencyDeclarationNavigation.findDeclarations(List.of(file, settings), Dependency.plugin("example.plugin", "1.0"))
                                                       .size());
    }

    public void testDoesNotGuessUnknownExpressionsOrOtherModules() {
        var file = myFixture.addFileToProject("app/build.gradle", "dependencies { implementation(computedDependency()) }");
        myFixture.addFileToProject("other/build.gradle", "dependencies { implementation('example:library:1.0') }");
        assertEmpty(find(file));
    }

    private List<DependencyDeclarationNavigation.Target> find(PsiFile file) {
        return DependencyDeclarationNavigation.findDeclarations(List.of(file), new Dependency("example", "library", "1.0"));
    }

    private void assertNavigation(DependencyDeclarationNavigation.Target target, PsiFile file, String selected) {
        target.navigate();
        var editor = FileEditorManager.getInstance(getProject()).getSelectedTextEditor();
        assertNotNull(editor);
        assertSame(PsiDocumentManager.getInstance(getProject()).getDocument(file), editor.getDocument());
        assertEquals(selected, editor.getSelectionModel().getSelectedText());
    }
}
