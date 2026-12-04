package com.github.tarn2206.state;

import java.util.List;

import lombok.Getter;
import lombok.Setter;
import org.apache.commons.lang3.StringUtils;

/**
 * Data persisted in dependencies-checker.xml.
 */
@Getter
@Setter
public class AppSettingsState {
    private static final String DEFAULT_UNSTABLE_PATTERNS = "alpha, beta, -M, incubator, rc, snapshot";

    private List<Repo> repos = defaultRepos();
    private boolean autoRefresh;
    private boolean previewImpact = true;
    private boolean ignoreUnstable = true;
    private String unstablePatterns = DEFAULT_UNSTABLE_PATTERNS;

    public void restoreDefaults() {
        if (repos == null || repos.isEmpty()) {
            repos = defaultRepos();
        }
        if (ignoreUnstable && StringUtils.isBlank(unstablePatterns)) {
            unstablePatterns = DEFAULT_UNSTABLE_PATTERNS;
        }
    }

    private static List<Repo> defaultRepos() {
        return List.of(new Repo(true, "Maven Central", "https://repo.maven.apache.org/maven2"),
                       new Repo(true, "Google’s Android", "https://dl.google.com/dl/android/maven2"));
    }
}
