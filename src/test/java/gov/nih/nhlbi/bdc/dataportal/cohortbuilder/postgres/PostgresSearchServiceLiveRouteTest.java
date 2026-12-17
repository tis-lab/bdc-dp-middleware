package gov.nih.nhlbi.bdc.dataportal.cohortbuilder.postgres;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import gov.nih.nhlbi.bdc.dataportal.cohortbuilder.shared.ApiException.Code;
import static org.assertj.core.api.Assertions.assertThat;
import static gov.nih.nhlbi.bdc.dataportal.cohortbuilder.postgres.FakeJdbc.ordinals;
import static gov.nih.nhlbi.bdc.dataportal.cohortbuilder.postgres.FakeJdbc.row;
import static gov.nih.nhlbi.bdc.dataportal.cohortbuilder.postgres.PostgresSearchServiceTest.assertFails;
import static gov.nih.nhlbi.bdc.dataportal.cohortbuilder.postgres.PostgresSearchServiceTest.map;

/**
 * The authenticated (counting) route: a cohort is built from the filter, summarised, suppressed and
 * validated before anything leaves the service. Fixture cohort: 40 participants in three studies, the
 * third too small to be listed. The disclosure policy asks for at least 10 and adds noise of at most 3.
 */
class PostgresSearchServiceLiveRouteTest {
    static final List<String> CHECKS = List.of("participant_count", "null_status", "relationship_unmapped", "demography_conflict",
            "baseline_coverage", "unit_inconsistent", "unit_missing", "quantity_value_conflict", "enum_value_invalid",
            "public_facets", "overview_row");
    static final Map<String, Object> FILTER = Map.of("or", List.of(
            SearchFilterTest.condition("HP:0000822"), SearchFilterTest.condition("MONDO:0000001")));

    final FakeJdbc published = new FakeJdbc();
    final FakeJdbc counting = new FakeJdbc();
    final FakeJdbc metadata = new FakeJdbc();
    PostgresSearchServiceTest.Script liveRows;
    PostgresSearchServiceTest.Script metadataRows;

    static int[] range(int from, int to) {
        return IntStream.rangeClosed(from, to).toArray();
    }

    static List<List<Object>> cohort(Object... studiesAndRanges) {
        List<List<Object>> rows = new ArrayList<>();
        for (int i = 0; i < studiesAndRanges.length; i += 2)
            for (int ordinal : (int[]) studiesAndRanges[i + 1]) rows.add(row(ordinal, studiesAndRanges[i]));
        return rows;
    }

    static List<List<Object>> passedChecks() {
        return CHECKS.stream().map(name -> row(name, true)).toList();
    }

    /** A script for the counting database with a standard cohort, to be amended per test. */
    static PostgresSearchServiceTest.Script standardCohort() {
        return new PostgresSearchServiceTest.Script()
                .onRows("FROM hm.release_check", passedChecks())
                .onRows("SELECT ordinal,research_study_id FROM selected",
                        cohort("S1", range(1, 25), "S2", range(26, 38), "S3", range(39, 40)))
                .on("CASE a.sex WHEN", row("MALE", ordinals(range(1, 20))), row("FEMALE", ordinals(range(21, 40))))
                .on("CASE v.value WHEN", row("WHITE", ordinals(range(1, 30))), row("ASIAN", ordinals(range(31, 40))))
                .on("FROM selected s JOIN hm.event e",
                        row("Condition", "HP:0000822", "PRESENT", "ONESELF", ordinals(range(1, 20))),
                        row("Procedure", "SNOMED:232717009", "PRESENT", "ONESELF", ordinals(range(1, 12))),
                        row("DrugExposure", "ATC:A10", "PRESENT", null, ordinals(range(5, 30))),
                        row("MeasurementObservation", "OBA:0000061", "PRESENT", null, ordinals(range(1, 15))));
    }

