package com.github.tarn2206.editor;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Conservative text matching, independent of optional Groovy, Kotlin and TOML plugins.
 */
final class DependencyDeclarations {
    private static final String VERSIONS = "versions";
    private static final String LIBRARIES = "libraries";
    private static final String PLUGINS = "plugins";
    private static final String VERSION = "version";
    private static final Pattern STRING = Pattern.compile("(['\"])([^'\"\\r\\n]*+)\\1");
    private static final Pattern VARIABLE = Pattern.compile("(?m)(?:^|[;{}\\n])[ \\t\\f]*+(?:(?:val|var|def)\\s++)?(?:ext\\.)?(\\w++)\\s*+(?::\\s*+String\\s*+)?=\\s*+(['\"])([^'\"\\r\\n]*+)\\2");
    private static final Pattern EXTRA = Pattern.compile("(?:extra|ext)\\[(['\"])(\\w++)\\1]\\s*+=\\s*+(['\"])([^'\"\\r\\n]*+)\\3");
    private static final Pattern DELEGATED_EXTRA = Pattern.compile("\\b(?:val|var)\\s++(\\w++)\\s++by\\s++extra\\((['\"])([^'\"\\r\\n]*+)\\2\\)");
    private static final Pattern INTERPOLATION = Pattern.compile("\\$\\{([\\w.]++)}|\\$([\\w.]++)");
    private static final Pattern ENTRY = Pattern.compile("(?m)^[ \\t\\f]*+([\\w.-]++)[ \\t\\f]*+=\\s*+(\\{(?:[^{}]|\\{[^{}]*+})*+}|\"[^\"\\r\\n]*+\"|'[^'\\r\\n]*+'|\\[[^]]*+])");
    private static final Pattern FIELD = Pattern.compile("(?<![\\w.-])([\\w.-]++)\\s*+=\\s*+(['\"])([^'\"]*+)\\2");
    private static final Pattern SECTION = Pattern.compile("(?m)^[ \\t\\f]*+\\[(\\w++)][ \\t\\f]*+$");
    private static final Pattern NESTED_VERSION = Pattern.compile("version\\s*+=\\s*+\\{");
    private static final Pattern ALIAS = Pattern.compile("(?<![\\w.])([A-Za-z]\\w*+)\\.(\\w++(?:\\.\\w++)*+)");
    private static final Pattern VERSION_SUFFIX = Pattern.compile("\\s*+\\+\\s*+(\\w++)(?![\\w.])");
    private static final List<Pattern> EXPORTED_ASSIGNMENTS = List.of(
            Pattern.compile("\\bext\\.(\\w++)\\s*+="),
            Pattern.compile("(?:extra|ext)\\[['\"](\\w++)['\"]]\\s*+="),
            Pattern.compile("\\b(?:val|var)\\s++(\\w++)\\s++by\\s++extra\\("));
    private static final Pattern EXPORTED_BLOCK = Pattern.compile("\\bext\\s*+\\{([^{}]*+)}");

    record Edit(String source, int start, int end, String expected, String replacement) { }

    record Mark(int start, int end, List<Edit> edits, String latest, List<String> updateDetails) {
        Mark(int start, int end, List<Edit> edits, String latest, String coordinate) {
            this(start, end, edits, latest,
                 List.of(coordinate.substring(0, coordinate.lastIndexOf(':')) + " "
                         + coordinate.substring(coordinate.lastIndexOf(':') + 1) + " → " + latest));
        }

        String tooltip() {
            return "Dependency update is available: " + String.join("; ", updateDetails);
        }
    }

    record Value(String text, int start, int end) { }

    record Library(String coordinate, Value declaration, Value version) { }

    record Catalog(Map<String, Library> libraries, Map<String, List<String>> bundles, Map<String, Value> versions) { }

    private record ResolvedCoordinate(String text, int end, List<String> variables) { }

    static String withoutComments(String source, boolean toml) {
        var result = new StringBuilder(source);
        int i = 0;
        while (i < source.length()) {
            var ch = source.charAt(i);
            if (ch == '\'' || ch == '"') {
                i = quotedEnd(source, i);
            } else {
                int end = commentEnd(source, i, toml);
                maskRange(result, i, end, true);
                i = end > i ? end : i + 1;
            }
        }
        return result.toString();
    }

