package app.jewel;

import static org.assertj.core.api.Assertions.assertThat;

import app.jewel.testsupport.Schema;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModules;

class ArchitectureTest {

    static final Path SOURCES = Path.of("src/main/java/app/jewel");

    static Set<String> allTables() {
        Set<String> all = new HashSet<>(Schema.PLATFORM_TABLES);
        all.addAll(Schema.SHOP_TABLES);
        all.add("job_balance");
        return all;
    }

    static Set<String> owned(String module) throws IOException {
        Properties p = new Properties();
        try (InputStream in = ArchitectureTest.class.getResourceAsStream("/module-tables.properties")) {
            p.load(in);
        }
        String v = p.getProperty(module, "").trim();
        return v.isEmpty() ? Set.of() : Set.of(v.split(","));
    }

    @Test
    void modulesVerify() {
        ApplicationModules.of(Application.class).verify();
    }

    @Test
    void sharedModuleIsOpenToEveryOtherModule() {
        var shared = ApplicationModules.of(Application.class).getModuleByName("shared").orElseThrow();
        assertThat(shared.isOpen()).isTrue();
    }

    @Test
    void sqlNamesOnlyOwnTables() throws IOException {
        List<String> violations = new ArrayList<>();
        try (Stream<Path> modules = Files.list(SOURCES)) {
            for (Path dir : modules.filter(Files::isDirectory).toList()) {
                String module = dir.getFileName().toString();
                try (Stream<Path> files = Files.walk(dir)) {
                    for (Path f : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                        violations.addAll(SqlBoundaryChecker.violations(
                                module + "/" + f.getFileName(), Files.readString(f), allTables(), owned(module)));
                    }
                }
            }
        }
        assertThat(violations).isEmpty();
    }

    @Test
    void checkerCatchesAForeignTable() {
        String source = "class X { String s = \"SELECT * FROM payment WHERE id = 1\"; String t = \"\"\"\n"
                + "   UPDATE   number_series SET x = 1\n\"\"\"; }";
        List<String> found = SqlBoundaryChecker.violations("pricing/X.java", source, allTables(), Set.of());
        assertThat(found).hasSize(2);
        assertThat(SqlBoundaryChecker.violations("billing/X.java", source, allTables(),
                Set.of("payment", "number_series"))).isEmpty();
    }

    @Test
    void pricingHasNoDatabaseDependency() throws IOException {
        List<String> bad = new ArrayList<>();
        try (Stream<Path> files = Files.walk(SOURCES.resolve("pricing"))) {
            for (Path f : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                for (String line : Files.readAllLines(f)) {
                    if (line.startsWith("import java.sql") || line.startsWith("import javax.sql")
                            || line.startsWith("import org.springframework.jdbc")) {
                        bad.add(f.getFileName() + ": " + line);
                    }
                }
            }
        }
        assertThat(bad).isEmpty();
    }
}
