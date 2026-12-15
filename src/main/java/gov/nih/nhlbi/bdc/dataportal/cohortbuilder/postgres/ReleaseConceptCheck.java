package gov.nih.nhlbi.bdc.dataportal.cohortbuilder.postgres;

import gov.nih.nhlbi.bdc.dataportal.cohortbuilder.db.AccessTier;
import gov.nih.nhlbi.bdc.dataportal.cohortbuilder.db.TieredJdbc;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Confirms at startup that the configured release only holds measurement concepts, event statuses and
 * condition relationships that can be released as schema enums. Without this, one unmapped value makes any
 * search that matches it fail at request time with a generic Summary Profile error. The check reads distinct concept identifiers only
 * (catalog metadata): no counts, participant rows or per-concept cohort sizes are read or logged.
 */
@Component
@ConditionalOnProperty(prefix = "app.pg", name = "enabled", havingValue = "true")
public class ReleaseConceptCheck implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(ReleaseConceptCheck.class);
    private static final int REPORT_LIMIT = 50;
    /** Built once from the pinned enum aliases; nothing a caller or a database value supplies reaches it. */
    private static final String BAD_RELATIONSHIP_SQL = "SELECT DISTINCT " + SearchEnums.expression("relationship", "relationship")
            + " FROM hm.event WHERE release = ? AND source_class = 'Condition' AND relationship IS NOT NULL ORDER BY 1";

    private final TieredJdbc jdbc;
    private final SearchSettings settings;
    private final boolean strict;

    public ReleaseConceptCheck(TieredJdbc jdbc, SearchSettings settings,
                               @Value("${app.search.strict-concept-check:true}") boolean strict) {
        this.jdbc = jdbc;
        this.settings = settings;
        this.strict = strict;
    }

    @Override
    public void run(ApplicationArguments args) {
        var counting = jdbc.forTier(AccessTier.COUNTING);
        String release = settings.release();
        List<String> problems = new ArrayList<>();

        List<String> unmapped = counting.queryForList(
                "SELECT DISTINCT concept FROM hm.event WHERE release = ? AND source_class = 'MeasurementObservation' "
                        + "AND concept <> 'N/A' ORDER BY concept", String.class, release)
                .stream().filter(c -> !SearchProfileContract.hasObservationMapping(c)).toList();
        if (!unmapped.isEmpty()) problems.add(unmapped.size() + " measurement concept(s) with no observation-type mapping: " + shown(unmapped));

        // Event statuses and relationships are copied into the response as schema enums.
        // The generated schema leaves HistoricalStatusEnum unconstrained, so use the values SearchFilter accepts.
        Set<String> historical = Set.of("PRESENT", "ABSENT", "HISTORICAL", "UNKNOWN");
        Set<String> status = SearchProfileContract.schemaEnum("StatusEnum");
        List<String> badStatus = counting.queryForList(
                "SELECT DISTINCT COALESCE(source_class, '?') || '|' || COALESCE(status, '<null>') FROM hm.event "
                        + "WHERE release = ? AND source_class IN ('Condition','Procedure','DrugExposure') ORDER BY 1", String.class, release)
                .stream().filter(v -> !validStatus(v, historical, status)).toList();
        if (!badStatus.isEmpty()) problems.add(badStatus.size() + " class|status value(s) outside the schema enum: " + shown(badStatus));

        Set<String> relationships = SearchProfileContract.schemaEnum("FamilyRelationshipEnum");
        List<String> badRelationship = counting.queryForList(BAD_RELATIONSHIP_SQL, String.class, release)
                .stream().filter(r -> !relationships.contains(r)).toList();
        if (!badRelationship.isEmpty()) problems.add(badRelationship.size() + " condition relationship value(s) outside the schema enum: " + shown(badRelationship));

        if (problems.isEmpty()) {
            log.info("Release {}: measurement concepts, event statuses and relationships all map to schema enums", release);
            return;
        }
        String message = "Release " + release + " has values the Summary Profile cannot release; searches matching them would be withheld. "
                + String.join("; ", problems);
        if (strict) throw new IllegalStateException(message);
        log.error("{} (app.search.strict-concept-check=false, continuing)", message);
    }

    /** Condition and drug status use HistoricalStatusEnum, procedure status uses StatusEnum; drug status is required. */
    private static boolean validStatus(String classAndStatus, Set<String> historical, Set<String> status) {
        int bar = classAndStatus.indexOf('|');
        String cls = classAndStatus.substring(0, bar), value = classAndStatus.substring(bar + 1);
        if (value.equals("<null>")) return !cls.equals("DrugExposure");
        return (cls.equals("Procedure") ? status : historical).contains(value);
    }

    private static String shown(List<String> values) {
        String joined = String.join(", ", values.stream().limit(REPORT_LIMIT).map(SearchProfileContract::safe).toList());
        return values.size() > REPORT_LIMIT ? joined + ", ..." : joined;
    }
}
