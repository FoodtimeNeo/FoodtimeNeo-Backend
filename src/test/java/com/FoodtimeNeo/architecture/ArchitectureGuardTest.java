package com.FoodtimeNeo.architecture;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Zero-dependency structural guardrails enforcing the package and dependency rules in
 * {@code docs/architecture/architecture.md}.
 */
class ArchitectureGuardTest {
    private static final Path MAIN_ROOT = Path.of("src", "main", "java", "com", "FoodtimeNeo");
    private static final Pattern COMMENTS_AND_STRINGS = Pattern.compile(
            "/\\*.*?\\*/|//[^\\n]*|\"\"\"[\\s\\S]*?\"\"\"|\"(?:\\\\.|[^\"\\\\])*\"|'(?:\\\\.|[^'\\\\])*'",
            Pattern.DOTALL);
    private static final Pattern IMPORT_TOP = Pattern.compile(
            "^\\s*import\\s+(?:static\\s+)?com\\.FoodtimeNeo\\.([a-z][a-zA-Z0-9_]*)\\.",
            Pattern.MULTILINE);
    private static final Pattern FQCN_TOP = Pattern.compile(
            "(?<!import\\s)(?<!package\\s)\\bcom\\.FoodtimeNeo\\.([a-z][a-zA-Z0-9_]*)\\.");
    private static final Pattern PERSISTENCE_IMPORT = Pattern.compile(
            "com\\.FoodtimeNeo\\.[^;]*(?:\\.store\\.|\\.mapper\\.|(?:Store|Mapper)\\s*;)");
    private static final Pattern HARDCODED_PKG_STRING = Pattern.compile("\"com\\.FoodtimeNeo\\.");

    /** Documented legacy 2-package cycles deferred to refactor-2; never grow this set. */
    private static final Set<String> ALLOWED_LEGACY_CYCLES = Set.of(
            "ai <-> moderation",
            "ai <-> venue",
            "auth <-> user",
            "community <-> moderation",
            "media <-> user",
            "moderation <-> venue");

    private record SourceFile(String rel, String topPackage, String pkg, String raw, String stripped) { }

    private static List<SourceFile> sources;

