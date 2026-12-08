package gov.nih.nhlbi.bdc.dataportal.cohortbuilder.postgres;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
@ConfigurationProperties("app.search")
public record SearchSettings(@DefaultValue("") String release, @DefaultValue("") String noiseKey,
        @DefaultValue("100000") int maxParticipants, @DefaultValue("1000") int maxCells) {
    public SearchSettings {
        if (maxParticipants < 1 || maxParticipants > 1000000 || maxCells < 1 || maxCells > 5000)
            throw new IllegalArgumentException("Invalid synthetic search bounds");
    }
    public void validateEnabledSearch() {
        if (release == null || !release.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,30}") || noiseKey == null || noiseKey.length() < 32)
            throw new IllegalArgumentException("PostgreSQL search requires release and a noise key of at least 32 characters");
    }
    @Override public String toString() { return "SearchSettings[release=" + release + ", noiseKey=****]"; }
}
