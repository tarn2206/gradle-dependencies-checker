package com.github.tarn2206.tooling;

import java.io.File;
import java.util.List;

import lombok.NonNull;

/**
 * @author tarn on 09 March 2022 16:49
 */
public record ProjectInfo(String name, File buildFile, List<ProjectInfo> children)
{
    @Override
    public @NonNull String toString()
    {
        return name;
    }
}
