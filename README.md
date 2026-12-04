Checking for new Gradle dependency updates
========================================

[![Java CI with Gradle](https://github.com/tarn2206/gradle-dependencies-checker/actions/workflows/gradle.yml/badge.svg)](https://github.com/tarn2206/gradle-dependencies-checker/actions/workflows/gradle.yml)
[![Codacy Badge](https://app.codacy.com/project/badge/Grade/fcd2dd6c76ab4cdfba496acbbbeda796)](https://app.codacy.com/gh/tarn2206/gradle-dependencies-checker/dashboard?utm_source=gh&utm_medium=referral&utm_content=&utm_campaign=Badge_grade)

Plugin Download page
----------------------------------------

<https://plugins.jetbrains.com/plugin/14243-check-for-dependency-updates>

JaCoCo tool updates
----------------------------------------

Projects applying the Gradle `jacoco` plugin appear under **Plugins** as
`jacoco:<toolVersion>`. Update checks use `org.jacoco:org.jacoco.core` Maven
metadata and the evaluated `jacoco.toolVersion`, including values supplied by
variables or convention plugins and Gradle's default when no value is set.
Different tool versions across subprojects are checked separately. This checks
the JaCoCo tool, not the core plugin bundled with Gradle. **Change to &lt;version&gt;**
can update literal `toolVersion` assignments inside `jacoco { ... }` or direct
`jacoco.toolVersion = ...` assignments in Groovy and Kotlin Gradle scripts.
Simple variable references (including shared Gradle properties) update their
declaration while keeping the reference intact. Catalog version references such as
`toolVersion = libs.versions.jacoco.get()` update the corresponding string in
the TOML `[versions]` section. Custom catalogs, renamed default catalogs, and
aliases containing hyphens or underscores are supported. Rich version constraints
are not rewritten. These assignments also support
editor warnings, navigation, shared-version previews, and Undo. Computed
expressions and implicit Gradle defaults are not automatically rewritten.

Editor warnings
----------------------------------------

In the dependency tree, double-click a dependency, press **Enter** or **F4**, or
choose **Go to Declaration** from its context menu. The IDE's Go to Declaration
shortcut also works while the tree has focus. Navigation uses current source
files and does not require an available update. Literal versions, local and
shared properties, version catalogs, and literal plugin IDs are supported.
On a module row (including the root project), Enter, F4, and Go to Declaration
open the beginning of that module's build file. Double-click only expands or
collapses the module. Navigation is disabled if its build file is missing.
When several declarations match, choose a file and line from the popup.
Declarations that cannot be resolved statically show a “No declaration found”
message; navigation does not modify files or trigger a dependency refresh.

For a dependency with an available update, right-click and choose
**Change to &lt;version&gt;** to edit its version declaration using the same quick
fix as the editor. Variables and catalog references stay intact. If several
declarations match, choose the one to update. Shared declarations are listed
once; changing one affects all its consumers. Edits support Undo/Redo, save the
changed file, and wait for successful Gradle sync before automatic refresh. Ambiguous
update summaries are not offered as version changes.

Before a tree **Change Version** edits a shared declaration, a preview lists the
statically resolved libraries and plugins affected, including other modules and
unused entries in the same catalog. Choose **Change Version** to confirm or
**Cancel** to leave files unchanged. Impact discovery runs in the background and
does not require update results for the other consumers. Computed references may
also be affected. If sources change while reviewing, run the action again to get
a fresh preview. Single-consumer declarations are updated without this dialog.

After **Check Dependency Updates** finishes, dependencies in `.gradle` and
`.gradle.kts` files receive a warning underline. Hover over the warning to see
the available version. The inspection
can be configured under **Editor > Inspections > Gradle > Gradle dependency update available**.

At an alias or variable reference, use **Go to version declaration** in the
warning tooltip or Alt+Enter to open and select the original version without
changing it. This follows local variables, `gradle.properties`, root extra
properties, and catalog `version.ref` declarations. At a warning on a literal
version, use **Change to &lt;version&gt;** to update it. The quick fix preserves
quotes and dependency references. Shared version declarations affect all their
consumers. Changes support Undo; stale actions do not overwrite a manually edited
version. Ambiguous update summaries are shown without a quick fix.

When a file has multiple distinct version declarations to update, choose
**Update all dependencies in file** from any dependency warning's Alt+Enter menu.
This updates the dependencies referenced in that file, including their original
catalog/property declarations, as one undoable operation. Repeated references are
updated once. The bulk action is unavailable if any update is ambiguous or shared
version declarations require conflicting versions. If a target was manually edited
after the warning appeared, the whole operation is skipped without partial changes.
After a successful single or bulk update, changed files are saved. With automatic
refresh enabled, old editor warnings are cleared and the tree shows
**Waiting for Gradle sync**. The plugin checks updates once after Gradle sync
succeeds, after all overlapping syncs and any older check have finished.
Failed or cancelled syncs leave it waiting. Old check results are discarded.
Navigation and stale actions that do not change files do not request a refresh.
Undo and Redo also save the restored files and wait for another successful sync.
Manual file saves do not trigger a dependency check or source comparison. The
plugin listens to Gradle sync events: sync start clears outdated results, and
successful completion schedules one automatic check.

Enable **Automatically refresh dependency updates** in Settings to refresh after
successful Gradle sync. This option is off by default. Enabling it marks results
as waiting for sync. The manual Refresh action remains available while no check
or Gradle sync is running, including when changes are waiting to be synced;
it reads the saved build files directly.

Supported declarations include literal `group:name:version` strings, `$version`
and `${version}` interpolation, and `"group:name:" + version`. Versions can come
from literal `val`/`var`/`def` assignments, Groovy `ext`, Kotlin `extra`, or
`gradle.properties`. Root build extra properties are also available to subprojects.
Local version declarations used by an outdated dependency are highlighted too.

Version catalogs (`*.versions.toml`) support library coordinates, `module`,
`group`/`name`, inline versions, `version.ref`, and plugin IDs. Both the alias and
its version declaration are highlighted, including shared versions. In build
scripts, `libs.*`, `libs.plugins.*`, and `libs.bundles.*` resolve against the build's
`gradle/libs.versions.toml` (hyphens and underscores become accessor dots).
Custom accessor names are read from `settings.gradle` or `settings.gradle.kts`:
`defaultLibrariesExtensionName = "deps"` (or `.set("deps")`) renames the default
catalog, and `versionCatalogs { create("tools") { from(files("gradle/tools.toml")) } }`
registers an additional catalog. Groovy's `tools { from(files("gradle/tools.toml")) }`
syntax is also supported. Library, plugin and bundle accessors use their own
catalog, including in subprojects. Imported TOML files can have any filename.

Matching uses statically readable values and the last completed update check;
unknown expressions are skipped. Computed versions, dependency map notation,
rich version constraints, published catalogs, and computed catalog names or paths
are not supported.

Direct dependency integration test
----------------------------------------

Run from the repository root with a JDK supported by the Gradle wrapper (for
example, JDK 21). No PowerShell or other additional runtime is required.

macOS/Linux:

```sh
./gradlew -p tests testDirectDependencies --offline --no-configuration-cache
```

Windows (Command Prompt or PowerShell):

```text
.\gradlew.bat -p tests testDirectDependencies --offline --no-configuration-cache
```

The standalone build in `tests` uses an offline Maven fixture and does not load
the plugin build or download IDE dependencies. The wrapper downloads its Gradle
distribution on first use, so network access is needed until that distribution
is cached. Fixture files and results are written under `tests/build`.
To use an installed Gradle instead, replace the wrapper command with `gradle`.
