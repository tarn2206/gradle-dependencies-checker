package com.github.tarn2206.editor;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Predicate;
import java.util.regex.Pattern;

import com.intellij.codeInspection.LocalInspectionTool;
import com.intellij.codeInspection.LocalQuickFix;
import com.intellij.codeInspection.ProblemHighlightType;
import com.intellij.codeInspection.ProblemsHolder;
import com.intellij.openapi.editor.colors.CodeInsightColors;
import com.intellij.openapi.editor.colors.TextAttributesKey;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.util.TextRange;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiElementVisitor;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import com.intellij.psi.search.FilenameIndex;
import com.intellij.psi.search.GlobalSearchScope;
import org.jetbrains.annotations.NotNull;

public final class DependencyUpdateInspection extends LocalInspectionTool {
    static final TextAttributesKey UPDATE = TextAttributesKey.createTextAttributesKey("GRADLE_DEPENDENCY_UPDATE", CodeInsightColors.GENERIC_SERVER_ERROR_OR_WARNING);
    public static final String SETTINGS_GRADLE = "settings.gradle";
    public static final String SETTINGS_GRADLE_KTS = "settings.gradle.kts";

    private record Source(PsiFile file, DependencyDeclarations.Value value) { }

    @Override
    public @NotNull PsiElementVisitor buildVisitor(@NotNull ProblemsHolder holder, boolean isOnTheFly) {
        return new PsiElementVisitor() {
            @Override
            public void visitFile(@NotNull PsiFile file) {
                var catalogFile = isCatalogFile(file);
                if (!catalogFile && !file.getName().endsWith(".gradle") && !file.getName().endsWith(".gradle.kts"))
                    return;
                var updates = file.getProject().getService(DependencyUpdateHighlights.class).getUpdates();
                if (updates.isEmpty()) return;

                var sources = new HashMap<String, Source>();
                var marks = findMarks(file, catalogFile, sources, updates);

                var allTargets = new ArrayList<ChangeDependencyVersionFix.Target>();
                var canUpdateAll = true;
                for (var mark : marks) {
                    var targets = targets(mark, sources);
                    if (targets.isEmpty()) canUpdateAll = false;
                    allTargets.addAll(targets);
                }
                var updateAll = canUpdateAll ? ChangeDependencyVersionFix.updateAll(allTargets) : null;
                for (var mark : marks) {
                    var problem = holder.getManager()
                                        .createProblemDescriptor(file,
                                                                 new TextRange(mark.start(), mark.end()),
                                                                 mark.tooltip(),
                                                                 ProblemHighlightType.GENERIC_ERROR_OR_WARNING,
                                                                 isOnTheFly,
                                                                 fixes(mark, sources, updateAll));
                    problem.setTextAttributes(UPDATE);
                    holder.registerProblem(problem);
                }
            }
        };
    }

    boolean isCatalogFile(PsiFile file) {
        var catalogFile = file.getName().endsWith(".versions.toml");
        if (!catalogFile && file.getName().endsWith(".toml")) {
            var root = buildRoot(file);
            Predicate<String> matcher = path -> root != null && file.getVirtualFile() != null
                                                && file.getVirtualFile().equals(root.findFileByRelativePath(path));
            catalogFile = catalogFiles(file, root).values().stream().anyMatch(matcher);
        }
        return catalogFile;
    }

    List<DependencyDeclarationNavigation.Target> declarationTargets(PsiFile file, String coordinate) {
        var sources = new HashMap<String, Source>();
        // Reuse source resolution with a valid placeholder version; navigation never applies these edits.
        var marks = findMarks(file, false, sources, Map.of(coordinate, "0"));
        var result = new ArrayList<DependencyDeclarationNavigation.Target>();
        for (var mark : marks) {
            var declarations = targets(mark, sources);
            if (declarations.isEmpty()) {
                result.add(new DependencyDeclarationNavigation.Target(file, new TextRange(mark.start(), mark.end())));
            } else {
                for (var declaration : declarations) {
                    result.add(new DependencyDeclarationNavigation.Target(declaration.file(), declaration.range()));
                }
            }
        }
        return result;
    }

