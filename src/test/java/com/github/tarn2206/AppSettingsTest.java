package com.github.tarn2206;

import java.util.List;

import junit.framework.TestCase;

public class AppSettingsTest extends TestCase {
    public void testNewSettingsHaveDefaultsWithoutServiceLookup() {
        var settings = new AppSettings();
        assertEquals(2, settings.getRepos().size());
        assertEquals("https://repo.maven.apache.org/maven2", settings.getRepos().getFirst().getUrl());
        assertEquals("alpha, beta, -M, incubator, rc, snapshot", settings.getUnstablePatterns());
        assertTrue(settings.isIgnoreUnstable());
        assertTrue(settings.isPreviewImpact());
        assertFalse(settings.isAutoRefresh());
    }

    public void testLoadStateRestoresMissingDefaults() {
        var state = new AppSettings();
        state.setRepos(null);
        state.setUnstablePatterns(null);
        var settings = new AppSettings();
        settings.loadState(state);
        assertEquals(2, settings.getRepos().size());
        assertEquals(new AppSettings().getUnstablePatterns(), settings.getUnstablePatterns());

        state.setRepos(List.of());
        state.setUnstablePatterns("  ");
        settings.loadState(state);
        assertEquals(2, settings.getRepos().size());
        assertEquals(new AppSettings().getUnstablePatterns(), settings.getUnstablePatterns());
    }

    public void testLoadStatePreservesCustomValues() {
        var state = new AppSettings();
        state.setRepos(List.of(new AppSettings.Repo(false, "Private", "https://repo.example")));
        state.setUnstablePatterns("preview, dev");
        state.setAutoRefresh(true);
        state.setPreviewImpact(false);
        var settings = new AppSettings();
        settings.loadState(state);
        assertEquals("https://repo.example", settings.getRepos().getFirst().getUrl());
        assertFalse(settings.getRepos().getFirst().isActive());
        assertEquals("preview, dev", settings.getUnstablePatterns());
        assertTrue(settings.isAutoRefresh());
        assertFalse(settings.isPreviewImpact());

        state.setIgnoreUnstable(false);
        state.setUnstablePatterns("");
        settings.loadState(state);
        assertFalse(settings.isIgnoreUnstable());
        assertEquals("", settings.getUnstablePatterns());
    }

    public void testDefaultRepositoriesAreNotSharedBetweenInstances() {
        var first = new AppSettings();
        first.getRepos().getFirst().setName("Changed");
        assertEquals("Maven Central", new AppSettings().getRepos().getFirst().getName());
    }
}
