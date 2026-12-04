package com.github.tarn2206.editor;

import java.util.List;
import java.util.Map;

import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class DependencyDeclarationsTest {
    @Test(timeout = 10_000)
    public void handlesLongCatalogEntriesBlankLinesAndAccessorChains() {
        var source = "\n".repeat(20_000) + "[libraries]\n" + "\n".repeat(20_000)
                     + "lib = {" + " ".repeat(50_000) + "module = 'example:library', version = '1.0' }\n";
        var catalog = DependencyDeclarations.catalog(source);
        var library = catalog.libraries().get("lib");
        assertEquals("example:library:1.0", library.coordinate());
        assertEquals("lib", source.substring(library.declaration().start(), library.declaration().end()));
        assertEquals("1.0", source.substring(library.version().start(), library.version().end()));
        var marks = DependencyDeclarations.catalogMarks(catalog, UPDATES);
        assertEquals(2, marks.size());
        for (var mark : marks) {
            var edit = mark.edits().getFirst();
            assertEquals(edit.expected(), source.substring(edit.start(), edit.end()));
            assertEquals("2.0", edit.replacement());
        }
        assertTrue(DependencyDeclarations.scriptMarks("libs." + "segment.".repeat(20_000) + "last",
                                                      Map.of(), catalog, UPDATES).isEmpty());
        assertTrue(DependencyDeclarations.catalog("\n".repeat(20_000) + "[unfinished").libraries().isEmpty());
        assertTrue(DependencyDeclarations.variables("\n".repeat(20_000) + "unfinished").isEmpty());
    }

    @Test
    public void preservesCommentOffsetsAndQuotedCommentMarkers() {
        var prefix = "val url = \"https://host/\\\"/*literal*/\";\r\n";
        var source = prefix + "/* note\r\nend */val v = '1.0' // note\r\n";
        assertEquals(prefix + "       \r\n      val v = '1.0'        \r\n",
                     DependencyDeclarations.withoutComments(source, false));
        assertEquals("v = '1#0'    \n", DependencyDeclarations.withoutComments("v = '1#0' # x\n", true));
        assertEquals("\"unfinished\\", DependencyDeclarations.withoutComments("\"unfinished\\", false));
    }

    @Test
    public void preservesExtraVariableGroupsOffsetsAndAmbiguity() {
        var source = "val = '1.0'\nval delegated by extra(\"2.0\")\nextra['indexed'] = '3.0'\n";
        var variables = DependencyDeclarations.variables(source);
        assertEquals(3, variables.size());
        assertEquals("1.0", variables.get("val").text());
        assertEquals("2.0", variables.get("delegated").text());
        assertEquals("3.0", variables.get("indexed").text());
        variables.values().forEach(value -> assertEquals(value.text(), source.substring(value.start(), value.end())));
        assertEquals(2, DependencyDeclarations.exportedVariables(source).size());
        assertFalse(DependencyDeclarations.variables(source + "extra['delegated'] = '4.0'")
                                         .containsKey("delegated"));
    }

    @Test
    public void resolvesQualifiedVariablesAndAccessorGetWithoutMatchingPartialNames() {
        var source = "implementation(\"example:library:${project.ext.v}\")";
        var marks = DependencyDeclarations.scriptMarks(source, Map.of("v", "1.0"), EMPTY, UPDATES);
        assertEquals(1, marks.size());
        assertEquals("variable:v", marks.getFirst().edits().getFirst().source());
        var catalog = DependencyDeclarations.catalog("[libraries]\nlib = 'example:library:1.0'");
        assertEquals(1, DependencyDeclarations.scriptMarks("libs.lib.get()", Map.of(), catalog, UPDATES).size());
        assertTrue(DependencyDeclarations.scriptMarks("other.libs.lib", Map.of(), catalog, UPDATES).isEmpty());
        assertTrue(DependencyDeclarations.scriptMarks("implementation(\"example:library:\" + v.other)",
                                                      Map.of("v", "1.0"), EMPTY, UPDATES).isEmpty());
    }

    @Test
    public void tooltipIdentifiesArtifactsAndVersionsForSharedCatalogVersionAndBundle() {
        var catalog = DependencyDeclarations.catalog("""
                                                     [versions]
                                                     shared = "1.0"
                                                     [libraries]
                                                     first = { module = "example:first", version.ref = "shared" }
                                                     second = { module = "example:second", version.ref = "shared" }
                                                     [bundles]
                                                     all = ["first", "second"]
                                                     """);
        var updates = Map.of("example:first:1.0", "2.0", "example:second:1.0", "3.0");
        var shared = DependencyDeclarations.catalogMarks(catalog, updates).stream()
                                           .filter(mark -> mark.updateDetails().size() == 2).findFirst().orElseThrow();
        assertTrue(shared.tooltip().contains("example:first:1.0 → 2.0"));
        assertTrue(shared.tooltip().contains("example:second:1.0 → 3.0"));
        var bundle = DependencyDeclarations.scriptMarks("implementation(libs.bundles.all)", Map.of(), catalog, updates)
                                           .getFirst();
        assertTrue(bundle.tooltip().contains("example:first:1.0 → 2.0"));
        assertTrue(bundle.tooltip().contains("example:second:1.0 → 3.0"));
    }

    private static final Map<String, String> UPDATES = Map.of("example:library:1.0", "2.0");
    private static final DependencyDeclarations.Catalog EMPTY = DependencyDeclarations.catalog("");

    @Test
    public void onlyExportsExtraPropertiesToSubprojects() {
        var exported = DependencyDeclarations.exportedVariables("""
                                                                val localVersion = "9.0"
                                                                ext.sharedVersion = '1.0'
                                                                ext { anotherVersion = '2.0' }
                                                                extra["thirdVersion"] = "3.0"
                                                                """);
        assertEquals(3, exported.size());
        assertFalse(exported.containsKey("localVersion"));
    }

    @Test
    public void resolvesGroovyAndKotlinVariablesAndMarksTheirDeclarations() {
        for (var declaration : List.of("def libraryVersion = '1.0'", "ext.libraryVersion = '1.0'",
                                       "ext { libraryVersion = '1.0' }", "val libraryVersion: String = \"1.0\"",
                                       "extra[\"libraryVersion\"] = \"1.0\"", "val libraryVersion by extra(\"1.0\")")) {
            for (var expression : List.of("\"example:library:$libraryVersion\"", "\"example:library:${libraryVersion}\"",
                                          "\"example:library:\" + libraryVersion")) {
                var source = declaration + "\ndependencies { implementation(" + expression + ") }";
                var marks = DependencyDeclarations.scriptMarks(source, Map.of(), EMPTY, UPDATES);
                assertEquals(source, 2, marks.size());
                assertTrue(marks.stream().anyMatch(mark -> source.substring(mark.start(), mark.end()).equals("1.0")));
            }
        }
    }

    @Test
    public void resolvesExternalPropertiesButLocalValuesTakePrecedence() {
        var source = "implementation(\"example:library:${libraryVersion}\")";
        assertEquals(1, DependencyDeclarations.scriptMarks(source, Map.of("libraryVersion", "1.0"), EMPTY, UPDATES)
                                              .size());
        assertTrue(DependencyDeclarations.scriptMarks("val libraryVersion = \"3.0\"\n" + source,
                                                      Map.of("libraryVersion", "1.0"), EMPTY, UPDATES).isEmpty());
    }

    @Test
    public void skipsCommentsUnknownVariablesSingleQuotedInterpolationAndAmbiguousNames() {
        for (var source : List.of("// implementation(\"example:library:1.0\")",
                                  "/* implementation(\"example:library:1.0\") */", "implementation(\"example:library:$missing\")",
                                  "def v = '1.0'\nimplementation('example:library:$v')",
                                  "def v = '1.0'\ndef v = '3.0'\nimplementation(\"example:library:$v\")")) {
            assertTrue(source, DependencyDeclarations.scriptMarks(source, Map.of(), EMPTY, UPDATES).isEmpty());
        }
    }

    @Test
    public void parsesCatalogFormatsAndSharedVersions() {
        var source = """
                     [libraries]
                     first-lib = { module = "example:library", version.ref = "shared" }
                     second_lib = { group = 'example', name = 'library', version = '1.0' }
                     third = 'example:library:1.0'
                     fourth = {
                       module = "example:library",
                       version = { ref = "shared" }
                     }
                     # ignored = "example:library:1.0"
                     [versions]
                     shared = "1.0" # comment
                     """;
        var catalog = DependencyDeclarations.catalog(source);
        assertEquals(4, catalog.libraries().size());
        assertTrue(catalog.libraries().values().stream()
                          .allMatch(lib -> lib.coordinate().equals("example:library:1.0")));
        var marks = DependencyDeclarations.catalogMarks(catalog, UPDATES);
        assertEquals(7, marks.size()); // Four aliases, two inline versions, one shared version.
        assertTrue(marks.stream().allMatch(mark -> mark.start() < mark.end() && mark.end() <= source.length()));
    }

    @Test
    public void highlightsLibraryPluginAndBundleAccessorsButNotStringsOrComments() {
        var catalog = DependencyDeclarations.catalog("""
                                                     [versions]
                                                     shared = "1.0"
                                                     [libraries]
                                                     example-library = { module = "example:library", version.ref = "shared" }
                                                     [plugins]
                                                     example-plugin = { id = "example.plugin", version.ref = "shared" }
                                                     [bundles]
                                                     all = ["example-library"]
                                                     """);
        var updates = Map.of("example:library:1.0", "2.0", "example.plugin:example.plugin.gradle.plugin:1.0", "3.0");
        var source = """
                     plugins { alias(libs.plugins.example.plugin) }
                     dependencies {
                       implementation(libs.example.library)
                       implementation(libs.bundles.all)
                       // implementation(libs.example.library)
                       println("libs.example.library")
                     }
                     """;
        assertEquals(3, DependencyDeclarations.scriptMarks(source, Map.of(), catalog, updates).size());
        assertEquals(3, DependencyDeclarations.catalogMarks(catalog, updates).size());
    }

    @Test
    public void neverMatchesUnknownOrChangedCatalogVersions() {
        var catalog = DependencyDeclarations.catalog("""
                                                     [libraries]
                                                     unknown = { module = "example:library", version.ref = "missing" }
                                                     changed = { module = "example:library", version = "3.0" }
                                                     """);
        assertTrue(DependencyDeclarations.catalogMarks(catalog, UPDATES).isEmpty());
        assertTrue(DependencyDeclarations.scriptMarks("implementation(libs.changed)", Map.of(), catalog, UPDATES)
                                         .isEmpty());
    }
}