    private static int quotedEnd(String source, int start) {
        char quote = source.charAt(start);
        int i = start + 1;
        while (i < source.length()) {
            char ch = source.charAt(i++);
            if (ch == '\\' && quote == '"') i++;
            else if (ch == quote) return i;
        }
        return source.length();
    }

    private static int commentEnd(String source, int start, boolean toml) {
        boolean line = toml ? source.charAt(start) == '#' : source.startsWith("//", start);
        boolean block = !toml && source.startsWith("/*", start);
        if (!line && !block) return start;
        int end = line ? source.indexOf('\n', start) : source.indexOf("*/", start + 2);
        if (end < 0) return source.length();
        return block ? end + 2 : end;
    }

    private static void maskRange(StringBuilder text, int start, int end, boolean preserveNewlines) {
        for (int i = start; i < end; i++) {
            char ch = text.charAt(i);
            if (!preserveNewlines || (ch != '\n' && ch != '\r')) text.setCharAt(i, ' ');
        }
    }

    static Map<String, Value> variables(String source) {
        var text = withoutComments(source, false);
        var values = new HashMap<String, Value>();
        var ambiguous = new HashSet<String>();
        var matcher = VARIABLE.matcher(text);
        while (matcher.find()) putVariable(values, ambiguous, matcher.group(1),
                                           new Value(matcher.group(3), matcher.start(3), matcher.end(3)));
        matcher = EXTRA.matcher(text);
        while (matcher.find()) putVariable(values, ambiguous, matcher.group(2), matchedValue(matcher, 4, 0));
        matcher = DELEGATED_EXTRA.matcher(text);
        while (matcher.find()) putVariable(values, ambiguous, matcher.group(1), matchedValue(matcher, 3, 0));
        ambiguous.forEach(values::remove);
        return values;
    }

    private static void putVariable(Map<String, Value> values, Set<String> ambiguous, String name, Value value) {
        if (values.putIfAbsent(name, value) != null) ambiguous.add(name);
    }

    static Map<String, Value> exportedVariables(String source) {
        var text = withoutComments(source, false);
        var all = variables(text);
        var exported = new HashMap<String, Value>();
        for (var pattern : EXPORTED_ASSIGNMENTS) {
            var assignments = pattern.matcher(text);
            while (assignments.find()) {
                var name = assignments.group(1);
                if (all.containsKey(name)) exported.put(name, all.get(name));
            }
        }
        var blocks = EXPORTED_BLOCK.matcher(text);
        while (blocks.find()) {
            variables(blocks.group(1)).keySet().forEach(name -> {
                if (all.containsKey(name)) exported.put(name, all.get(name));
            });
        }
        return exported;
    }

    static Catalog catalog(String source) {
        var text = withoutComments(source, true);
        var libraries = new LinkedHashMap<String, Library>();
        var bundles = new LinkedHashMap<String, List<String>>();
        var sections = sections(text);
        var versions = catalogVersions(text, sections);
        for (var part : sections) {
            readCatalogSection(text, sections, part, versions, libraries, bundles);
        }
        var accessors = new HashMap<String, Value>();
        versions.forEach((name, value) -> accessors.put(accessor(name), value));
        return new Catalog(Map.copyOf(libraries), Map.copyOf(bundles), Map.copyOf(accessors));
    }

    private static List<Value> sections(String text) {
        var sections = new ArrayList<Value>();
        var section = SECTION.matcher(text);
        while (section.find()) sections.add(new Value(section.group(1), section.start(), section.end()));
        return sections;
    }

    private static Map<String, Value> catalogVersions(String text, List<Value> sections) {
        var versions = new HashMap<String, Value>();
        // Resolve versions before libraries regardless of section order.
        for (var part : sections) {
            if (!part.text().equals(VERSIONS)) continue;
            var entry = ENTRY.matcher(sectionText(text, sections, part));
            while (entry.find()) {
                var value = literal(entry.group(2), part.end() + entry.start(2));
                if (value != null) versions.put(entry.group(1), value);
            }
        }
        return versions;
    }