    @BeforeAll
    static void loadSources() throws IOException {
        assertThat(MAIN_ROOT).isDirectory();
        List<SourceFile> loaded = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(MAIN_ROOT)) {
            for (Path file : walk.filter(p -> p.toString().endsWith(".java")).sorted().toList()) {
                String rel = MAIN_ROOT.relativize(file).toString().replace('\\', '/');
                int slash = rel.indexOf('/');
                String top = slash < 0 ? "(root)" : rel.substring(0, slash);
                String pkg = slash < 0 ? "" : rel.substring(0, rel.lastIndexOf('/')).replace('/', '.');
                String raw = Files.readString(file, StandardCharsets.UTF_8);
                String stripped = COMMENTS_AND_STRINGS.matcher(raw).replaceAll(" ");
                loaded.add(new SourceFile(rel, top, pkg, raw, stripped));
            }
        }
        sources = List.copyOf(loaded);
    }

    @Test
    void allRestControllersLiveUnderApi() {
        List<String> violations = sources.stream()
                .filter(f -> f.stripped().contains("@RestController"))
                .filter(f -> !f.topPackage().equals("api"))
                .filter(f -> !f.stripped().contains("@RestControllerAdvice"))
                .map(SourceFile::rel)
                .toList();
        assertThat(violations).as("@RestController classes outside api.*").isEmpty();
    }

    @Test
    void apiMustNotAccessPersistenceDirectly() {
        List<String> violations = sources.stream()
                .filter(f -> f.topPackage().equals("api"))
                .filter(f -> PERSISTENCE_IMPORT.matcher(f.stripped()).find()
                        || f.stripped().contains("JdbcTemplate"))
                .map(SourceFile::rel)
                .toList();
        assertThat(violations).as("Controllers referencing store/mapper/JdbcTemplate").isEmpty();
    }

    @Test
    void commonMustHaveZeroOutboundDependencies() {
        List<String> violations = new ArrayList<>();
        for (SourceFile file : sources) {
            if (!file.topPackage().equals("common")) continue;
            for (String dep : referencedTopPackages(file)) {
                if (!dep.equals("common")) {
                    violations.add(file.rel() + " -> " + dep);
                }
            }
        }
        assertThat(violations).as("common must not depend on config, api, or domain packages").isEmpty();
    }

    @Test
    void configAndApiMustHaveZeroInboundDependencies() {
        List<String> violations = new ArrayList<>();
        for (SourceFile file : sources) {
            if (file.topPackage().equals("(root)")) continue;
            for (String dep : referencedTopPackages(file)) {
                if (dep.equals("config") && !file.topPackage().equals("config")) {
                    violations.add(file.rel() + " -> config");
                }
                if (dep.equals("api") && !file.topPackage().equals("api")) {
                    violations.add(file.rel() + " -> api");
                }
            }
        }
        assertThat(violations).as("config and api must remain root entry/assembly layers").isEmpty();
    }

    @Test
    void mapperAndStorePackagesStaySeparated() {
        List<String> violations = new ArrayList<>();
        for (SourceFile file : sources) {
            if (file.pkg().endsWith(".mapper") || file.pkg().equals("mapper")) {
                if (file.stripped().contains("@Repository") || file.stripped().contains("JdbcTemplate")) {
                    violations.add(file.rel() + " is a JdbcTemplate/Repository class inside mapper/");
                }
            }
            if (file.pkg().endsWith(".store") || file.pkg().equals("store")) {
                if (file.stripped().contains("@Mapper")) {
                    violations.add(file.rel() + " is a MyBatis @Mapper inside store/");
                }
            }
        }
        assertThat(violations).isEmpty();
    }

    @Test
    void noNewMutualTopLevelPackageCycles() {
        Map<String, Set<String>> edges = new HashMap<>();
        for (SourceFile file : sources) {
            if (file.topPackage().equals("(root)")) continue;
            Set<String> targets = edges.computeIfAbsent(file.topPackage(), ignored -> new TreeSet<>());
            for (String dep : referencedTopPackages(file)) {
                if (!dep.equals(file.topPackage())) {
                    targets.add(dep);
                }
            }
        }
        Set<String> actual = new TreeSet<>();
        for (var entry : edges.entrySet()) {
            String a = entry.getKey();
            for (String b : entry.getValue()) {
                if (edges.getOrDefault(b, Set.of()).contains(a)) {
                    actual.add(a.compareTo(b) < 0 ? a + " <-> " + b : b + " <-> " + a);
                }
            }
        }
        assertThat(actual)
                .as("No new mutual 2-package cycles may be introduced")
                .isSubsetOf(ALLOWED_LEGACY_CYCLES);
    }

    @Test
    void noHardcodedPackageNameStringLiterals() {
        List<String> violations = sources.stream()
                .filter(f -> HARDCODED_PKG_STRING.matcher(f.raw()).find())
                .map(SourceFile::rel)
                .toList();
        assertThat(violations)
                .as("Use class constants instead of hardcoded com.FoodtimeNeo.* string literals")
                .isEmpty();
    }

    private static Set<String> referencedTopPackages(SourceFile file) {
        Set<String> deps = new TreeSet<>();
        Matcher m1 = IMPORT_TOP.matcher(file.stripped());
        while (m1.find()) deps.add(m1.group(1));
        for (String line : file.stripped().split("\n")) {
            String trimmed = line.stripLeading();
            if (trimmed.startsWith("package ") || trimmed.startsWith("import ")) continue;
            Matcher m2 = FQCN_TOP.matcher(line);
            while (m2.find()) deps.add(m2.group(1));
        }
        return deps;
    }
}
