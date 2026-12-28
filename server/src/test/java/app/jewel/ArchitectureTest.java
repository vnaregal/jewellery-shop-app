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
        return tables("/module-tables.properties", module);
    }

    /** Tables a module may read but not write. */
    static Set<String> readable(String module) throws IOException {
        return tables("/module-reads.properties", module);
    }

    private static Set<String> tables(String list, String module) throws IOException {
        Properties p = new Properties();
        try (InputStream in = ArchitectureTest.class.getResourceAsStream(list)) {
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
                                module + "/" + f.getFileName(), Files.readString(f), allTables(), owned(module),
                                readable(module)));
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
        List<String> found = SqlBoundaryChecker.violations("pricing/X.java", source, allTables(), Set.of(), Set.of());
        assertThat(found).hasSize(2);
        assertThat(SqlBoundaryChecker.violations("billing/X.java", source, allTables(),
                Set.of("payment", "number_series"), Set.of())).isEmpty();
    }

    @Test
    void readOnlyTablesAreNotWritten() {
        Set<String> readable = Set.of("membership");
        assertThat(found("SELECT * FROM membership m JOIN membership n", readable)).isEmpty();
        assertThat(found("SELECT * FROM membership", Set.of())).hasSize(1);
        for (String write : List.of("UPDATE membership SET active = true", "INSERT INTO membership (id) VALUES (1)",
                "DELETE FROM membership", "TRUNCATE TABLE membership", "MERGE INTO membership m")) {
            assertThat(found(write, readable)).as(write).hasSize(1);
        }
    }

    private static List<String> found(String sql, Set<String> readable) {
        return SqlBoundaryChecker.violations("signin/X.java", "class X { String s = \"" + sql + "\"; }", allTables(),
                Set.of(), readable);
    }

    /** The platform administrator may enter a shop only to create it or to change its owner's number (LLD 3.2). */
    @Test
    void onlyForShopSetsAShop() throws IOException {
        List<String> openers = new ArrayList<>();
        List<String> callers = new ArrayList<>();
        try (Stream<Path> files = Files.walk(SOURCES.resolve("platform"))) {
            for (Path f : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                String source = Files.readString(f);
                String name = f.getFileName().toString();
                if (source.contains("TenantTx")) {
                    openers.add(name);
                }
                if (!name.equals("ForShop.java")) {
                    for (int i = source.split("runForShop\\(", -1).length; i > 1; i--) {
                        callers.add(name);
                    }
                }
            }
        }
        assertThat(openers).containsExactly("ForShop.java");
        assertThat(callers).isNotEmpty().hasSizeLessThanOrEqualTo(2).containsOnly("Shops.java");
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
