package app.jewel;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Finds SQL in Java string literals that names a table the module does not own (LLD 2), or writes one it may only read. */
final class SqlBoundaryChecker {

    private static final Pattern TEXT_BLOCK = Pattern.compile("\"\"\"[\\s\\S]*?\"\"\"");
    private static final Pattern STRING = Pattern.compile("\"(?:[^\"\\\\\\n]|\\\\.)*\"");

    private static final String NAMES = "(?i)\\b(from|join|into|update|table)\\s+";
    private static final String WRITES = "(?i)\\b(into|update|table|delete\\s+from)\\s+";

    private SqlBoundaryChecker() {
    }

    static List<String> violations(String where, String javaSource, Set<String> allTables, Set<String> ownedTables,
            Set<String> readableTables) {
        List<String> literals = new ArrayList<>();
        Matcher blocks = TEXT_BLOCK.matcher(javaSource);
        while (blocks.find()) {
            literals.add(blocks.group());
        }
        Matcher strings = STRING.matcher(TEXT_BLOCK.matcher(javaSource).replaceAll(""));
        while (strings.find()) {
            literals.add(strings.group());
        }
        List<String> out = new ArrayList<>();
        for (String table : allTables) {
            if (ownedTables.contains(table)) {
                continue;
            }
            Pattern use = Pattern.compile((readableTables.contains(table) ? WRITES : NAMES) + Pattern.quote(table) + "\\b");
            for (String literal : literals) {
                if (use.matcher(literal).find()) {
                    out.add(where + " names table " + table);
                    break;
                }
            }
        }
        return out;
    }
}