    @BeforeEach
    void fixture() {
        liveRows = standardCohort();
        metadataRows = new PostgresSearchServiceTest.Script()
                .on("FROM catalog.release", row("loading"))
                .on("FROM catalog.term", row("HP:0000822", "Hypertension", "HP", "Condition"))
                .on("FROM catalog.study", row("S1", "Study one"), row("S2", "Study two"));
    }

    PostgresSearchService service() {
        return service(new SearchSettings(PostgresSearchServiceTest.RELEASE, PostgresSearchServiceTest.KEY, 1000, 1000));
    }

    PostgresSearchService service(SearchSettings settings) {
        return new PostgresSearchService(published.dataSource((sql, args) -> List.of()), counting.dataSource(liveRows),
                metadata.dataSource(metadataRows), settings);
    }

    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> list(Object value) {
        return (List<Map<String, Object>>) value;
    }

    static java.util.stream.Stream<Map<String,Object>> compatibilityFilters() {
        return java.util.stream.Stream.of(
                Map.of("sex", List.of("FEMALE")),
                Map.of("ethnicity", List.of("HISPANIC_OR_LATINO")),
                Map.of("age", Map.of("gteDays",18250,"ltDays",25550)),
                Map.of("age", Map.of("ltDays",14600)));
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.MethodSource("compatibilityFilters")
    void unmappedMeasurementFailsStrictlyButSyntheticModeKeepsTheSameReleasedCohort(Map<String,Object> filter) {
        liveRows = new PostgresSearchServiceTest.Script()
                .onRows("FROM hm.release_check", passedChecks())
                .onRows("SELECT ordinal,research_study_id FROM selected", cohort("S1", range(1, 40)))
                .on("SELECT CASE a.sex WHEN", row("FEMALE", ordinals(range(1, 40))))
                .on("FROM selected s JOIN hm.event e",
                        row("MeasurementObservation", "OBA:2045303", "PRESENT", null, ordinals(range(1, 40))));
        assertFails(() -> service().search(filter, null, true), Code.UPSTREAM_INVALID_RESPONSE, "Summary Profile");
        var enabled = new SearchSettings(PostgresSearchServiceTest.RELEASE, PostgresSearchServiceTest.KEY,
                1000, 1000, List.of(), true);
        var partial = service(enabled).search(filter, null, true);
        assertThat(partial).containsEntry("count_mode", "OBFUSCATED").containsEntry("count_status", "REPORTED");
        assertThat((BigInteger) partial.get("participant_count")).isBetween(BigInteger.valueOf(37), BigInteger.valueOf(43));
        assertThat(map(partial.get("summary")).get("measurements")).asList().isEmpty();
        assertThat(map(partial.get("summary")).get("demographics")).asList().isNotEmpty();
        // Focus only changes output shaping: suppression was already computed for the unknown cell.
        var focused = service().search(filter, List.of("HP:0000822"), true);
        assertThat(partial.get("participant_count")).isEqualTo(focused.get("participant_count"));
        assertThat(partial.get("studies")).isEqualTo(focused.get("studies"));
        assertThat(map(partial.get("summary")).get("demographics"))
                .isEqualTo(map(focused.get("summary")).get("demographics"));
    }

    @Test
    void summaryDistributionsReuseTheBoundedCohortInsteadOfRepeatingItsFilter() {
        var filter=Map.<String,Object>of("measurement",Map.of("concept","OMOP:4152194",
                "operator","GTE","value",130,"unit","mm[Hg]"));
        service().search(filter,null,true);
        assertThat(counting.statements.stream().filter(sql -> sql.contains("e.value_numeric>=?"))).hasSize(1);
        assertThat(counting.statements.stream().filter(sql -> sql.contains("unnest(?::integer[])"))).hasSize(4);
        for (var args : liveRows.arguments) if (args.size()==2 && args.get(1) instanceof int[] members) {
            assertThat(args.getFirst()).isEqualTo(PostgresSearchServiceTest.RELEASE);
            assertThat(members).containsExactly(range(1,40));
        }
    }

    @Test
    void theCountingRouteReleasesAnObfuscatedCohortCountAndItsListedStudies() {
        var response = service().search(FILTER, null, true);

        assertThat(response).containsEntry("count_mode", "OBFUSCATED").containsEntry("count_status", "REPORTED");
        // 40 matching participants, noise of at most 3 either way.
        assertThat((BigInteger) response.get("participant_count")).isBetween(BigInteger.valueOf(37), BigInteger.valueOf(43));
        // S3 has 2 participants, below the minimum of 10: it is counted but not named.
        assertThat(list(response.get("studies"))).extracting(s -> s.get("research_study")).containsExactly("S1", "S2");
        assertThat(list(response.get("studies")).getFirst()).containsEntry("name", "Study one");
        assertThat(response.get("suppressed_study_count")).isEqualTo(BigInteger.ONE);
    }

    @Test
    void theCountingRouteRunsOnlyUnderTheCountingRoleWithTheLongerTimeout() {
        service().search(FILTER, null, true);

        assertThat(published.connectionsOpened).isZero();
        assertThat(counting.statements.getFirst()).isEqualTo("SET LOCAL ROLE api_counting");
        assertThat(counting.statements).contains("SET LOCAL statement_timeout = '30s'");
        assertThat(counting.connectionCalls).containsSubsequence("readOnly=true", "isolation=4", "commit", "close");
        // The catalog is always read as the public role, whichever route asked.
        assertThat(metadata.statements.getFirst()).isEqualTo("SET LOCAL ROLE api_public");
    }

    @Test
    void everyFacetIsSummarisedWithObfuscatedCountsAndNoParticipantIdentifiers() {
        var response = service().search(FILTER, null, true);
        var summary = map(response.get("summary"));

        assertThat(summary).containsKeys("demographics", "conditions", "procedures", "drug_exposures", "measurements");
        // Measurements are released under the model's observation type, not the stored concept.
        assertThat(summary.get("measurements").toString()).contains("observation_type=FIBRINOGEN").doesNotContain("OBA:0000061");
        assertThat(summary.get("conditions").toString()).contains("condition_concept=HP:0000822", "relationship_to_participant=ONESELF");
        assertThat(summary.get("drug_exposures").toString()).contains("drug_concept=ATC:A10", "exposure_status=PRESENT");
        // The catalog labels the concepts the request touched.
        assertThat(map(response.get("terms")).get("HP:0000822").toString()).contains("Hypertension");
        assertThat(response.toString()).doesNotContain("participant_id", "ordinal", "source_record_id", "record_count");
        assertThat(response.toString()).contains("urn:bdc:summary:");
    }

    @Test
    void theSameQueryOnTheSameReleaseGivesTheSameNoisyCountEveryTime() {
        assertThat(service().search(FILTER, null, true)).isEqualTo(service().search(FILTER, null, true));
    }

    @Test
    void aDifferentNoiseKeyChangesTheNoiseButNeverTheSuppression() {
        var other = new SearchSettings(PostgresSearchServiceTest.RELEASE, "another-synthetic-noise-key-32-chars!!", 1000, 1000);

        var first = service().search(FILTER, null, true);
        var second = service(other).search(FILTER, null, true);

        assertThat(second.get("count_status")).isEqualTo(first.get("count_status"));
        assertThat(second.get("studies")).isEqualTo(first.get("studies"));
    }

    @Test
    void focusOnlyChoosesWhichEventFacetsAreShownNeverWhatIsDisclosed() {
        var all = map(service().search(FILTER, null, true).get("summary"));
        var focused = map(service().search(FILTER, List.of("HP:0000822"), true).get("summary"));

        assertThat(focused).containsKeys("demographics", "conditions").doesNotContainKeys("procedures", "drug_exposures", "measurements");
        assertThat(focused.get("conditions")).isEqualTo(all.get("conditions"));
        assertThat(focused.get("demographics")).isEqualTo(all.get("demographics"));
    }

    @Test
    void aCohortBelowTheMinimumReleasesNoCountAndNoFacets() {
        liveRows = new PostgresSearchServiceTest.Script()
                .onRows("FROM hm.release_check", passedChecks())
                .onRows("SELECT ordinal,research_study_id FROM selected", cohort("S1", range(1, 4)))
                .on("FROM selected s JOIN hm.event e", row("Condition", "HP:0000822", "PRESENT", "ONESELF", ordinals(range(1, 4))));

        var response = service().search(FILTER, null, true);

        assertThat(response).containsEntry("count_status", "BELOW_MIN_COUNT").doesNotContainKey("participant_count");
        assertThat(map(response.get("summary"))).isEmpty();
        assertThat(list(response.get("studies"))).isEmpty();
        assertThat(response.get("suppressed_study_count")).isEqualTo(BigInteger.ONE);
    }

    @Test
    void anAuthenticatedSearchThatNeedsNoRefinementUsesThePublishedSummaryNotALiveCount() {
        var published = new FakeJdbc();
        var summary = new PostgresSearchServiceTest.Script().on("FROM hm.public_summary", row("REPORTED", 37, FakeJdbc.texts("S1"), 0, "{}"));
        var service = new PostgresSearchService(published.dataSource(summary), counting.dataSource(liveRows),
                metadata.dataSource(metadataRows), new SearchSettings(PostgresSearchServiceTest.RELEASE, PostgresSearchServiceTest.KEY, 1000, 1000));

        var response = service.search(SearchFilterTest.condition("HP:0000822"), null, true);

        assertThat(response).containsEntry("participant_count", BigInteger.valueOf(37));
        assertThat(counting.connectionsOpened).isZero();
    }

    // ---- a release that is not ready -------------------------------------------------------------

    @Test
    void aFailedReleaseCheckStopsTheSearchBeforeAnyParticipantIsRead() {
        var failing = new ArrayList<>(passedChecks());
        failing.set(3, row("demography_conflict", false));
        liveRows = new PostgresSearchServiceTest.Script().onRows("FROM hm.release_check", failing);

        assertFails(() -> service().search(FILTER, null, true), Code.UPSTREAM_UNAVAILABLE, "failed validation checks");
        assertThat(counting.statements).noneMatch(s -> s.contains("selected"));
    }

    @Test
    void aReleaseWithMissingChecksIsIncomplete() {
        liveRows = new PostgresSearchServiceTest.Script().onRows("FROM hm.release_check", passedChecks().subList(0, CHECKS.size() - 1));

        assertFails(() -> service().search(FILTER, null, true), Code.UPSTREAM_UNAVAILABLE, "validation is incomplete");
    }

    @Test
    void aReleaseWithNoRecordedChecksIsIncomplete() {
        liveRows = new PostgresSearchServiceTest.Script();

        assertFails(() -> service().search(FILTER, null, true), Code.UPSTREAM_UNAVAILABLE, "validation is incomplete");
    }

    // ---- bounds ---------------------------------------------------------------------------------------

    @Test
    void aCohortLargerThanTheConfiguredLimitIsRefused() {
        var small = new SearchSettings(PostgresSearchServiceTest.RELEASE, PostgresSearchServiceTest.KEY, 30, 1000);

        assertFails(() -> service(small).search(FILTER, null, true), Code.UPSTREAM_INVALID_RESPONSE, "participant limit");
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 10_000_001})
    void aParticipantOrdinalOutsideTheSupportedRangeIsRefused(int ordinal) {
        liveRows = new PostgresSearchServiceTest.Script()
                .onRows("FROM hm.release_check", passedChecks())
                .onRows("SELECT ordinal,research_study_id FROM selected", List.of(row(ordinal, "S1")));

        assertFails(() -> service().search(FILTER, null, true), Code.UPSTREAM_INVALID_RESPONSE, "ordinal exceeds supported bound");
    }

