package com.github.tarn2206.editor;

import java.util.List;

import com.github.tarn2206.tooling.Dependency;
import com.intellij.codeInsight.daemon.impl.HighlightInfo;
import com.intellij.codeInsight.daemon.impl.analysis.HighlightingLevelManager;
import com.intellij.codeInspection.InspectionManager;
import com.intellij.codeInspection.LocalInspectionEP;
import com.intellij.codeInspection.ProblemsHolder;
import com.intellij.codeInspection.ex.LocalInspectionToolWrapper;
import com.intellij.openapi.application.PathManager;
import com.intellij.openapi.editor.markup.EffectType;
import com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess;
import com.intellij.profile.codeInspection.ProjectInspectionProfileManager;
import com.intellij.psi.PsiFile;
import com.intellij.testFramework.InspectionsKt;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;

public class DependencyUpdateInspectionTest extends BasePlatformTestCase {
    public void testJacocoCatalogVersionHighlightsActualUsageAndQuickFixChangesToml() {
        VfsRootAccess.allowRootAccess(getTestRootDisposable(), PathManager.getPluginsPath());
        var dependency = new Dependency("org.jacoco", "org.jacoco.core", "0.8.11");
        dependency.setLatestVersion("0.8.12");
        var highlights = getProject().getService(DependencyUpdateHighlights.class);
        highlights.publish(getProject(), List.of(dependency));
        myFixture.addFileToProject("settings.gradle.kts", "");
        var text = "[versions]\ncoverage = '0.8.11'\njacocoUnused = '0.8.11'\n";
        var catalog = myFixture.addFileToProject("gradle/libs.versions.toml", text);
        var scriptText = "jacoco { toolVersion = libs.versions.coverage.get() }";
        var script = myFixture.addFileToProject("app/build.gradle.kts", scriptText);
        myFixture.addFileToProject("other/build.gradle", scriptText);
        var problems = inspect(catalog).getResults();
        assertEquals(1, problems.size());
        var problem = problems.getFirst();
        assertEquals(text.indexOf("0.8.11"), problem.getTextRangeInElement().getStartOffset());
        assertEquals("0.8.11", problem.getTextRangeInElement().substring(text));
        assertTrue(problem.getDescriptionTemplate().contains("org.jacoco:org.jacoco.core"));
        myFixture.enableInspections(new DependencyUpdateInspection());
        myFixture.configureFromExistingVirtualFile(catalog.getVirtualFile());
        var warnings = myFixture.doHighlighting().stream()
                                .filter(info -> info.getDescription() != null
                                                && info.getDescription().contains("org.jacoco:org.jacoco.core"))
                                .toList();
        assertEquals(1, warnings.size());
        assertEquals(text.indexOf("0.8.11"), warnings.getFirst().getStartOffset());
        var attr = warnings.getFirst().getTextAttributes(catalog, myFixture.getEditor().getColorsScheme());
        assertNotNull(attr);
        assertEquals(EffectType.WAVE_UNDERSCORE, attr.getEffectType());
        var fixes = problem.getFixes();
        assertNotNull(fixes);
        assertInstanceOf(fixes[0], ChangeDependencyVersionFix.class).apply(getProject());
        assertEquals(text.replace("coverage = '0.8.11'", "coverage = '0.8.12'"), catalog.getText());
        assertEquals(scriptText, script.getText());
        assertFalse(inspect(catalog).hasResults());
        highlights.publish(getProject(), List.of());
        assertFalse(inspect(catalog).hasResults());
    }

