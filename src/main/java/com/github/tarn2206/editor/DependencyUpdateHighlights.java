package com.github.tarn2206.editor;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.github.tarn2206.tooling.Dependency;
import com.intellij.codeInsight.daemon.DaemonCodeAnalyzer;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.project.Project;
import lombok.Getter;

/**
 * Immutable editor snapshot: highlighting never performs Gradle or network calls.
 */
@Getter
@Service(Service.Level.PROJECT)
public final class DependencyUpdateHighlights {
    // Safely publishes immutable snapshots containing immutable keys and values.
    @SuppressWarnings("java:S3077")
    private volatile Map<String, String> updates = Map.of();

    public void publish(Project project, List<Dependency> dependencies) {
        var next = new LinkedHashMap<String, String>();
        for (var dependency : dependencies) {
            if (dependency.hasGroup() && dependency.getVersion() != null
                && dependency.getLatestVersion() != null && dependency.getError() == null
                && dependency.getStatus() == null) {
                var versions = dependency.availableUpdatesText();
                next.put(dependency.getGroup() + ":" + dependency.getName() + ":" + dependency.getVersion(),
                         versions.isEmpty() ? dependency.getLatestVersion() : versions);
            }
        }
        var snapshot = Map.copyOf(next);
        if (!snapshot.equals(updates)) {
            updates = snapshot;
            if (!project.isDisposed()) DaemonCodeAnalyzer.getInstance(project).restart();
        }
    }
}
