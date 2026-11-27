package com.enterprise.discovery.ai;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

public final class TechnologyLeakageValidator {
    private static final Set<String> TERMS = Set.of(
            "actionform", "httpservletrequest", "initialcontext",
            "preparedstatement", "callablestatement", "varchar",
            "with ur", "ejb", "dao", "jdbc", "struts", "jsp",
            "jndi", "db2", "syscat", "spring", "hibernate",
            "tb_cli_01");

    public ValidationResult validate(String text) {
        Set<String> matches = new LinkedHashSet<>();
        if (text == null) return new ValidationResult(true, matches);
        String lower = text.toLowerCase(Locale.ROOT);
        for (String term : TERMS) {
            if (Pattern.compile("(?<![a-z0-9])"
                    + Pattern.quote(term) + "(?![a-z0-9])").matcher(lower).find()) {
                matches.add(term);
            }
        }
        return new ValidationResult(matches.isEmpty(), matches);
    }

    public String sanitize(String text) {
        ValidationResult validation = validate(text);
        String result = text == null ? "" : text;
        for (String term : validation.matches()) {
            result = result.replaceAll("(?i)(?<![A-Za-z0-9])"
                    + Pattern.quote(term) + "(?![A-Za-z0-9])", "[technical term removed]");
        }
        return result;
    }

    public record ValidationResult(boolean valid, Set<String> matches) {
    }
}