    private static void readCatalogSection(String text, List<Value> sections, Value part,
                                           Map<String, Value> versions, Map<String, Library> libraries,
                                           Map<String, List<String>> bundles) {
        var entry = ENTRY.matcher(sectionText(text, sections, part));
        while (entry.find()) {
            var declaration = matchedValue(entry, 1, part.end());
            var body = matchedValue(entry, 2, part.end());
            if (part.text().equals("bundles")) {
                bundles.put(accessor(declaration.text()), bundleMembers(body.text()));
            } else if (part.text().equals(LIBRARIES) || part.text().equals(PLUGINS)) {
                var library = catalogLibrary(part.text(), declaration, body, versions);
                if (library == null) continue;
                var key = accessor(declaration.text());
                if (part.text().equals(PLUGINS)) key = "plugins." + key;
                libraries.put(key, library);
            }
        }
    }

    private static List<String> bundleMembers(String body) {
        var members = new ArrayList<String>();
        var member = STRING.matcher(body);
        while (member.find()) members.add(accessor(member.group(2)));
        return List.copyOf(members);
    }

    private static Library catalogLibrary(String section, Value declaration, Value body, Map<String, Value> versions) {
        var direct = literal(body.text(), body.start());
        if (direct != null && section.equals(LIBRARIES)) return new Library(direct.text(), declaration, direct);
        var fields = catalogFields(body);
        var version = catalogVersion(body.text(), fields, versions);
        if (version == null) return null;
        var module = catalogModule(section, fields);
        return module == null ? null : new Library(module + ":" + version.text(), declaration, version);
    }

    private static Map<String, Value> catalogFields(Value body) {
        var fields = new HashMap<String, Value>();
        var field = FIELD.matcher(body.text());
        while (field.find()) fields.put(field.group(1), matchedValue(field, 3, body.start()));
        return fields;
    }

    private static Value catalogVersion(String body, Map<String, Value> fields, Map<String, Value> versions) {
        var ref = fields.get("version.ref");
        if (ref == null && NESTED_VERSION.matcher(body).find()) ref = fields.get("ref");
        return ref == null ? fields.get(VERSION) : versions.get(ref.text());
    }

    private static String catalogModule(String section, Map<String, Value> fields) {
        if (section.equals(PLUGINS)) {
            var id = fields.get("id");
            return id == null ? null : id.text() + ":" + id.text() + ".gradle.plugin";
        }
        if (fields.containsKey("module")) return fields.get("module").text();
        if (fields.containsKey("group") && fields.containsKey("name")) {
            return fields.get("group").text() + ":" + fields.get("name").text();
        }
        return null;
    }

    private static Value matchedValue(Matcher matcher, int group, int offset) {
        return new Value(matcher.group(group), offset + matcher.start(group), offset + matcher.end(group));
    }

    private static String sectionText(String text, List<Value> sections, Value section) {
        int index = sections.indexOf(section);
        return text.substring(section.end(),
                              index + 1 < sections.size() ? sections.get(index + 1).start() : text.length());
    }

    private static Value literal(String text, int offset) {
        var matcher = STRING.matcher(text);
        return matcher.matches() ? new Value(matcher.group(2),
                                             offset + matcher.start(2), offset + matcher.end(2)) : null;
    }

    private static String accessor(String alias) {
        return alias.replace('-', '.').replace('_', '.');
    }

    static List<Mark> catalogMarks(Catalog catalog, Map<String, String> updates) {
        var marks = new ArrayList<Mark>();
        for (var library : catalog.libraries().values()) {
            var latest = updates.get(library.coordinate());
            if (latest == null) continue;
            var edits = versionEdits("", library.version(), latest);
            marks.add(new Mark(library.declaration().start(), library.declaration().end(), edits, latest, library.coordinate()));
            marks.add(new Mark(library.version().start(), library.version().end(), edits, latest, library.coordinate()));
        }
        return merge(marks);
    }