    private List<DependencyDeclarations.Mark> findMarks(PsiFile file, boolean catalogFile, Map<String, Source> sources,
                                                        Map<String, String> updates) {
        List<DependencyDeclarations.Mark> marks;
        sources.put("", new Source(file, null));
        if (catalogFile) {
            var catalog = DependencyDeclarations.catalog(file.getText());
            marks = DependencyDeclarations.catalogMarks(catalog, updates == null ? allUpdates(List.of(), List.of(catalog)) : updates);
            if (updates != null && updates.keySet().stream().anyMatch(key -> key.startsWith("org.jacoco:org.jacoco.core:"))) {
                var combined = new ArrayList<>(marks);
                combined.addAll(jacocoCatalogMarks(file, updates));
                marks = DependencyDeclarations.merge(combined);
            }
        } else {
            var root = buildRoot(file);
            var catalogs = findCatalogFiles(file, root, sources);
            var variables = new HashMap<String, String>();
            addProperties(variables, sources, findFile(file, root, "gradle.properties"));
            for (var name : List.of("build.gradle", "build.gradle.kts")) {
                var buildFile = findBuildFile(file, root, name);
                if (buildFile != null)
                    DependencyDeclarations.exportedVariables(buildFile.getText()).forEach((key, value) -> {
                        variables.put(key, value.text());
                        sources.put("variable:" + key, new Source(buildFile, value));
                    });
            }
            var parent = file.getVirtualFile() == null ? null : file.getVirtualFile().getParent();
            if (!Objects.equals(parent, root))
                addProperties(variables, sources, findFile(file, parent, "gradle.properties"));
            if (updates == null) {
                var coordinates = DependencyDeclarations.scriptCoordinates(file.getText(), variables, catalogs);
                updates = allUpdates(coordinates, catalogs.values());
            }
            marks = DependencyDeclarations.scriptMarks(file.getText(), variables, catalogs, updates);
        }
        return marks;
    }

    private List<DependencyDeclarations.Mark> jacocoCatalogMarks(PsiFile catalogFile, Map<String, String> updates) {
        var result = new ArrayList<DependencyDeclarations.Mark>();
        var project = catalogFile.getProject();
        var scope = GlobalSearchScope.projectScope(project);
        var scripts = new ArrayList<>(FilenameIndex.getAllFilesByExt(project, "gradle", scope));
        scripts.addAll(FilenameIndex.getAllFilesByExt(project, "kts", scope));
        var root = buildRoot(catalogFile);
        var catalogSources = new HashMap<String, Source>();
        var catalogs = findCatalogFiles(catalogFile, root, catalogSources);
        for (var virtualFile : scripts) {
            ProgressManager.checkCanceled();
            if (!virtualFile.getName().endsWith(".gradle") && !virtualFile.getName().endsWith(".gradle.kts")) continue;
            var script = PsiManager.getInstance(project).findFile(virtualFile);
            if (script == null || !Objects.equals(root, buildRoot(script))) continue;
            for (var mark : JacocoToolDeclarations.marks(script.getText(), Map.of(), catalogs, updates)) {
                for (var edit : mark.edits()) {
                    var source = catalogSources.get(edit.source());
                    if (source == null || !source.file().equals(catalogFile)) continue;
                    var localEdit = new DependencyDeclarations.Edit("", edit.start(), edit.end(), edit.expected(), edit.replacement());
                    result.add(new DependencyDeclarations.Mark(edit.start(), edit.end(), List.of(localEdit),
                                                               mark.latest(), mark.updateDetails()));
                }
            }
        }
        return result;
    }

    private static Map<String, String> allUpdates(List<String> coordinates, Iterable<DependencyDeclarations.Catalog> catalogs) {
        var updates = new HashMap<String, String>();
        coordinates.forEach(coordinate -> updates.put(coordinate, "0"));
        for (var catalog : catalogs)
            catalog.libraries().values().forEach(library -> updates.put(library.coordinate(), "0"));
        return updates;
    }

    List<String> versionConsumers(PsiFile file, ChangeDependencyVersionFix.Target target) {
        var sources = new HashMap<String, Source>();
        // Null updates enumerates every statically resolved consumer, even without an available update.
        var marks = findMarks(file, isCatalogFile(file), sources, null);
        return marks.stream().filter(mark -> targets(mark, sources).stream()
                                                                   .anyMatch(candidate -> candidate.file().equals(target.file())
                                                                                          && candidate.range().equals(target.range())))
                    .flatMap(mark -> mark.updateDetails().stream())
                    .map(detail -> consumerLabel(detail, target.replacement()))
                    .distinct().toList();
    }

    private static String consumerLabel(String detail, String version) {
        var separator = detail.indexOf(' ');
        var coordinate = detail.substring(0, separator);
        var colon = coordinate.indexOf(':');
        var plugin = colon > 0 && coordinate.substring(colon + 1).equals(coordinate.substring(0, colon) + ".gradle.plugin");
        return (plugin ? "Plugin " + coordinate.substring(0, colon) : "Library " + coordinate)
               + detail.substring(separator, detail.lastIndexOf(' ') + 1) + version;
    }