    public void testJacocoCustomCatalogHighlightDoesNotLeakAcrossIncludedBuilds() {
        var dependency = new Dependency("org.jacoco", "org.jacoco.core", "0.8.11");
        dependency.setLatestVersion("0.8.12");
        getProject().getService(DependencyUpdateHighlights.class).publish(getProject(), List.of(dependency));
        myFixture.addFileToProject("settings.gradle.kts", """
                dependencyResolutionManagement {
                    versionCatalogs { create("tools") { from(files("gradle/tools.toml")) } }
                }
                """);
        var text = "[versions]\ncoverage-tool='0.8.11'\n";
        var custom = myFixture.addFileToProject("gradle/tools.toml", text);
        var unused = myFixture.addFileToProject("gradle/libs.versions.toml", text);
        myFixture.addFileToProject("build.gradle.kts", "jacoco { toolVersion = tools.versions.coverage.tool.get() }");
        myFixture.addFileToProject("included/settings.gradle", "");
        var included = myFixture.addFileToProject("included/gradle/libs.versions.toml", text);
        myFixture.addFileToProject("included/build.gradle", "// jacoco { toolVersion = libs.versions.coverage.tool.get() }");
        assertEquals(1, inspect(custom).getResults().size());
        assertFalse(inspect(unused).hasResults());
        assertFalse(inspect(included).hasResults());
    }

    public void testJacocoToolVersionOffersEditorQuickFix() {
        var dependency = new Dependency("org.jacoco", "org.jacoco.core", "0.8.11");
        dependency.setPluginId("jacoco");
        dependency.setLatestVersion("0.8.12");
        getProject().getService(DependencyUpdateHighlights.class).publish(getProject(), List.of(dependency));
        var file = myFixture.addFileToProject("build.gradle.kts", "jacoco { toolVersion = \"0.8.11\" }");
        var results = inspect(file).getResults();
        assertEquals(1, results.size());
        var problem = results.getFirst();
        var fixes = problem.getFixes();
        assertNotNull(fixes);
        assertEquals("Change to 0.8.12", fixes[0].getName());
        assertInstanceOf(fixes[0], ChangeDependencyVersionFix.class).apply(getProject());
        assertEquals("jacoco { toolVersion = \"0.8.12\" }", file.getText());
    }

    public void testPropertiesWithManyBlankLinesAndLineBoundaries() {
        var dependency = new Dependency("example", "library", "1.0");
        dependency.setLatestVersion("2.0");
        getProject().getService(DependencyUpdateHighlights.class).publish(getProject(), List.of(dependency));
        for (var newline : List.of("\n", "\r\n")) {
            var prefix = newline.length() + "/";
            myFixture.addFileToProject(prefix + "settings.gradle", "");
            myFixture.addFileToProject(prefix + "gradle.properties",
                                       newline.repeat(20_000) + " \tversion =\t1.0  " + newline
                                       + "empty=" + newline + "broken" + newline + "=1.0" + newline);
            var script = myFixture.addFileToProject(prefix + "build.gradle",
                                                    "dependencies { implementation(\"example:library:$version\"); "
                                                    + "implementation(\"example:library:$broken\") }");
            assertEquals(1, inspect(script).getResults().size());
        }
    }

