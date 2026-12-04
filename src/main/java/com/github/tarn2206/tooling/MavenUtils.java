package com.github.tarn2206.tooling;

import java.util.ArrayList;
import java.util.List;

import com.github.tarn2206.state.AppSettingsState;
import com.github.tarn2206.state.Repo;
import com.intellij.openapi.diagnostic.Logger;
import org.apache.commons.lang3.StringUtils;
import org.apache.maven.artifact.versioning.ComparableVersion;

/**
 * Entry points for checking dependencies; coordinates repositories and applies the selected result.
 */
public final class MavenUtils {
    private static final Logger LOG = Logger.getInstance(MavenUtils.class);

    private MavenUtils() { }

    public static void checkForUpdate(Dependency dependency, AppSettingsState settings) {
        dependency.setLatestVersion(null);
        dependency.setAvailableUpdates(List.of());
        var updates = new ArrayList<Dependency.AvailableUpdate>();
        String error = null;
        for (var target : dependency.updateTargets()) {
            var selected = new Dependency(target.group(), target.name(), target.version());
            selected.setError(dependency.getError());
            selected.setPluginId(dependency.getPluginId());
            selected.setBuildscriptPlugin(dependency.isBuildscriptPlugin());
            checkSelectedVersion(selected, settings);
            if (selected.getLatestVersion() != null)
                updates.add(new Dependency.AvailableUpdate(target, selected.getLatestVersion()));
            if (selected.getError() != null) error = selected.getError();
        }
        dependency.setError(error);
        dependency.setAvailableUpdates(List.copyOf(updates));
        if (!updates.isEmpty()) dependency.setLatestVersion(updates.getFirst().latest());
    }

    private static void checkSelectedVersion(Dependency dependency, AppSettingsState settings) {
        var unstablePatterns = settings.isIgnoreUnstable() ? settings.getUnstablePatterns() : null;
        var repositories = new ArrayList<>(settings.getRepos());
        if ((dependency.getPluginId() != null && dependency.getName().endsWith(".gradle.plugin"))
            || dependency.isBuildscriptPlugin()) {
            // Preserve configured repository priority; the portal is a fallback for plugin markers.
            var portal = "https://plugins.gradle.org/m2";
            if (repositories.stream().noneMatch(repo -> portal.equals(repo.getUrl()))) {
                repositories.add(new Repo(true, "Gradle Plugin Portal", portal));
            }
        }
        for (var repository : repositories) {
            if (repository.isActive()) {
                var candidate = findLatestVersion(repository.getUrl(), dependency, unstablePatterns);
                if (candidate != null) {
                    var current = dependency.getVersion();
                    if (StringUtils.isBlank(current) || compareVersions(candidate, current) > 0) {
                        dependency.setLatestVersion(candidate);
                    }
                    dependency.setError(null);
                    return;
                }
            }
        }
    }

    private static String findLatestVersion(String repository, Dependency dependency, String unstablePatterns) {
        try {
            for (var url : MavenRepositoryClient.metadataUrls(repository, dependency.getGroup(), dependency.getName())) {
                var result = MavenRepositoryClient.read(url);
                if (result.error() != null) dependency.setError(result.error());
                if (result.metadata() != null) {
                    var latest = selectVersion(result.metadata(), unstablePatterns);
                    if (latest != null) return latest;
                }
            }
        } catch (Exception e) {
            // Exception messages and causes can contain credentials or the original URL.
            var sanitizeUrl = MavenRepositoryClient.sanitizeUrl(repository);
            LOG.warn("Cannot check repository " + sanitizeUrl + " (" + e.getClass().getSimpleName() + ")");
        }
        return null;
    }

    static int compareVersions(String first, String second) {
        return new ComparableVersion(first).compareTo(new ComparableVersion(second));
    }

    static String selectVersion(MavenMetadata metadata, String unstablePatterns) {
        var highest = metadata.versions().stream()
                              .filter(version -> isAllowed(version, unstablePatterns))
                              .max(MavenUtils::compareVersions)
                              .orElse(null);
        if (highest != null) return highest;
        if (isAllowed(metadata.latest(), unstablePatterns)) return metadata.latest();
        return isAllowed(metadata.release(), unstablePatterns) ? metadata.release() : null;
    }

    private static boolean isAllowed(String version, String unstablePatterns) {
        if (StringUtils.isBlank(version)) return false;
        if (StringUtils.isBlank(unstablePatterns)) return true;
        for (var pattern : unstablePatterns.split(",")) {
            pattern = pattern.trim();
            if (!pattern.isEmpty() && StringUtils.containsIgnoreCase(version, pattern)) return false;
        }
        return true;
    }
}
