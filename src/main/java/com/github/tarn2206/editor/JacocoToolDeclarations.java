package com.github.tarn2206.editor;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** Resolves simple toolVersion assignments without requiring Groovy or Kotlin PSI. */
final class JacocoToolDeclarations {
    private static final String MODULE = "org.jacoco:org.jacoco.core:";
    private static final Pattern BLOCK = Pattern.compile("(?<![\\w.])jacoco\\s*\\{");
    private static final Pattern ASSIGNMENT = Pattern.compile("(?<![\\w.])(?:jacoco\\.)?toolVersion\\s*=\\s*");
    private static final Pattern VALUE = Pattern.compile("(['\"])([^'\"\\r\\n]*)\\1|(?:project\\.)?(?:ext\\.)?[A-Za-z_]\\w*");
    private static final Pattern CATALOG_VERSION = Pattern.compile(
            "([A-Za-z]\\w*)\\.versions\\.(\\w+(?:\\.\\w+)*?)(?:\\.asProvider\\(\\s*\\))?\\.get\\(\\s*\\)");
    private static final Pattern INTERPOLATION = Pattern.compile("\\$(?:\\{((?:project\\.)?(?:ext\\.)?\\w+)}|((?:project\\.)?(?:ext\\.)?\\w+))");

    private JacocoToolDeclarations() { }

    static List<DependencyDeclarations.Mark> marks(String source, Map<String, String> external,
                                                  Map<String, String> updates) {
        return marks(source, external, Map.of(), updates);
    }

    static List<DependencyDeclarations.Mark> marks(String source, Map<String, String> external,
                                                  Map<String, DependencyDeclarations.Catalog> catalogs,
                                                  Map<String, String> updates) {
        var text = DependencyDeclarations.withoutComments(source, false);
        var code = DependencyDeclarations.maskStrings(text);
        var local = DependencyDeclarations.variables(source);
        var values = new HashMap<>(external);
        local.forEach((name, value) -> values.put(name, value.text()));
        var blocks = new HashSet<Integer>();
        var block = BLOCK.matcher(code);
        while (block.find()) blocks.add(block.end() - 1);
        var scopes = new ArrayList<Boolean>();
        var assignment = ASSIGNMENT.matcher(code);
        var marks = new ArrayList<DependencyDeclarations.Mark>();
        int cursor = 0;
        while (assignment.find()) {
            for (; cursor < assignment.start(); cursor++) {
                if (code.charAt(cursor) == '{') scopes.add(blocks.contains(cursor));
                else if (code.charAt(cursor) == '}' && !scopes.isEmpty()) scopes.removeLast();
            }
            int previous = assignment.start() - 1;
            while (previous >= 0 && " \t\f".indexOf(code.charAt(previous)) >= 0) previous--;
            if (previous >= 0 && "\r\n;{}".indexOf(code.charAt(previous)) < 0) continue;
            if (!code.startsWith("jacoco.", assignment.start()) && (scopes.isEmpty() || !scopes.getLast())) continue;
            // Find the RHS in the unmasked text: spaces replacing literals must not be consumed.
            int start = code.indexOf('=', assignment.start()) + 1;
            while (start < text.length() && Character.isWhitespace(text.charAt(start))) start++;
            var reference = CATALOG_VERSION.matcher(text).region(start, text.length());
            if (reference.lookingAt() && endsExpression(text, reference.end())) {
                var catalog = catalogs.get(reference.group(1));
                var declaration = catalog == null ? null : catalog.versions().get(reference.group(2));
                if (declaration != null) {
                    var coordinate = MODULE + declaration.text();
                    var latest = updates == null ? "0" : updates.get(coordinate);
                    if (latest != null && latest.matches("[A-Za-z0-9][\\w.+-]*")) {
                        var edit = new DependencyDeclarations.Edit("catalog:" + reference.group(1), declaration.start(),
                                                                  declaration.end(), declaration.text(), latest);
                        marks.add(new DependencyDeclarations.Mark(reference.start(), reference.end(), List.of(edit), latest, coordinate));
                    }
                }
                continue;
            }
            var value = VALUE.matcher(text).region(start, text.length());
            if (!value.lookingAt() || !endsExpression(text, value.end())) continue;
            String variable = null;
            String version;
            int versionStart = value.start();
            int versionEnd = value.end();
            if (value.group(1) != null) {
                version = value.group(2);
                versionStart = value.start(2);
                versionEnd = value.end(2);
                var interpolation = INTERPOLATION.matcher(version);
                if (value.group(1).equals("\"") && interpolation.matches()) {
                    variable = interpolation.group(1) != null ? interpolation.group(1) : interpolation.group(2);
                } else if (!version.matches("[A-Za-z0-9][\\w.+-]*")) continue;
            } else {
                version = null;
                variable = value.group();
            }
            if (variable != null) {
                variable = variable.replaceFirst("^project\\.", "").replaceFirst("^ext\\.", "");
                version = values.get(variable);
            }
            if (version == null) continue;
            var coordinate = MODULE + version;
            var latest = updates == null ? "0" : updates.get(coordinate);
            if (latest == null || !latest.matches("[A-Za-z0-9][\\w.+-]*")) continue;
            var declaration = variable == null ? new DependencyDeclarations.Value(version, versionStart, versionEnd) : local.get(variable);
            var edit = declaration == null
                       ? new DependencyDeclarations.Edit("variable:" + variable, 0, version.length(), version, latest)
                       : new DependencyDeclarations.Edit("", declaration.start(), declaration.end(), version, latest);
            marks.add(new DependencyDeclarations.Mark(versionStart, versionEnd, List.of(edit), latest, coordinate));
        }
        return marks;
    }

    private static boolean endsExpression(String text, int offset) {
        while (offset < text.length() && (text.charAt(offset) == ' ' || text.charAt(offset) == '\t')) offset++;
        if (offset == text.length() || ";}".indexOf(text.charAt(offset)) >= 0) return true;
        if ("\r\n".indexOf(text.charAt(offset)) < 0) return false;
        while (offset < text.length() && Character.isWhitespace(text.charAt(offset))) offset++;
        return offset == text.length() || ".+?-*/%[(!".indexOf(text.charAt(offset)) < 0;
    }
}