    static List<Mark> scriptMarks(String source, Map<String, String> externalVariables,
                                  Catalog catalog, Map<String, String> updates) {
        return scriptMarks(source, externalVariables, Map.of("libs", catalog), updates);
    }

    static List<String> scriptCoordinates(String source, Map<String, String> externalVariables, Map<String, Catalog> catalogs) {
        var values = new HashMap<>(externalVariables);
        variables(source).forEach((name, value) -> values.put(name, value.text()));
        var text = withoutComments(source, false);
        var strings = STRING.matcher(text);
        var coordinates = new ArrayList<String>();
        while (strings.find()) {
            var coordinate = resolveCoordinate(text, strings, values);
            if (coordinate != null && coordinate.text().matches("[^:\\s]+:[^:\\s]+:[^:\\s]+"))
                coordinates.add(coordinate.text());
        }
        for (var mark : JacocoToolDeclarations.marks(source, externalVariables, catalogs, null)) {
            coordinates.add("org.jacoco:org.jacoco.core:" + mark.edits().getFirst().expected());
        }
        return coordinates;
    }

    static List<Mark> scriptMarks(String source, Map<String, String> externalVariables,
                                  Map<String, Catalog> catalogs, Map<String, String> updates) {
        var text = withoutComments(source, false);
        var strings = STRING.matcher(text);
        var marks = findMarks(source, text, strings, externalVariables, updates);
        marks.addAll(JacocoToolDeclarations.marks(source, externalVariables, catalogs, updates));
        addCatalogMarks(marks, maskStrings(text), catalogs, updates);
        return merge(marks);
    }

    static String maskStrings(String text) {
        // Mask strings as well as comments before looking for catalog accessors.
        var code = new StringBuilder(text);
        int i = 0;
        while (i < text.length()) {
            char ch = text.charAt(i);
            if (ch == '"' || ch == '\'') {
                int end = quotedEnd(text, i);
                maskRange(code, i, end, false);
                i = end;
            } else {
                i++;
            }
        }
        return code.toString();
    }

    private static void addCatalogMarks(List<Mark> marks, String code, Map<String, Catalog> catalogs,
                                        Map<String, String> updates) {
        var aliases = ALIAS.matcher(code);
        while (aliases.find()) {
            var catalog = catalogs.get(aliases.group(1));
            if (catalog == null) continue;
            var alias = aliases.group(2);
            if (alias.endsWith(".get")) alias = alias.substring(0, alias.length() - 4);
            var members = alias.startsWith("bundles.")
                          ? catalog.bundles().getOrDefault(alias.substring(8), List.of()) : List.of(alias);
            for (var member : members) {
                addCatalogMark(marks, aliases, catalog.libraries().get(member), updates);
            }
        }
    }

    private static void addCatalogMark(List<Mark> marks, Matcher alias, Library library, Map<String, String> updates) {
        if (library == null) return;
        var latest = updates.get(library.coordinate());
        if (latest == null) return;
        var edits = versionEdits("catalog:" + alias.group(1), library.version(), latest);
        marks.add(new Mark(alias.start(), alias.end(), edits, latest, library.coordinate()));
    }

    private static List<Mark> findMarks(String source, String text, Matcher strings,
                                        Map<String, String> externalVariables, Map<String, String> updates) {
        var local = variables(source);
        var values = new HashMap<>(externalVariables);
        local.forEach((name, value) -> values.put(name, value.text()));

        var marks = new ArrayList<Mark>();
        while (strings.find()) {
            var coordinate = resolveCoordinate(text, strings, values);
            if (coordinate == null) continue;
            var latest = updates.get(coordinate.text());
            if (latest == null) continue;
            var edits = coordinateEdits(strings, coordinate, local, values, latest);
            marks.add(new Mark(strings.start(2), coordinate.end(), edits, latest, coordinate.text()));
            addVariableMarks(marks, coordinate, local, edits, latest);
        }
        return marks;
    }