    public void testDaemonHighlightsRegisteredInspection() {
        VfsRootAccess.allowRootAccess(getTestRootDisposable(), PathManager.getPluginsPath());
        var dependency = new Dependency("example", "library", "1.0");
        dependency.setLatestVersion("2.0");
        getProject().getService(DependencyUpdateHighlights.class).publish(getProject(), List.of(dependency));
        var extension = LocalInspectionEP.LOCAL_INSPECTION.getExtensionList().stream()
                                                          .filter(ep -> "GradleDependencyUpdate".equals(ep.getShortName()))
                                                          .findFirst().orElseThrow();
        var registered = new LocalInspectionToolWrapper(extension);
        InspectionsKt.enableInspectionTool(getProject(), registered, getTestRootDisposable());
        // The standalone fixture has no imported Gradle Kotlin script model, so Kotlin's
        // own ProblemHighlightFilter blocks its daemon. Kotlin declarations are covered below.
        var kotlin = myFixture.addFileToProject("build.gradle.kts", "dependencies { implementation(\"example:library:1.0\") }");
        assertTrue(registered.isApplicable(kotlin.getLanguage()));
        assertEquals(1, inspect(kotlin).getResults().size());
        for (var name : List.of("build.gradle", "libs.versions.toml")) {
            var source = name.endsWith("toml") ? "[libraries]\nlib = 'example:library:1.0'"
                                               : "dependencies { implementation(\"example:library:1.0\") }";
            myFixture.configureByText(name, source);
            assertTrue(registered.isApplicable(myFixture.getFile().getLanguage()));
            assertTrue("File inspections enabled: " + name,
                       HighlightingLevelManager.getInstance(getProject()).shouldInspect(myFixture.getFile()));
            assertTrue("Profile inspection enabled", ProjectInspectionProfileManager.getInstance(getProject())
                                                                                    .getCurrentProfile()
                                                                                    .isToolEnabled(registered.getDisplayKey(), myFixture.getFile()));
            assertEquals("Direct inspection for " + name, name.endsWith("toml") ? 2 : 1,
                         inspect(myFixture.getFile()).getResults().size());
            var warnings = myFixture.doHighlighting().stream()
                                    .filter(info -> "Dependency update is available example:library:1.0 → 2.0".equals(info.getDescription()))
                                    .toList();
            assertEquals(name + " language=" + myFixture.getFile().getLanguage()
                         + " updates=" + getProject().getService(DependencyUpdateHighlights.class).getUpdates(),
                         name.endsWith("toml") ? 2 : 1, warnings.size());
            assertTrue(warnings.stream().noneMatch(HighlightInfo::isFileLevelAnnotation));
            for (var warning : warnings) {
                var attributes = warning.getTextAttributes(myFixture.getFile(), myFixture.getEditor()
                                                                                         .getColorsScheme());
                assertNotNull(attributes);
                assertEquals(EffectType.WAVE_UNDERSCORE, attributes.getEffectType());
                assertNotNull(attributes.getEffectColor());
                assertNull("Dependency warnings must not paint a background", attributes.getBackgroundColor());
                assertNull("Preserve syntax foreground colors", attributes.getForegroundColor());
            }
        }
    }

    public void testCustomCatalogsFromBothSettingsDialects() {
        var dependency = new Dependency("example", "library", "1.0");
        dependency.setLatestVersion("2.0");
        var plugin = Dependency.plugin("example.plugin", "1.0");
        plugin.setLatestVersion("3.0");
        getProject().getService(DependencyUpdateHighlights.class).publish(getProject(), List.of(dependency, plugin));
        for (var extension : List.of("gradle", "gradle.kts")) {
            var prefix = extension.replace('.', '-') + "/";
            var registration = extension.equals("gradle") ? "tools { from(files('gradle/tools.toml')) }"
                                                          : "create(\"tools\") { from(files(\"gradle/tools.toml\")) }";
            myFixture.addFileToProject(prefix + "settings." + extension,
                                       "dependencyResolutionManagement { defaultLibrariesExtensionName = \"deps\"; versionCatalogs { "
                                       + registration + " } }");
            myFixture.addFileToProject(
                    prefix + "gradle/libs.versions.toml", "[libraries]\nlib = 'example:library:1.0'");
            var catalog = myFixture.addFileToProject(prefix + "gradle/tools.toml", """
                                                                                   [libraries]
                                                                                   lib = 'example:library:1.0'
                                                                                   [plugins]
                                                                                   example = { id = "example.plugin", version = "1.0" }
                                                                                   [bundles]
                                                                                   all = ["lib"]
                                                                                   """);
            assertEquals(4, inspect(catalog).getResults().size());
            var script = myFixture.addFileToProject(prefix + "app/build." + extension, """
                                                                                       plugins { alias(tools.plugins.example) }
                                                                                       dependencies {
                                                                                           implementation(deps.lib)
                                                                                           implementation(tools.lib)
                                                                                           implementation(tools.bundles.all)
                                                                                           implementation(libs.lib)
                                                                                           implementation(unknown.lib)
                                                                                       }
                                                                                       """);
            assertEquals(4, inspect(script).getResults().size());
        }
    }

