package com.pricepulse.tracker;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * The rules a site publishes in /robots.txt for automated visitors. Price Pulse follows the group written for
 * "pricepulse" if there is one, otherwise the group for every robot ("*").
 * Matching: the longest matching rule wins; on a tie Allow wins; "*" matches anything and "$" marks the end.
 */
public final class RobotsRules {

    private static final RobotsRules ALLOW_ALL = new RobotsRules(List.of(), List.of());
    private static final RobotsRules DENY_ALL = new RobotsRules(List.of(new Rule("/", false)), List.of());

    private record Rule(String path, boolean allow) {
        boolean matches(String target) {
            StringBuilder regex = new StringBuilder();
            for (char c : path.toCharArray()) {
                if (c == '*') {
                    regex.append(".*");
                } else if (c == '$') {
                    regex.append('$');
                } else {
                    regex.append(Pattern.quote(String.valueOf(c)));
                }
            }
            String pattern = path.endsWith("$") ? regex.toString() : regex + ".*";
            return Pattern.compile(pattern, Pattern.DOTALL).matcher(target).matches();
        }
    }

    private final List<Rule> rules;
    private final List<String> sitemaps;

    private RobotsRules(List<Rule> rules, List<String> sitemaps) {
        this.rules = List.copyOf(rules);
        this.sitemaps = List.copyOf(sitemaps);
    }

    /** No robots.txt (404): everything may be read. */
    public static RobotsRules allowAll() {
        return ALLOW_ALL;
    }

    /** robots.txt could not be read (server error, timeout): read nothing, to be safe. */
    public static RobotsRules denyAll() {
        return DENY_ALL;
    }

    public static RobotsRules parse(String text, String agentToken) {
        String agent = agentToken.toLowerCase(Locale.ROOT);
        List<Rule> forUs = new ArrayList<>();
        List<Rule> forAll = new ArrayList<>();
        List<String> sitemaps = new ArrayList<>();
        boolean groupForUs = false;
        boolean groupForAll = false;
        boolean inAgentLines = false;
        boolean foundOurGroup = false;

        for (String rawLine : text.split("\\r?\\n")) {
            String line = rawLine.replaceFirst("#.*$", "").trim();
            int colon = line.indexOf(':');
            if (colon < 0) {
                continue;
            }
            String field = line.substring(0, colon).trim().toLowerCase(Locale.ROOT);
            String value = line.substring(colon + 1).trim();
            switch (field) {
                case "user-agent" -> {
                    if (!inAgentLines) { // a new group starts
                        groupForUs = false;
                        groupForAll = false;
                    }
                    inAgentLines = true;
                    String name = value.toLowerCase(Locale.ROOT);
                    if (name.equals("*")) {
                        groupForAll = true;
                    } else if (!name.isEmpty() && agent.contains(name)) {
                        groupForUs = true;
                        foundOurGroup = true;
                    }
                }
                case "allow", "disallow" -> {
                    inAgentLines = false;
                    if (value.isEmpty()) {
                        continue; // "Disallow:" with nothing = no rule
                    }
                    Rule rule = new Rule(value, field.equals("allow"));
                    if (groupForUs) {
                        forUs.add(rule);
                    }
                    if (groupForAll) {
                        forAll.add(rule);
                    }
                }
                case "sitemap" -> sitemaps.add(value);
                default -> inAgentLines = false;
            }
        }
        return new RobotsRules(foundOurGroup ? forUs : forAll, sitemaps);
    }

    /** May a page with this path (and query) be read? */
    public boolean allows(String pathAndQuery) {
        String target = (pathAndQuery == null || pathAndQuery.isEmpty()) ? "/" : pathAndQuery;
        Rule best = null;
        for (Rule rule : rules) {
            if (!rule.matches(target)) {
                continue;
            }
            if (best == null || rule.path().length() > best.path().length()
                    || (rule.path().length() == best.path().length() && rule.allow())) {
                best = rule;
            }
        }
        return best == null || best.allow();
    }

    public List<String> sitemaps() {
        return sitemaps;
    }
}
