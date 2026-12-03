package com.github.tarn2206;

import java.util.List;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.PersistentStateComponent;
import com.intellij.openapi.components.State;
import com.intellij.openapi.components.Storage;
import com.intellij.util.xmlb.XmlSerializerUtil;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.apache.commons.lang3.StringUtils;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

@Getter
@Setter
@State(name = "DependenciesCheckerSettings", storages = @Storage("dependencies-checker.xml"))
public class AppSettings implements PersistentStateComponent<AppSettings> {
    private static final String DEFAULT_UNSTABLE_PATTERNS = "alpha, beta, -M, incubator, rc, snapshot";

    private List<Repo> repos = defaultRepos();
    private boolean autoRefresh;
    private boolean previewImpact = true;
    private boolean ignoreUnstable = true;
    private String unstablePatterns = DEFAULT_UNSTABLE_PATTERNS;

    public static AppSettings getInstance() {
        return ApplicationManager.getApplication().getService(AppSettings.class);
    }

    private static List<Repo> defaultRepos() {
        return List.of(new Repo(true, "Maven Central", "https://repo.maven.apache.org/maven2"),
                       new Repo(true, "Google’s Android", "https://dl.google.com/dl/android/maven2"));
    }

    @Override
    public @Nullable AppSettings getState() {
        return this;
    }

    @Override
    public void loadState(@NotNull AppSettings state) {
        XmlSerializerUtil.copyBean(state, this);
        if (repos == null || repos.isEmpty()) {
            repos = defaultRepos();
        }
        if (ignoreUnstable && StringUtils.isBlank(unstablePatterns)) {
            unstablePatterns = DEFAULT_UNSTABLE_PATTERNS;
        }
    }

    @Getter
    @Setter
    @AllArgsConstructor
    @NoArgsConstructor
    public static class Repo {
        private boolean active;
        private String name;
        private String url;
    }
}
