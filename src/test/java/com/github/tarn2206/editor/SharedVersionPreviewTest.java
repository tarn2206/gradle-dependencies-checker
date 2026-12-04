package com.github.tarn2206.editor;

import java.util.List;

import com.github.tarn2206.AppSettings;
import com.github.tarn2206.tooling.Dependency;
import com.intellij.openapi.application.impl.NonBlockingReadActionImpl;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.util.Disposer;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.util.PsiModificationTracker;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.util.ui.UIUtil;

public class SharedVersionPreviewTest extends BasePlatformTestCase {
    @Override
    protected void setUp() throws Exception {
        super.setUp();
        var settings = AppSettings.getInstance();
        var previewImpact = settings.isPreviewImpact();
        Disposer.register(getTestRootDisposable(), () -> settings.setPreviewImpact(previewImpact));
        settings.setPreviewImpact(true);
    }

    public void testDisabledPreviewAppliesSharedVersionImmediately() {
        AppSettings.getInstance().setPreviewImpact(false);
        var file = myFixture.addFileToProject("build.gradle", """
                                                              def v='1.0'
                                                              implementation "immediately:first:$v"
                                                              implementation "immediately:second:$v"
                                                              """);
        var choice = DependencyTreeVersionChange.choices(List.of(file), new Dependency("immediately", "first", "1.0"), "2.0")
                                                .getFirst();
        SharedVersionPreview.show(getProject(), choice);
        assertTrue(file.getText().contains("def v='2.0'"));
    }

    public void testBackgroundPreviewAcceptsCoalescingKeyAndPreservesStaleSource() {
        var file = myFixture.addFileToProject("build.gradle", "implementation 'example:first:1.0'");
        var choice = DependencyTreeVersionChange.choices(List.of(file), new Dependency("example", "first", "1.0"), "2.0").getFirst();
        var document = PsiDocumentManager.getInstance(getProject()).getDocument(file);
        assertNotNull(document);
        WriteCommandAction.runWriteCommandAction(getProject(), () -> document.setText("implementation 'example:first:9.0'"));
        PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
        SharedVersionPreview.show(getProject(), choice);
        NonBlockingReadActionImpl.waitForAsyncTaskCompletion();
        UIUtil.dispatchAllInvocationEvents();
        assertEquals("implementation 'example:first:9.0'", file.getText());
    }

    public void testCatalogIncludesLibraryAndPluginWithoutAvailableUpdatesOrUsage() {
        var catalog = myFixture.addFileToProject("gradle/libs.versions.toml", """
                                                                              [versions]
                                                                              shared='1.0'
                                                                              separate='1.0'
                                                                              [libraries]
                                                                              first={module='example:first',version.ref='shared'}
                                                                              second={module='example:second',version.ref='shared'}
                                                                              unrelated={module='example:unrelated',version.ref='separate'}
                                                                              [plugins]
                                                                              tool={id='example.tool',version.ref='shared'}
                                                                              """);
        var build = myFixture.addFileToProject("build.gradle.kts", "dependencies { implementation(libs.first) }");
        var choice = DependencyTreeVersionChange.choices(List.of(build), new Dependency("example", "first", "1.0"), "2.0").getFirst();
        var consumers = SharedVersionPreview.consumers(List.of(build, catalog), choice.target());
        assertEquals(3, consumers.size());
        assertTrue(consumers.stream().anyMatch(item -> item.contains("example:first")));
        assertTrue(consumers.stream().anyMatch(item -> item.contains("example:second")));
        assertTrue(consumers.stream().anyMatch(item -> item.contains("example.tool")));
        assertFalse(consumers.stream().anyMatch(item -> item.contains("unrelated")));
        assertTrue(consumers.stream().allMatch(item -> item.endsWith("2.0")));
        assertTrue(catalog.getText().contains("shared='1.0'"));
    }

    public void testRootPropertyIncludesOtherModulesButNotShadowedOrEqualLiteralVersions() {
        myFixture.addFileToProject("settings.gradle", "");
        var properties = myFixture.addFileToProject("gradle.properties", "v=1.0");
        var first = myFixture.addFileToProject("a/build.gradle", """
                                                                 implementation "example:first:$v"
                                                                 """);
        var second = myFixture.addFileToProject("b/build.gradle", """
                                                                  implementation "example:second:$v"
                                                                  testImplementation "example:second:$v"
                                                                  implementation 'example:literal:1.0'
                                                                  // implementation "example:comment:$v"
                                                                  """);
        var shadowed = myFixture.addFileToProject("c/build.gradle", """
                                                                    def v='1.0';
                                                                    implementation "example:shadowed:$v"
                                                                    """);
        var choice = DependencyTreeVersionChange.choices(List.of(first), new Dependency("example", "first", "1.0"), "2.0").getFirst();
        var consumers = SharedVersionPreview.consumers(List.of(first, second, shadowed, properties), choice.target());
        assertEquals(2, consumers.size());
        assertTrue(consumers.stream().anyMatch(item -> item.contains("example:first")));
        assertTrue(consumers.stream().anyMatch(item -> item.contains("example:second")));
    }

    public void testLocalSharedVariableAndStalePreview() {
        var file = myFixture.addFileToProject("build.gradle", """
                                                              def v='1.0'
                                                              implementation "preview:first:$v"
                                                              implementation "preview:second:$v"
                                                              """);
        var choice = DependencyTreeVersionChange.choices(List.of(file), new Dependency("preview", "first", "1.0"), "2.0").getFirst();
        assertEquals(2, SharedVersionPreview.consumers(List.of(file), choice.target()).size());
        var modification = PsiModificationTracker.getInstance(getProject()).getModificationCount();
        assertTrue(SharedVersionPreview.isCurrent(getProject(), modification));
        var document = PsiDocumentManager.getInstance(getProject()).getDocument(file);
        assertNotNull(document);
        WriteCommandAction.runWriteCommandAction(getProject(), () -> document.setText("def v='9.0'"));
        assertFalse(SharedVersionPreview.isCurrent(getProject(), modification));
        PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
        assertFalse(SharedVersionPreview.isCurrent(getProject(), modification));
        choice.fix().apply(getProject());
        assertEquals("def v='9.0'", file.getText());
    }
}
