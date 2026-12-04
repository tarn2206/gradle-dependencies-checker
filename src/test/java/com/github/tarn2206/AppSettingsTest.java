package com.github.tarn2206;

import java.util.List;

import com.github.tarn2206.state.AppSettingsState;
import com.github.tarn2206.state.Repo;
import com.intellij.util.xmlb.XmlSerializer;
import junit.framework.TestCase;
import org.jdom.Element;

public class AppSettingsTest extends TestCase {
    public void testLegacyXmlLoadsAndRoundTripsAsState() {
        var xml = new Element("component").setAttribute("name", "DependenciesCheckerSettings");
        xml.addContent(new Element("option").setAttribute("name", "autoRefresh").setAttribute("value", "true"));
        xml.addContent(new Element("option").setAttribute("name", "previewImpact").setAttribute("value", "false"));
        xml.addContent(new Element("option").setAttribute("name", "unstablePatterns").setAttribute("value", "dev"));
        var repo = new Element("Repo");
        repo.addContent(new Element("option").setAttribute("name", "active").setAttribute("value", "true"));
        repo.addContent(new Element("option").setAttribute("name", "name").setAttribute("value", "Private"));
        repo.addContent(new Element("option").setAttribute("name", "url")
                                             .setAttribute("value", "https://repo.example"));
        xml.addContent(new Element("option").setAttribute("name", "repos")
                                            .addContent(new Element("list").addContent(repo)));

        var service = new AppSettings();
        var settings = service.getState();
        assertNotNull(settings);
        service.loadState(XmlSerializer.deserialize(xml, AppSettingsState.class));
        assertTrue(settings.isAutoRefresh());
        assertFalse(settings.isPreviewImpact());
        assertTrue(settings.isIgnoreUnstable());
        assertEquals("dev", settings.getUnstablePatterns());
        assertEquals("https://repo.example", settings.getRepos().getFirst().getUrl());

        settings.setPreviewImpact(true);
        settings.setUnstablePatterns("preview");
        var saved = XmlSerializer.serialize(service.getState());
        assertTrue(saved.getChildren("option").stream()
                        .noneMatch(option -> "state".equals(option.getAttributeValue("name"))));
        var restoredService = new AppSettings();
        var restored = restoredService.getState();
        assertNotNull(restored);
        restoredService.loadState(XmlSerializer.deserialize(saved, AppSettingsState.class));
        assertTrue(restored.isPreviewImpact());
        assertTrue(restored.isAutoRefresh());
        assertEquals("preview", restored.getUnstablePatterns());
        assertEquals("Private", restored.getRepos().getFirst().getName());
    }

    public void testNewSettingsHaveDefaultsWithoutServiceLookup() {
        var settings = new AppSettings().getState();
        assertNotNull(settings);
        assertEquals(2, settings.getRepos().size());
        assertEquals("https://repo.maven.apache.org/maven2", settings.getRepos().getFirst().getUrl());
        assertEquals("alpha, beta, -M, incubator, rc, snapshot", settings.getUnstablePatterns());
        assertTrue(settings.isIgnoreUnstable());
        assertTrue(settings.isPreviewImpact());
        assertFalse(settings.isAutoRefresh());
    }

    public void testLoadStateRestoresMissingDefaults() {
        var state = new AppSettingsState();
        state.setRepos(null);
        state.setUnstablePatterns(null);
        var service = new AppSettings();
        var settings = service.getState();
        assertNotNull(settings);
        service.loadState(state);
        assertEquals(2, settings.getRepos().size());
        assertEquals(new AppSettingsState().getUnstablePatterns(), settings.getUnstablePatterns());

        state.setRepos(List.of());
        state.setUnstablePatterns("  ");
        service.loadState(state);
        assertEquals(2, settings.getRepos().size());
        assertEquals(new AppSettingsState().getUnstablePatterns(), settings.getUnstablePatterns());
    }

    public void testLoadStatePreservesCustomValues() {
        var state = new AppSettingsState();
        state.setRepos(List.of(new Repo(false, "Private", "https://repo.example")));
        state.setUnstablePatterns("preview, dev");
        state.setAutoRefresh(true);
        state.setPreviewImpact(false);
        var service = new AppSettings();
        var settings = service.getState();
        assertNotNull(settings);
        service.loadState(state);
        assertEquals("https://repo.example", settings.getRepos().getFirst().getUrl());
        assertFalse(settings.getRepos().getFirst().isActive());
        assertEquals("preview, dev", settings.getUnstablePatterns());
        assertTrue(settings.isAutoRefresh());
        assertFalse(settings.isPreviewImpact());

        state.setIgnoreUnstable(false);
        state.setUnstablePatterns("");
        service.loadState(state);
        assertFalse(settings.isIgnoreUnstable());
        assertEquals("", settings.getUnstablePatterns());
    }

    public void testDefaultRepositoriesAreNotSharedBetweenInstances() {
        var first = new AppSettingsState();
        first.getRepos().getFirst().setName("Changed");
        assertEquals("Maven Central", new AppSettingsState().getRepos().getFirst().getName());
    }
}