    @Test
    void aFacetWithAnOutOfRangeMemberIsRefused() {
        liveRows = new PostgresSearchServiceTest.Script()
                .onRows("FROM hm.release_check", passedChecks())
                .onRows("SELECT ordinal,research_study_id FROM selected", cohort("S1", range(1, 25)))
                .on("FROM selected s JOIN hm.event e", row("Condition", "HP:0000822", "PRESENT", "ONESELF", ordinals(10_000_001)));

        assertFails(() -> service().search(FILTER, null, true), Code.UPSTREAM_INVALID_RESPONSE, "Invalid ordinal");
    }

    @Test
    void moreFacetRowsThanTheConfiguredLimitAreRefused() {
        var tight = new SearchSettings(PostgresSearchServiceTest.RELEASE, PostgresSearchServiceTest.KEY, 1000, 2);

        assertFails(() -> service(tight).search(FILTER, null, true), Code.UPSTREAM_INVALID_RESPONSE, "facet limit exceeded");
    }

    @Test
    void parentAndChildCellsTogetherCountAgainstTheFacetLimit() {
        liveRows = new PostgresSearchServiceTest.Script()
                .onRows("FROM hm.release_check", passedChecks())
                .onRows("SELECT ordinal,research_study_id FROM selected", cohort("S1", range(1, 40)))
                .on("FROM selected s JOIN hm.event e",
                        row("Condition", "HP:0000822", "PRESENT", "ONESELF", ordinals(range(1, 20))),
                        row("Condition", "HP:0000823", "PRESENT", "ONESELF", ordinals(range(1, 20))));
        // Two rows, but each makes a parent and a child cell: four cells against a limit of three.
        var tight = new SearchSettings(PostgresSearchServiceTest.RELEASE, PostgresSearchServiceTest.KEY, 1000, 3);

        assertFails(() -> service(tight).search(FILTER, null, true), Code.UPSTREAM_INVALID_RESPONSE, "facet limit exceeded");
    }

