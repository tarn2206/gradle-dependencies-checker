package com.github.tarn2206.state;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Created by t@rn on Dec 4, 2026 07:41
 */
@Getter
@Setter
@AllArgsConstructor
@NoArgsConstructor
public class Repo {
    private boolean active;
    private String name;
    private String url;
}
