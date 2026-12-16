package gov.nih.nhlbi.bdc.dataportal.cohortbuilder.postgres;

import java.util.Map;

/** Pinned enum aliases. SQL expressions come only from internal allowlisted call sites. */
final class SearchEnums {
    private SearchEnums() {}
    private static final Map<String,Map<String,String>> ALIASES = Map.of(
        "sex", Map.ofEntries(Map.entry("OMOP:8507","MALE"),
                Map.entry("OMOP:8532","FEMALE"),
                Map.entry("OMOP:8552","UNKNOWN")),
        "race", Map.ofEntries(Map.entry("OMOP:38003615","MIDDLE_EASTERN_OR_NORTH_AFRICAN"),
                Map.entry("OMOP:45880900","MORE_THAN_ONE_RACE"),
                Map.entry("OMOP:8515","ASIAN"),
                Map.entry("OMOP:8516","BLACK_OR_AFRICAN_AMERICAN"),
                Map.entry("OMOP:8527","WHITE"),
                Map.entry("OMOP:8552","UNKNOWN"),
                Map.entry("OMOP:8557","NATIVE_HAWAIIAN_OR_OTHER_PACIFIC_ISLANDER"),
                Map.entry("OMOP:8657","AMERICAN_INDIAN_OR_ALASKA_NATIVE")),
        "ethnicity", Map.ofEntries(Map.entry("OMOP:38003563","HISPANIC_OR_LATINO"),
                Map.entry("OMOP:38003564","NOT_HISPANIC_OR_LATINO")),
        "relationship", Map.ofEntries(Map.entry("OMOP:4029630","NATURAL_PARENT"),
                Map.entry("OMOP:4053608","BLOOD_RELATIVE"),
                Map.entry("OMOP:4218412","NATURAL_SIBLING"),
                Map.entry("OMOP:4251326","NATURAL_SISTER"),
                Map.entry("OMOP:4263682","NATURAL_BROTHER"),
                Map.entry("OMOP:4277283","NATURAL_MOTHER"),
                Map.entry("OMOP:4321888","NATURAL_FATHER"),
                Map.entry("OMOP:4326600","NATURAL_CHILD"),
                Map.entry("OMOP:45884467","ONESELF")));
    static java.util.Set<String> values(String kind) { return java.util.Set.copyOf(ALIASES.get(kind).values()); }
    static java.util.Set<String> relationships() { return java.util.Set.of("ONESELF","NATURAL_PARENT","NATURAL_FATHER","NATURAL_MOTHER","NATURAL_SIBLING","NATURAL_BROTHER","NATURAL_SISTER","NATURAL_CHILD","BLOOD_RELATIVE"); }
    /** The enum name for a stored code, or the value unchanged: the Java counterpart of {@link #expression}. */
    static String canonical(String kind, String value) {
        var aliases = ALIASES.get(kind);
        if (aliases == null) throw new IllegalArgumentException("Unknown enum kind");
        return aliases.getOrDefault(value, value);
    }
    /** Every stored code that means the named enum value, the name itself included, for binding as one array parameter. */
    static String[] storedValues(String kind, String name) {
        var aliases = ALIASES.get(kind);
        if (aliases == null) throw new IllegalArgumentException("Unknown enum kind");
        return java.util.stream.Stream.concat(java.util.stream.Stream.of(name),
                aliases.entrySet().stream().filter(e -> e.getValue().equals(name)).map(Map.Entry::getKey))
                .distinct().sorted().toArray(String[]::new);
    }
    static String expression(String kind, String column) {
        var aliases = ALIASES.get(kind);
        if (aliases == null) throw new IllegalArgumentException("Unknown enum kind");
        StringBuilder sql = new StringBuilder("CASE ").append(column);
        aliases.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(e ->
            sql.append(" WHEN '").append(e.getKey()).append("' THEN '").append(e.getValue()).append("'"));
        return sql.append(" ELSE ").append(column).append(" END").toString();
    }
}