    public void testCatalogAndPropertiesResolveFromSubproject() {
        var dependency = new Dependency("example", "library", "1.0");
        dependency.setLatestVersion("2.0");
        getProject().getService(DependencyUpdateHighlights.class).publish(getProject(), List.of(dependency));
        myFixture.addFileToProject("settings.gradle.kts", "include(\":app\")");
        myFixture.addFileToProject("gradle.properties", "libraryVersion=1.0");
        var catalog = myFixture.addFileToProject("gradle/libs.versions.toml", """
                                                                              [versions]
                                                                              library = "1.0"
                                                                              [libraries]
                                                                              example-library = { module = "example:library", version.ref = "library" }
                                                                              """);
        assertEquals(2, inspect(catalog).getResults().size());
        for (var name : List.of("app/build.gradle", "app/build.gradle.kts")) {
            var script = myFixture.addFileToProject(name, """
                                                          dependencies {
                                                              implementation(libs.example.library)
                                                              implementation("example:library:$libraryVersion")
                                                              // implementation("example:library:1.0")
                                                          }
                                                          """);
            assertEquals(2, inspect(script).getResults().size());
        }
    }

    public void testIncludedBuildDoesNotUseParentCatalog() {
        var dependency = new Dependency("example", "library", "1.0");
        dependency.setLatestVersion("2.0");
        getProject().getService(DependencyUpdateHighlights.class).publish(getProject(), List.of(dependency));
        myFixture.addFileToProject("settings.gradle", "");
        myFixture.addFileToProject("gradle/libs.versions.toml", "[libraries]\nlibrary = 'example:library:1.0'");
        myFixture.addFileToProject("included/settings.gradle", "");
        var script = myFixture.addFileToProject("included/build.gradle", "dependencies { implementation(libs.library) }");
        assertFalse(inspect(script).hasResults());
    }

    private ProblemsHolder inspect(PsiFile file) {
        var holder = new ProblemsHolder(InspectionManager.getInstance(getProject()), file, true);
        file.accept(new DependencyUpdateInspection().buildVisitor(holder, true));
        return holder;
    }

    public void testHighlightsExactCoordinatesAndClearsResults() {
        var dependency = new Dependency("example", "library", "1.0");
        dependency.setLatestVersion("2.0");
        var highlights = getProject().getService(DependencyUpdateHighlights.class);
        highlights.publish(getProject(), List.of(dependency));

        for (var name : List.of("build.gradle", "build.gradle.kts")) {
            var file = myFixture.addFileToProject(name,
                                                  "dependencies { implementation(\"example:library:1.0\"); implementation(\"example:library:2.0\") }");
            var holder = new ProblemsHolder(InspectionManager.getInstance(getProject()), file, true);
            file.accept(new DependencyUpdateInspection().buildVisitor(holder, true));
            assertEquals(1, holder.getResults().size());
            var problem = holder.getResults().getFirst();
            assertEquals("example:library:1.0", problem.getTextRangeInElement().substring(file.getText()));
            assertTrue(problem.getDescriptionTemplate().contains("2.0"));
        }

        highlights.publish(getProject(), List.of());
        assertTrue(highlights.getUpdates().isEmpty());
    }

    public void testIgnoresOtherFilesAndUnsuccessfulChecks() {
        var dependency = new Dependency("example", "library", "1.0");
        dependency.setLatestVersion("2.0");
        var highlights = getProject().getService(DependencyUpdateHighlights.class);
        highlights.publish(getProject(), List.of(dependency));
        var file = myFixture.addFileToProject("notes.txt", "\"example:library:1.0\"");
        var holder = new ProblemsHolder(InspectionManager.getInstance(getProject()), file, true);
        file.accept(new DependencyUpdateInspection().buildVisitor(holder, true));
        assertFalse(holder.hasResults());

        dependency.setError("Repository unavailable");
        highlights.publish(getProject(), List.of(dependency));
        assertTrue(highlights.getUpdates().isEmpty());
    }
}

