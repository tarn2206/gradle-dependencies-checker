package com.github.tarn2206.editor;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads literal, file-backed catalog registrations without evaluating build scripts.
 */
final class CatalogSettings {
    private static final Pattern STRINGS = Pattern.compile("(['\"])(?:\\\\.|(?!\\1)[^\\\\])*+\\1");
    private static final Pattern REGISTRATION = Pattern.compile(
            "(?:create\\s*\\(\\s*(['\"])([A-Za-z]\\w*)\\1\\s*\\)|([A-Za-z]\\w*))\\s*\\{");
    private static final Pattern FROM = Pattern.compile(
            "\\bfrom\\s*(?:\\(\\s*)?files\\s*\\(\\s*(['\"])([^'\"$\\r\\n]+)\\1\\s*\\)\\s*\\)?");
    private static final Pattern DEFAULT_NAME = Pattern.compile(
            "\\bdefaultLibrariesExtensionName\\s*(?:=\\s*|\\.set\\s*\\(\\s*)(['\"])([A-Za-z]\\w*)\\1");

    private CatalogSettings() { }

    static Map<String, String> files(String source) {
        var text = DependencyDeclarations.withoutComments(source, false);
        var code = maskStrings(text);
        var result = new LinkedHashMap<String, String>();
        String defaultName = "libs";
        var management = Pattern.compile("\\bdependencyResolutionManagement\\s*\\{").matcher(code);
        while (management.find()) {
            var end = closingBrace(code, management.end() - 1);
            if (end < 0) continue;
            var body = text.substring(management.end(), end);
            var bodyCode = code.substring(management.end(), end);
            var renamed = DEFAULT_NAME.matcher(body);
            while (renamed.find()) {
                if (bodyCode.startsWith("defaultLibrariesExtensionName", renamed.start()))
                    defaultName = renamed.group(2);
            }
            var catalogs = Pattern.compile("\\bversionCatalogs\\s*\\{").matcher(bodyCode);
            while (catalogs.find()) {
                var catalogsEnd = closingBrace(bodyCode, catalogs.end() - 1);
                if (catalogsEnd < 0) continue;
                var registrations = REGISTRATION.matcher(body);
                registrations.region(catalogs.end(), catalogsEnd);
                findRegistrations(registrations, body, bodyCode, catalogsEnd, result);
            }
        }
        result.putIfAbsent(defaultName, "gradle/libs.versions.toml");
        return Map.copyOf(result);
    }

    private static void findRegistrations(Matcher registrations, String body, String bodyCode, int catalogsEnd,
                                          Map<String, String> result) {
        while (registrations.find()) {
            if (Character.isWhitespace(bodyCode.charAt(registrations.start()))) continue;
            int registrationEnd = closingBrace(bodyCode, registrations.end() - 1);
            if (registrationEnd < 0 || registrationEnd > catalogsEnd) break;
            var name = registrations.group(2);
            if (name == null) name = registrations.group(3);
            var declaration = body.substring(registrations.end(), registrationEnd);
            var declarationCode = bodyCode.substring(registrations.end(), registrationEnd);
            var from = FROM.matcher(declaration);
            while (from.find()) {
                if (declarationCode.startsWith("from", from.start())) result.put(name, from.group(2));
            }
            registrations.region(registrationEnd + 1, catalogsEnd);
        }
    }

    private static String maskStrings(String text) {
        var code = new StringBuilder(text);
        var strings = STRINGS.matcher(text);
        while (strings.find()) {
            for (var i = strings.start(); i < strings.end(); i++) code.setCharAt(i, ' ');
        }
        return code.toString();
    }

    private static int closingBrace(String code, int opening) {
        var depth = 0;
        for (var i = opening; i < code.length(); i++) {
            if (code.charAt(i) == '{') depth++;
            if (code.charAt(i) == '}' && --depth == 0) return i;
        }
        return -1;
    }
}