    private static ResolvedCoordinate resolveCoordinate(String text, Matcher strings, Map<String, String> values) {
        var coordinate = strings.group(2);
        var used = new ArrayList<String>();
        int end = strings.end(2);
        if (coordinate.endsWith(":")) {
            var suffix = VERSION_SUFFIX.matcher(text);
            suffix.region(strings.end(), text.length());
            if (suffix.lookingAt() && values.containsKey(suffix.group(1))) {
                used.add(suffix.group(1));
                coordinate += values.get(suffix.group(1));
                end = suffix.end();
            }
        }
        if (strings.group(1).equals("\"")) coordinate = interpolate(coordinate, values, used);
        return coordinate == null ? null : new ResolvedCoordinate(coordinate, end, used);
    }

    private static String interpolate(String coordinate, Map<String, String> values, List<String> used) {
        var interpolation = INTERPOLATION.matcher(coordinate);
        var resolved = new StringBuilder();
        while (interpolation.find()) {
            var name = interpolation.group(1);
            if (name == null) name = interpolation.group(2);
            name = variableName(name);
            var value = values.get(name);
            if (value == null) return null;
            interpolation.appendReplacement(resolved, Matcher.quoteReplacement(value));
            used.add(name);
        }
        interpolation.appendTail(resolved);
        return resolved.toString();
    }

    private static String variableName(String name) {
        if (name.startsWith("project.")) name = name.substring("project.".length());
        if (name.startsWith("ext.")) name = name.substring("ext.".length());
        return name;
    }

    private static List<Edit> coordinateEdits(Matcher strings, ResolvedCoordinate coordinate,
                                              Map<String, Value> local, Map<String, String> values, String latest) {
        var used = coordinate.variables();
        if (used.isEmpty()) return versionEdits("", matchedValue(strings, 2, 0), latest);
        if (used.size() != 1) return List.of();
        var name = used.getFirst();
        var value = values.get(name);
        // Only replace a variable that supplies the entire version, never group/artifact fragments.
        var original = strings.group(2);
        var colon = original.lastIndexOf(':');
        var versionExpression = colon < 0 ? "" : original.substring(colon + 1);
        boolean entireVersion = coordinate.end() > strings.end(2) || INTERPOLATION.matcher(versionExpression).matches();
        if (!coordinate.text().endsWith(":" + value) || !entireVersion) return List.of();
        var declaration = local.get(name);
        return declaration == null
               ? versionEdits("variable:" + name, new Value(value, 0, value.length()), latest)
               : versionEdits("", declaration, latest);
    }

    private static void addVariableMarks(List<Mark> marks, ResolvedCoordinate coordinate, Map<String, Value> local,
                                         List<Edit> edits, String latest) {
        for (var name : coordinate.variables()) {
            var declaration = local.get(name);
            if (declaration != null) {
                marks.add(new Mark(declaration.start(), declaration.end(), edits, latest, coordinate.text()));
            }
        }
    }

    private static List<Edit> versionEdits(String source, Value value, String latest) {
        // Update summaries can describe multiple resolutions or substituted coordinates.
        // Such summaries are not version strings and must never be inserted into source.
        if (!latest.matches("[A-Za-z0-9][\\w.+-]*")) return List.of();
        int colon = value.text().lastIndexOf(':');
        var current = value.text().substring(colon + 1);
        return List.of(new Edit(source, value.start() + colon + 1, value.end(), current, latest));
    }

    static List<Mark> merge(List<Mark> marks) {
        var merged = new LinkedHashMap<String, Mark>();
        for (var mark : marks) {
            var key = mark.start() + ":" + mark.end();
            merged.merge(key, mark, (a, b) -> {
                var sameVersion = a.latest().equals(b.latest());
                var edits = new ArrayList<>(a.edits());
                edits.addAll(b.edits());
                var details = new ArrayList<>(a.updateDetails());
                details.addAll(b.updateDetails());
                return new Mark(a.start(), a.end(),
                                sameVersion ? edits.stream().distinct().toList() : List.of(),
                                sameVersion ? a.latest() : a.latest() + ", " + b.latest(),
                                details.stream().distinct().toList());
            });
        }
        return List.copyOf(merged.values());
    }
}