    private Map<String, DependencyDeclarations.Catalog> findCatalogFiles(PsiFile file, VirtualFile root, Map<String, Source> sources) {
        var catalogs = new HashMap<String, DependencyDeclarations.Catalog>();
        catalogFiles(file, root).forEach((name, path) -> {
            var catalogPsi = findFile(file, root, path);
            if (catalogPsi != null) {
                catalogs.put(name, DependencyDeclarations.catalog(catalogPsi.getText()));
                sources.put("catalog:" + name, new Source(catalogPsi, null));
            }
        });
        return catalogs;
    }

    private PsiFile findBuildFile(PsiFile file, VirtualFile root, String name) {
        var child = root == null ? null : root.findChild(name);
        if (child != null && child.equals(file.getVirtualFile())) return null;
        return findFile(file, root, name);
    }

    private static LocalQuickFix[] fixes(DependencyDeclarations.Mark mark, Map<String, Source> sources,
                                         ChangeDependencyVersionFix updateAll) {
        var targets = targets(mark, sources);
        if (targets.isEmpty()) return LocalQuickFix.EMPTY_ARRAY;

        var unique = targets.stream().distinct().toList();
        var currentFile = sources.get("").file();
        var warningRange = new TextRange(mark.start(), mark.end());
        var atDeclaration = unique.stream().allMatch(target -> target.file().equals(currentFile)
                                                               && warningRange.contains(target.range()));
        var fixes = new ArrayList<LocalQuickFix>();
        if (atDeclaration) {
            fixes.add(new ChangeDependencyVersionFix(mark.latest(), unique));
        } else {
            for (var target : unique) fixes.add(new GoToVersionDeclarationFix(target, unique.size() > 1));
        }
        if (updateAll != null) fixes.add(updateAll);
        return fixes.toArray(LocalQuickFix[]::new);
    }

    List<ChangeDependencyVersionFix.Target> versionChangeTargets(PsiFile file, String coordinate, String version) {
        var sources = new HashMap<String, Source>();
        var marks = findMarks(file, false, sources, Map.of(coordinate, version));
        return marks.stream().flatMap(mark -> targets(mark, sources).stream()).distinct().toList();
    }

    private static List<ChangeDependencyVersionFix.Target> targets(DependencyDeclarations.Mark mark,
                                                                   Map<String, Source> sources) {
        var targets = new ArrayList<ChangeDependencyVersionFix.Target>();
        for (var edit : mark.edits()) {
            var source = sources.get(edit.source());
            if (source == null) return List.of();
            int offset = source.value() == null ? 0 : source.value().start();
            var range = new TextRange(offset + edit.start(), offset + edit.end());
            targets.add(new ChangeDependencyVersionFix.Target(source.file(), range, edit.expected(), edit.replacement()));
        }
        return targets;
    }

    private static Map<String, String> catalogFiles(PsiFile context, VirtualFile root) {
        var settings = root != null && root.findChild(SETTINGS_GRADLE) != null ? SETTINGS_GRADLE : SETTINGS_GRADLE_KTS;
        return CatalogSettings.files(read(context, root, settings));
    }

    private static VirtualFile buildRoot(PsiFile file) {
        var virtualFile = file.getVirtualFile();
        var directory = virtualFile == null ? null : virtualFile.getParent();
        var fallback = directory;
        while (directory != null) {
            if (directory.findChild(SETTINGS_GRADLE) != null || directory.findChild(SETTINGS_GRADLE_KTS) != null)
                return directory;
            if (directory.findFileByRelativePath("gradle/libs.versions.toml") != null) fallback = directory;
            if (directory.getPath().equals(file.getProject().getBasePath())) break;
            directory = directory.getParent();
        }
        return fallback;
    }

    private static String read(PsiFile context, VirtualFile directory, String path) {
        var psi = findFile(context, directory, path);
        return psi == null ? "" : psi.getText();
    }

    private static PsiFile findFile(PsiFile context, VirtualFile directory, String path) {
        var file = directory == null ? null : directory.findFileByRelativePath(path);
        return file == null ? null : PsiManager.getInstance(context.getProject()).findFile(file);
    }

    private static void addProperties(Map<String, String> variables, Map<String, Source> sources, PsiFile file) {
        if (file == null) return;
        var matcher = Pattern.compile("(?m)^[ \\t\\f]*+([\\w.]++)[ \\t\\f]*+[=:][ \\t]*+([^\\r\\n]*)$").matcher(file.getText());
        while (matcher.find()) {
            var text = matcher.group(2).stripTrailing();
            variables.put(matcher.group(1), text);
            var value = new DependencyDeclarations.Value(text, matcher.start(2), matcher.start(2) + text.length());
            sources.put("variable:" + matcher.group(1), new Source(file, value));
        }
    }
}
