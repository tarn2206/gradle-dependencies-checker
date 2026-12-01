package com.github.tarn2206.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import javax.swing.tree.DefaultMutableTreeNode;

import com.github.tarn2206.AppSettings;
import com.github.tarn2206.actions.RefreshAction;
import com.github.tarn2206.actions.SettingsAction;
import com.github.tarn2206.actions.ShowOnlyUpdatableAction;
import com.github.tarn2206.actions.SyncGradleAction;
import com.github.tarn2206.actions.VulnerableDependenciesAction;
import com.github.tarn2206.tooling.BuildSnapshot;
import com.github.tarn2206.tooling.Dependency;
import com.github.tarn2206.tooling.GradleDependencyCache;
import com.github.tarn2206.tooling.GradleSyncState;
import com.github.tarn2206.tooling.MavenUtils;
import com.intellij.ide.CommonActionsManager;
import com.intellij.ide.DefaultTreeExpander;
import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.DefaultActionGroup;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.Task;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.SimpleToolWindowPanel;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.ui.ScrollPaneFactory;
import com.intellij.util.Alarm;
import org.apache.commons.lang3.exception.ExceptionUtils;
import org.jetbrains.annotations.NotNull;

public class DependenciesView extends SimpleToolWindowPanel {
    private static final Logger LOG = Logger.getInstance(DependenciesView.class);
    private final Project project;
    private final ToolWindow toolWindow;
    private final Alarm syncRefreshAlarm;
    private final DependenciesTree tree = new DependenciesTree();
    private boolean pendingUpdate;
    private final AtomicInteger worker = new AtomicInteger();
    // Only accessed on the EDT; background tasks receive individual dependencies.
    private final List<Dependency> updateList = new ArrayList<>();

    public DependenciesView(Project project, ToolWindow toolWindow) {
        super(true, true);
        this.project = project;
        this.toolWindow = toolWindow;
        syncRefreshAlarm = new Alarm(Alarm.ThreadToUse.SWING_THREAD, toolWindow.getDisposable());
    }

    public void init() {
        initToolbar();
        setContent(ScrollPaneFactory.createScrollPane(tree));
        subscribeToGradleSync();
        loadCached();
    }

    private void initToolbar() {
        var actions = new DefaultActionGroup();
        actions.add(new RefreshAction(this));
        actions.add(new ShowOnlyUpdatableAction(this));

        actions.addSeparator();
        actions.add(new SyncGradleAction());
        // Reuse the IDE action, including its availability checks and project context.
        var vulnerableDependencies = ActionManager.getInstance().getAction("PCAnalyzeVulnerableDependencies");
        if (vulnerableDependencies != null) {
            actions.add(new VulnerableDependenciesAction(vulnerableDependencies));
        }

        actions.addSeparator();
        var treeExpander = new DefaultTreeExpander(tree);
        var commonActions = CommonActionsManager.getInstance();
        actions.add(commonActions.createExpandAllAction(treeExpander, tree));
        actions.add(commonActions.createCollapseAllAction(treeExpander, tree));

        actions.addSeparator();
        actions.add(new SettingsAction());

        var actionToolbar = ActionManager.getInstance().createActionToolbar("Dependency Updates Toolbar", actions, true);
        actionToolbar.setTargetComponent(this);
        setToolbar(actionToolbar.getComponent());
    }

    private void subscribeToGradleSync() {
        GradleDependencyCache.getInstance(project);
        project.getMessageBus().connect(toolWindow.getDisposable()).subscribe(
                GradleDependencyCache.SYNC_COMPLETED,
                () -> ApplicationManager.getApplication().invokeLater(() -> {
                    if (isDisposed()) return;
                    // Multiple linked builds can finish syncing in a burst. Their snapshots
                    // are invalidated immediately; defer only the expensive UI reload.
                    syncRefreshAlarm.cancelAllRequests();
                    syncRefreshAlarm.addRequest(this::loadCached, 500);
                }));
    }

    private boolean isDisposed() {
        return project.isDisposed() || toolWindow.isDisposed();
    }

    private boolean isIdle() {
        return worker.get() == 0;
    }

    public boolean canCheckForUpdates() {
        return !isDisposed() && isIdle() && !GradleSyncState.isSyncing(project);
    }

    public boolean isOnlyUpdatable() {
        return tree.isOnlyUpdatable();
    }

    public void setOnlyUpdatable(boolean value) {
        if (canFilterUpdates()) tree.setOnlyUpdatable(value);
    }