    // ---- output that must never be released -------------------------------------------------------

    @Test
    void aMeasurementConceptWithNoObservationTypeIsWithheldWithoutNamingIt() {
        liveRows = new PostgresSearchServiceTest.Script()
                .onRows("FROM hm.release_check", passedChecks())
                .onRows("SELECT ordinal,research_study_id FROM selected", cohort("S1", range(1, 40)))
                .on("FROM selected s JOIN hm.event e",
                        row("MeasurementObservation", "OMOP:0000000", "PRESENT", null, ordinals(range(1, 15))));

        assertFails(() -> service().search(FILTER, null, true), Code.UPSTREAM_INVALID_RESPONSE, "disclosure Summary Profile");
    }

    @Test
    void aValueTheProfileDoesNotAllowIsNeverReleasedEvenWhenEverythingElseIsValid() {
        liveRows = new PostgresSearchServiceTest.Script()
                .onRows("FROM hm.release_check", passedChecks())
                .onRows("SELECT ordinal,research_study_id FROM selected", cohort("S1", range(1, 40)))
                .on("FROM selected s JOIN hm.event e", row("Condition", "HP:0000822", "PRESENT", "COUSIN", ordinals(range(1, 20))));

        assertThat(org.assertj.core.api.Assertions.catchThrowable(() -> service().search(FILTER, null, true)))
                .isInstanceOfSatisfying(gov.nih.nhlbi.bdc.dataportal.cohortbuilder.shared.ApiException.class, e -> {
                    assertThat(e.code()).isEqualTo(Code.UPSTREAM_INVALID_RESPONSE);
                    // The error never carries the rejected value.
                    assertThat(e.getMessage()).doesNotContain("COUSIN", "HP:0000822");
                });
    }
}
