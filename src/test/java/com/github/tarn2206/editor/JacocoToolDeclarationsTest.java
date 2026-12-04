package com.github.tarn2206.editor;

import java.util.List;
import java.util.Map;

import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class JacocoToolDeclarationsTest {
    private static final Map<String, String> UPDATES = Map.of("org.jacoco:org.jacoco.core:0.8.11", "0.8.12");

    @Test
    public void resolvesCatalogVersionAccessorsAndSkipsUnsupportedReferences() {
        var toml = "[versions]\ncoverage_tool = '0.8.11'\nrich = { strictly = '0.8.11' }\n";
        var catalogs = Map.of("tools", DependencyDeclarations.catalog(toml));
        for (var suffix : List.of(".get()", ".asProvider().get()")) {
            var marks = JacocoToolDeclarations.marks(
                    "jacoco { toolVersion = tools.versions.coverage.tool" + suffix + " }",
                    Map.of(), catalogs, UPDATES);
            assertEquals(1, marks.size());
            var edit = marks.getFirst().edits().getFirst();
            assertEquals("catalog:tools", edit.source());
            assertEquals("0.8.11", toml.substring(edit.start(), edit.end()));
        }
        for (var expression : List.of("unknown.versions.coverage.tool.get()", "tools.versions.missing.get()",
                                      "tools.versions.rich.get()", "tools.versions.coverage.tool.get() + suffix",
                                      "tools.versions.coverage.tool.get().trim()")) {
            assertTrue(expression, JacocoToolDeclarations.marks("jacoco { toolVersion = " + expression + " }",
                                                                Map.of(), catalogs, UPDATES).isEmpty());
        }
        assertTrue(JacocoToolDeclarations.marks("// jacoco { toolVersion = tools.versions.coverage.tool.get() }",
                                                Map.of(), catalogs, UPDATES).isEmpty());
    }

    @Test
    public void resolvesLiteralAndVariableFormsWithExactOffsets() {
        for (var expression : List.of("'0.8.11'", "\"0.8.11\"", "coverage", "project.ext.coverage",
                                      "\"$coverage\"", "\"${coverage}\"")) {
            for (var assignment : List.of("jacoco { toolVersion = " + expression + " }",
                                          "jacoco.toolVersion = " + expression)) {
                var source = "def coverage = '0.8.11'\n" + assignment;
                var marks = JacocoToolDeclarations.marks(source, Map.of(), UPDATES);
                assertEquals(source, 1, marks.size());
                var edit = marks.getFirst().edits().getFirst();
                assertEquals("", edit.source());
                assertEquals("0.8.11", source.substring(edit.start(), edit.end()));
                assertEquals("0.8.12", edit.replacement());
                assertEquals(expression.contains("coverage") ? source.indexOf("0.8.11") : source.lastIndexOf("0.8.11"), edit.start());
            }
        }
    }

    @Test
    public void tracksNestedBracesAndMatchesOnlyRequestedVersion() {
        var source = """
                     subprojects {
                         jacoco { reportsDirectory = file("}"); toolVersion = '0.8.11' }
                         other { toolVersion = '0.8.11' }
                     }
                     jacoco { toolVersion = '0.8.10' }
                     jacoco { toolVersion = '0.8.11' }
                     """;
        assertEquals(2, JacocoToolDeclarations.marks(source, Map.of(), UPDATES).size());
    }

    @Test
    public void rejectsUnknownAmbiguousAndComputedVersions() {
        for (var expression : List.of("unknown", "getVersion()", "libs.versions.jacoco.get()",
                                      "'0.8.11' + suffix", "\"${coverage}.1\"", "coverage.other",
                                      "'0.8.11'\n + suffix", "'0.8.11'.toString()")) {
            assertTrue(expression, JacocoToolDeclarations.marks("jacoco { toolVersion = " + expression + " }",
                                                                Map.of("coverage", "0.8.11"), UPDATES).isEmpty());
        }
        assertTrue(JacocoToolDeclarations.marks("def v = '0.8.11'; def v = '0.8.10'; jacoco { toolVersion = v }",
                                                Map.of(), UPDATES).isEmpty());
    }
}
