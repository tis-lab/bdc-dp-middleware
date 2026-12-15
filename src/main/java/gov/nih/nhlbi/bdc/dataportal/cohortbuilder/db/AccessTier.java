package gov.nih.nhlbi.bdc.dataportal.cohortbuilder.db;
import java.util.Locale;
/** Fixed database roles, never chosen from an untrusted request field. */
public enum AccessTier {
    PUBLIC("api_public", 2), COUNTING("api_counting", 30);
    private final String role;
    private final int timeoutSeconds;
    AccessTier(String role, int timeoutSeconds) { this.role=role; this.timeoutSeconds=timeoutSeconds; }
    public String key() { return name().toLowerCase(Locale.ROOT); }
    public String role() { return role; }
    public int timeoutSeconds() { return timeoutSeconds; }
}
