package com.github.tarn2206;

import com.github.tarn2206.state.AppSettingsState;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.PersistentStateComponent;
import com.intellij.openapi.components.State;
import com.intellij.openapi.components.Storage;
import com.intellij.util.xmlb.XmlSerializerUtil;
import lombok.Getter;
import org.jetbrains.annotations.NotNull;

@Getter
@State(name = "DependenciesCheckerSettings", storages = @Storage("dependencies-checker.xml"))
public class AppSettings implements PersistentStateComponent<AppSettingsState> {
    private final AppSettingsState state = new AppSettingsState();

    public static AppSettingsState getInstance() {
        return ApplicationManager.getApplication().getService(AppSettings.class).getState();
    }

    @Override
    public void loadState(@NotNull AppSettingsState from) {
        XmlSerializerUtil.copyBean(from, state);
        state.restoreDefaults();
    }
}
