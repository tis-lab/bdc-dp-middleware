package gov.nih.nhlbi.bdc.dataportal.cohortbuilder.postgres;

import java.util.BitSet;
import java.util.List;

/** Request-local membership reused inside the same read-only, repeatable-read transaction. */
final class SelectedCohort {
    static final String SQL = "WITH selected AS MATERIALIZED (SELECT ?::text AS release, unnest(?::integer[]) AS ordinal) ";

    private SelectedCohort() {}

    static List<Object> parameters(String release, BitSet members) {
        return List.of(release, members.stream().toArray());
    }
}
