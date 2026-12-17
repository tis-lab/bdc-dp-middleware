package gov.nih.nhlbi.bdc.dataportal.cohortbuilder.postgres;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;
@ConfigurationProperties("app.search")
public record SearchSettings(@DefaultValue("") String release, @DefaultValue("") String noiseKey,
        @DefaultValue("100000") int maxParticipants, @DefaultValue("1000") int maxCells,
        @DefaultValue java.util.List<String> stigmatizingTerms,
        @DefaultValue("false") boolean syntheticOmitUnmappedSummaries) {
    public SearchSettings(String release, String noiseKey, int maxParticipants, int maxCells) {
        this(release, noiseKey, maxParticipants, maxCells, java.util.List.of(), false);
    }
    public SearchSettings(String release, String noiseKey, int maxParticipants, int maxCells,
            java.util.List<String> stigmatizingTerms) {
        this(release, noiseKey, maxParticipants, maxCells, stigmatizingTerms, false);
    }
    @ConstructorBinding
    public SearchSettings {
        // Concept CURIEs the policy marks stigmatizing (stage 1: SHOWN_NOT_FILTERABLE). Empty until a list is supplied.
        stigmatizingTerms = stigmatizingTerms == null ? java.util.List.of()
                : stigmatizingTerms.stream().filter(t -> t != null && !t.isBlank()).map(String::trim).map(SearchFilter::curie).distinct().toList();
        if (maxParticipants < 1 || maxParticipants > 1000000 || maxCells < 1 || maxCells > 5000)
            throw new IllegalArgumentException("Invalid synthetic search bounds");
    }
    public void validateEnabledSearch() {
        if (release == null || !release.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,30}") || noiseKey == null || noiseKey.length() < 32)
            throw new IllegalArgumentException("PostgreSQL search requires release and a noise key of at least 32 characters (set PG_RELEASE and PG_SYNTHETIC_NOISE_KEY)");
    }
    @Override public String toString() { return "SearchSettings[release=" + release + ", noiseKey=****]"; }
}
