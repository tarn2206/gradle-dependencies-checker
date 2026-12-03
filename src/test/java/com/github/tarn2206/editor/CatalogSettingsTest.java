package com.github.tarn2206.editor;

import java.util.Map;

import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

public class CatalogSettingsTest {
    @Test
    public void masksLongStringsAndEscapedQuotes() {
        var registration = "dependencyResolutionManagement { versionCatalogs { tools { from(files('tools.toml')) } } }";
        for (var quote : new String[]{"'", "\""}) {
            var literal = quote + "x".repeat(50_000) + "\\" + quote + " } " + quote;
            assertEquals(Map.of("libs", "gradle/libs.versions.toml", "tools", "tools.toml"),
                         CatalogSettings.files("println(" + literal + ")\n" + registration));
            assertEquals(Map.of("libs", "gradle/libs.versions.toml"),
                         CatalogSettings.files(quote + "x".repeat(50_000)));
        }
    }

    @Test
    public void readsKotlinCatalogsAndRenamesDefault() {
        assertEquals(Map.of("deps", "gradle/libs.versions.toml", "tools", "gradle/tools.toml", "tests", "test/catalog.toml"),
                     CatalogSettings.files("""
                                           dependencyResolutionManagement {
                                               defaultLibrariesExtensionName = "deps"
                                               versionCatalogs {
                                                   create("tools") { from(files("gradle/tools.toml")) }
                                                   create("tests") { from(files("test/catalog.toml")) }
                                               }
                                           }
                                           """));
    }

    @Test
    public void readsGroovyCatalogsAndPropertySetter() {
        assertEquals(Map.of("deps", "gradle/libs.versions.toml", "tools", "gradle/tools.toml"),
                     CatalogSettings.files("""
                                           dependencyResolutionManagement {
                                               defaultLibrariesExtensionName.set('deps')
                                               versionCatalogs {
                                                   tools { from files('gradle/tools.toml') }
                                               }
                                           }
                                           """));
    }

    @Test
    public void ignoresCommentsStringsRemoteAndComputedSources() {
        assertEquals(Map.of("libs", "gradle/libs.versions.toml"), CatalogSettings.files("""
                                                                                        // dependencyResolutionManagement { defaultLibrariesExtensionName = 'wrong' }
                                                                                        println("dependencyResolutionManagement { defaultLibrariesExtensionName = 'fake' }")
                                                                                        dependencyResolutionManagement {
                                                                                            /* defaultLibrariesExtensionName = "ignored" */
                                                                                            versionCatalogs {
                                                                                                create("remote") { from("example:catalog:1.0") }
                                                                                                create("computed") { from(files("$catalogPath")) }
                                                                                                create("variable") { from(files(catalogPath)) }
                                                                                                // create("comment") { from(files("wrong.toml")) }
                                                                                            }
                                                                                        }
                                                                                        """));
    }

    @Test
    public void resolvesEachAccessorAgainstItsOwnCatalog() {
        var catalogs = Map.of("deps", DependencyDeclarations.catalog("[libraries]\nlib = 'example:library:1.0'"),
                              "tools", DependencyDeclarations.catalog("[libraries]\nlib = 'example:library:3.0'"));
        var source = "implementation(deps.lib); implementation(tools.lib); implementation(libs.lib); implementation(other.deps.lib)";
        var marks = DependencyDeclarations.scriptMarks(source, Map.of(), catalogs, Map.of("example:library:1.0", "2.0"));
        assertEquals(1, marks.size());
        assertEquals("deps.lib", source.substring(marks.getFirst().start(), marks.getFirst().end()));
        assertFalse(CatalogSettings.files("dependencyResolutionManagement { defaultLibrariesExtensionName = 'deps' }")
                                   .containsKey("libs"));
    }
}