    public boolean canFilterUpdates() {
        return !isDisposed() && isIdle() && tree.hasUpdates();
    }

    public void update() {
        if (isDisposed()) return;
        syncRefreshAlarm.cancelAllRequests();
        GradleDependencyCache.getInstance(project).invalidate();
        loadCached();
    }

    private void loadCached() {
        if (isDisposed()) return;
        if (!isIdle()) {
            pendingUpdate = true;
            return;
        }
        pendingUpdate = false;
        worker.set(1);

        updateList.clear();
        tree.showLoading();

        new Task.Backgroundable(project, "Load project " + project.getName(), true) {
            private BuildSnapshot snapshot;

            @Override
            public void run(@NotNull ProgressIndicator indicator) {
                snapshot = GradleDependencyCache.getInstance(project).get();
            }

            @Override
            public void onSuccess() {
                if (isDisposed()) return;
                var settings = AppSettings.getInstance();
                tree.showSnapshot(snapshot, (dependency, node) -> checkForUpdate(dependency, node, settings));
            }

            @Override
            public void onThrowable(@NotNull Throwable error) {
                catchError(null, error);
            }

            @Override
            public void onFinished() {
                finishWorker();
            }
        }.queue();
    }

    private void checkForUpdate(Dependency dependency, DefaultMutableTreeNode node, AppSettings settings) {
        dependency.setStatus("check for updates...");
        tree.refreshRow(node);
        var alreadyChecking = updateList.stream().anyMatch(e -> sameUpdateCheck(e, dependency));
        updateList.add(dependency);
        if (alreadyChecking) {
            updateList.stream()
                      .filter(e -> e != dependency && sameUpdateCheck(e, dependency) && e.getStatus() == null)
                      .findAny()
                      .ifPresent(e -> {
                          dependency.setLatestVersion(e.getLatestVersion());
                          dependency.setAvailableUpdates(e.getAvailableUpdates());
                          dependency.setError(e.getError());
                          dependency.setStatus(null);
                          tree.refreshRow(node);
                      });
            return;
        }

        worker.incrementAndGet();
        // Maven checks mutate a detached copy; publish all fields together on the EDT.
        var checked = new Dependency(dependency.getGroup(), dependency.getName(), dependency.getVersion());
        checked.setPluginId(dependency.getPluginId());
        checked.setBuildscriptPlugin(dependency.isBuildscriptPlugin());
        checked.setResolvedArtifacts(dependency.getResolvedArtifacts());
        checked.setError(dependency.getError());
        new Task.Backgroundable(project, "Check dependency updates", true) {
            @Override
            public void run(@NotNull ProgressIndicator indicator) {
                MavenUtils.checkForUpdate(checked, settings);
            }

            @Override
            public void onSuccess() {
                if (isDisposed()) return;
                dependency.setLatestVersion(checked.getLatestVersion());
                dependency.setAvailableUpdates(checked.getAvailableUpdates());
                dependency.setError(checked.getError());
                dependency.setStatus(null);
                updateList.stream()
                          .filter(e -> e != dependency && sameUpdateCheck(e, dependency))
                          .forEach(e -> {
                              e.setLatestVersion(dependency.getLatestVersion());
                              e.setAvailableUpdates(dependency.getAvailableUpdates());
                              e.setError(dependency.getError());
                              e.setStatus(null);
                          });
                tree.refreshRows(candidate -> sameUpdateCheck(candidate, dependency));
            }

            @Override
            public void onThrowable(@NotNull Throwable error) {
                dependency.setStatus(null);
                catchError(node, error);
            }

            @Override
            public void onFinished() {
                finishWorker();
            }
        }.queue();
    }

    private void finishWorker() {
        if (worker.decrementAndGet() != 0 || isDisposed()) return;
        if (pendingUpdate) {
            loadCached();
            return;
        }
        if (!tree.hasUpdates() && tree.isOnlyUpdatable()) tree.setOnlyUpdatable(false);
    }

    private static boolean sameUpdateCheck(Dependency first, Dependency second) {
        return first.sameUpdateCheck(second);
    }

    private void catchError(DefaultMutableTreeNode node, Throwable tr) {
        if (isDisposed()) return;
        var rootCause = ExceptionUtils.getRootCause(tr);
        if (rootCause == null) rootCause = tr;

        tree.showError(node, rootCause);

        LOG.error(tr);
    }
}
