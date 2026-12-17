package gov.nih.nhlbi.bdc.dataportal.cohortbuilder.postgres;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import gov.nih.nhlbi.bdc.dataportal.cohortbuilder.shared.ApiException.Code;
import static org.assertj.core.api.Assertions.assertThat;
import static gov.nih.nhlbi.bdc.dataportal.cohortbuilder.postgres.FakeJdbc.ordinals;
import static gov.nih.nhlbi.bdc.dataportal.cohortbuilder.postgres.FakeJdbc.row;
import static gov.nih.nhlbi.bdc.dataportal.cohortbuilder.postgres.PostgresSearchServiceTest.assertFails;
import static gov.nih.nhlbi.bdc.dataportal.cohortbuilder.postgres.PostgresSearchServiceTest.map;
import static gov.nih.nhlbi.bdc.dataportal.cohortbuilder.postgres.PostgresSearchServiceLiveRouteTest.list;

/**
 * The visualization request (reserved focus selectors on the authenticated route) against a scripted JDBC
 * layer. This checks the Java around the SQL: which route and role run, what is asked of the database, and
 * what disclosure does to the answers. The SQL itself needs a real PostgreSQL
 * ({@link VisualizationDatabaseIntegrationTest}). Counts are noisy by at most 3 and the policy minimum is 10.
 */
class VisualizationSummaryServiceTest {
    static final List<String> ALL = List.of("condition-top-20", "procedure-top-20", "diabetes-labs");
    static final String BP = "OMOP:4152194";

    final FakeJdbc published = new FakeJdbc();
    final FakeJdbc counting = new FakeJdbc();
    final FakeJdbc metadata = new FakeJdbc();
    PostgresSearchServiceTest.Script live;

    static int[] range(int from, int to) {
        return IntStream.rangeClosed(from, to).toArray();
    }

    /** 70 participants: S1/GRU 1-25, S1/HMB 26-45, S2/GRU 46-70. */
    static List<List<Object>> standardCohort() {
        List<List<Object>> rows = new ArrayList<>();
        for (int i = 1; i <= 25; i++) rows.add(row(i, "S1", "GRU"));
        for (int i = 26; i <= 45; i++) rows.add(row(i, "S1", "HMB"));
        for (int i = 46; i <= 70; i++) rows.add(row(i, "S2", "GRU"));
        return rows;
    }

    static List<List<Object>> values(String unit, int from, int to, int offset) {
        List<List<Object>> rows = new ArrayList<>();
        for (int i = from; i <= to; i++) rows.add(row(i, BP, unit, new BigDecimal(i + offset)));
        return rows;
    }

    /** 80 participants in two equal consent groups: S1/GRU 1-40 and S2/GRU 41-80. */
    static List<List<Object>> labCohort() {
        List<List<Object>> rows = new ArrayList<>();
        for (int i = 1; i <= 40; i++) rows.add(row(i, "S1", "GRU"));
        for (int i = 41; i <= 80; i++) rows.add(row(i, "S2", "GRU"));
        return rows;
    }

    /** A script answers with its first matching route, so a different cohort needs a new script, not another route. */
    void useCohort(List<List<Object>> cohort) {
        live = new PostgresSearchServiceTest.Script()
                .onRows("FROM hm.release_check", PostgresSearchServiceLiveRouteTest.passedChecks())
                .onRows("consent_group FROM selected", cohort);
    }

    static long count(Map<String, Object> node) {
        return ((BigInteger) node.get("participant_count")).longValue();
    }

    static BigDecimal number(Map<String, Object> bin, String key) {
        return (BigDecimal) bin.get(key);
    }

    @BeforeEach
    void fixture() {
        useCohort(standardCohort());
    }

    PostgresSearchService service() {
        return service(new SearchSettings(PostgresSearchServiceTest.RELEASE, PostgresSearchServiceTest.KEY, 1000, 1000));
    }

    PostgresSearchService service(SearchSettings settings) {
        var meta = new PostgresSearchServiceTest.Script().on("FROM catalog.release", row("loading"))
                .on("FROM catalog.study", row("S1", "Study one"), row("S2", "Study two"));
        return new PostgresSearchService(published.dataSource((sql, args) -> List.of()), counting.dataSource(live),
                metadata.dataSource(meta), settings);
    }

    Map<String, Object> visualize(List<String> selectors) {
        return service().search(null, selectors, true);
    }

    static List<Long> counts(Object items) {
        return list(items).stream().map(i -> ((BigInteger) i.get("participant_count")).longValue()).toList();
    }

    // ---- route and access ---------------------------------------------------------------------------

    @Test
    void visualizationsRunOnlyOnTheAuthenticatedRouteUnderTheCountingRole() {
        live.on("array_agg(DISTINCT s.ordinal", row("Condition", "HP:0000822", ordinals(range(1, 40))));

        visualize(List.of("condition-top-20"));

        assertThat(published.connectionsOpened).isZero();
        assertThat(counting.statements.getFirst()).isEqualTo("SET LOCAL ROLE api_counting");
        assertThat(counting.statements).contains("SET LOCAL statement_timeout = '30s'");
        assertThat(counting.connectionCalls).containsSubsequence("readOnly=true", "isolation=4", "commit", "close");
    }

    @Test
    void aPublicRequestIsRefusedBeforeAnyDatabaseIsOpened() {
        assertFails(() -> service().search(null, ALL, false), Code.BAD_USER_INPUT, "unavailable");

        assertThat(published.connectionsOpened).isZero();
        assertThat(counting.connectionsOpened).isZero();
    }

    @Test
    void selectorsCannotBeMixedWithConceptFocus() {
        assertFails(() -> service().search(null, List.of("condition-top-20", "HP:0000822"), true), Code.BAD_USER_INPUT, "do not mix");
        assertThat(counting.connectionsOpened).isZero();
    }

    @Test
    void aReleaseThatFailedItsChecksIsNotVisualized() {
        live = new PostgresSearchServiceTest.Script().onRows("FROM hm.release_check",
                PostgresSearchServiceLiveRouteTest.CHECKS.stream().map(n -> row(n, !n.equals("unit_missing"))).toList());

        assertFails(() -> visualize(ALL), Code.UPSTREAM_UNAVAILABLE, "failed validation checks");
    }

    @Test
    void aReleaseWithMissingChecksIsNotVisualized() {
        live = new PostgresSearchServiceTest.Script().onRows("FROM hm.release_check", List.of(row("participant_count", true)));

        assertFails(() -> visualize(ALL), Code.UPSTREAM_UNAVAILABLE, "incomplete");
    }

    // ---- what is asked of the database ----------------------------------------------------------------

    @Test
    void chartsReuseMembershipInsteadOfRepeatingTheMeasurementFilter() {
        var filter = Map.<String,Object>of("measurement", Map.of("concept", BP,
                "operator", "GTE", "value", 130, "unit", "mm[Hg]"));
        service().search(filter, ALL, true);
        assertThat(counting.statements.stream().filter(sql -> sql.contains("e.value_numeric>=?"))).hasSize(1);
        assertThat(counting.statements.stream().filter(sql -> sql.contains("unnest(?::integer[])"))).hasSize(2);
        assertThat((int[])live.arguments.get(2).get(1)).containsExactly(range(1,70));
        assertThat((int[])live.arguments.get(3).get(1)).containsExactly(range(1,70));
    }

    @Test
    void noRuntimeValueIsFormattedIntoTheSqlAndEveryLimitAndListIsABoundParameter() {
        live.on("array_agg(DISTINCT s.ordinal", row("Condition", "HP:0000822", ordinals(range(1, 40))))
                .onRows("readings AS", values("mmHg", 1, 40, 100));

        visualize(ALL);

        var sql = counting.statements.stream().filter(s -> s.startsWith("WITH selected")).toList();
        assertThat(sql).hasSize(3);
        assertThat(sql).allSatisfy(s -> assertThat(s).contains("LIMIT ?").doesNotContain("LIMIT 1").doesNotContain("CASE"));
        assertThat(sql.get(1)).contains("e.relationship=ANY(?)").doesNotContain("OMOP:45884467");
        assertThat(sql.get(2)).contains("e.concept=ANY(?)").doesNotContain("IN (?").doesNotContain(BP);
        // Chart parameters begin with release and the already selected ordinal array.
        var args = live.arguments;
        assertThat(args.get(1)).containsExactly(PostgresSearchServiceTest.RELEASE, 1001L);
        assertThat(args.get(2).get(2)).isEqualTo(new String[] {"OMOP:45884467", "ONESELF"});
        assertThat(args.get(2).get(3)).isEqualTo(1001L);
        assertThat((String[]) args.get(3).get(2)).contains(BP, "BP_SYSTOLIC", "FAST_GLUC_BLD", "OMOP:4156660").doesNotContain("ALBUMIN_IN_BLOOD");
        assertThat(args.get(3).get(3)).isEqualTo(32001L);
    }

    @Test
    void theLabListIsSortedAndLeavesOutAStigmatizingConcept() {
        live.onRows("readings AS", values("mmHg", 1, 40, 100));
        var settings = new SearchSettings(PostgresSearchServiceTest.RELEASE, PostgresSearchServiceTest.KEY, 1000, 1000, List.of(BP));

        service(settings).search(null, List.of("diabetes-labs"), true);

        var concepts = (String[]) live.arguments.get(3).get(2);
        assertThat(concepts).doesNotContain(BP).isSorted();
    }

    // ---- conditions and procedures --------------------------------------------------------------------

    @Test
    void conditionsAreRankedByTheirReleasedCountHighestFirstAndProceduresAreKeptApart() {
        live.on("array_agg(DISTINCT s.ordinal",
                row("Condition", "HP:0000822", ordinals(range(1, 50))),
                row("Condition", "HP:0001627", ordinals(range(1, 35))),
                row("Procedure", "SNOMED:232717009", ordinals(range(21, 70))));

        var summary = map(visualize(List.of("condition-top-20", "procedure-top-20")).get("summary"));

        assertThat(list(summary.get("conditions"))).extracting(c -> c.get("condition_concept")).containsExactly("HP:0000822", "HP:0001627");
        assertThat(list(summary.get("conditions")).getFirst()).containsEntry("condition_status", "PRESENT")
                .containsEntry("relationship_to_participant", "ONESELF").containsEntry("count_mode", "OBFUSCATED");
        assertThat(counts(summary.get("conditions"))).isSortedAccordingTo(Comparator.reverseOrder());
        assertThat(list(summary.get("procedures"))).extracting(p -> p.get("procedure_concept")).containsExactly("SNOMED:232717009");
        assertThat(list(summary.get("procedures")).getFirst()).doesNotContainKey("relationship_to_participant");
        assertThat(summary).doesNotContainKey("measurements");
    }

    @Test
    void aSingleSelectorReturnsOnlyItsOwnChart() {
        live.on("array_agg(DISTINCT s.ordinal", row("Condition", "HP:0000822", ordinals(range(1, 50))),
                row("Procedure", "SNOMED:232717009", ordinals(range(21, 70))));

        assertThat(map(visualize(List.of("procedure-top-20")).get("summary"))).containsOnlyKeys("procedures");
        assertThat(map(visualize(List.of("condition-top-20")).get("summary"))).containsOnlyKeys("conditions");
    }

    @Test
    void aConceptBelowTheMinimumIsNotListedAndLeavesNoRankGap() {
        live.on("array_agg(DISTINCT s.ordinal", row("Condition", "HP:0000822", ordinals(range(1, 50))),
                row("Condition", "HP:0009999", ordinals(range(1, 3))));

        var conditions = list(map(visualize(List.of("condition-top-20")).get("summary")).get("conditions"));

        assertThat(conditions).extracting(c -> c.get("condition_concept")).containsExactly("HP:0000822");
    }

    @Test
    void onlyTwentyConceptsAreReturnedWhateverNumberQualify() {
        // 25 disjoint groups of 20..44 participants, each in one study and consent group.
        List<List<Object>> cohort = new ArrayList<>();
        List<List<Object>> concepts = new ArrayList<>();
        int next = 1;
        for (int i = 0; i < 25; i++) {
            int size = 20 + i;
            for (int k = 0; k < size; k++) cohort.add(row(next + k, "S" + (i % 2 + 1), "GRU"));
            concepts.add(row("Condition", String.format("HP:%07d", i + 1), ordinals(range(next, next + size - 1))));
            next += size;
        }
        useCohort(cohort);
        live.onRows("array_agg(DISTINCT s.ordinal", concepts);

        var conditions = list(map(visualize(List.of("condition-top-20")).get("summary")).get("conditions"));

        assertThat(conditions).hasSize(20);
        assertThat(counts(conditions)).isSortedAccordingTo(Comparator.reverseOrder());
        // The largest groups lead; the five smallest cannot all make the list.
        assertThat(conditions).extracting(c -> c.get("condition_concept")).contains("HP:0000025", "HP:0000024");
    }

    @Test
    void aStigmatizingConceptIsNeverListed() {
        live.on("array_agg(DISTINCT s.ordinal", row("Condition", PostgresSearchServiceTest.STIGMATIZING, ordinals(range(1, 50))),
                row("Condition", "HP:0000822", ordinals(range(1, 40))));
        var settings = new SearchSettings(PostgresSearchServiceTest.RELEASE, PostgresSearchServiceTest.KEY, 1000, 1000,
                List.of(PostgresSearchServiceTest.STIGMATIZING));

        var conditions = list(map(service(settings).search(null, List.of("condition-top-20"), true).get("summary")).get("conditions"));

        assertThat(conditions).extracting(c -> c.get("condition_concept")).containsExactly("HP:0000822");
    }

    @Test
    void theSameRequestGivesTheSameCountsEveryTime() {
        live.on("array_agg(DISTINCT s.ordinal", row("Condition", "HP:0000822", ordinals(range(1, 50))));

        assertThat(visualize(ALL)).isEqualTo(visualize(ALL));
    }

    // ---- the cohort -----------------------------------------------------------------------------------

    @Test
    void theCohortCountAndEachConsentGroupAreProtectedAndListedUnderTheirStudy() {
        var response = visualize(List.of("condition-top-20"));

        assertThat(response).containsEntry("count_mode", "OBFUSCATED").containsEntry("count_status", "REPORTED")
                .containsEntry("min_count", BigInteger.TEN).containsEntry("focus", List.of()).doesNotContainKey("record_count");
        assertThat(((BigInteger) response.get("participant_count")).longValue()).isBetween(67L, 73L);
        var groups = list(response.get("studies"));
        assertThat(groups).extracting(g -> g.get("research_study") + "/" + g.get("consent_group"))
                .containsExactly("S1/GRU", "S1/HMB", "S2/GRU");
        assertThat(groups.getFirst()).containsEntry("name", "Study one");
    }

    @Test
    void aCohortBelowTheMinimumReleasesNoCountAndNoCharts() {
        List<List<Object>> small = new ArrayList<>();
        for (int i = 1; i <= 5; i++) small.add(row(i, "S1", "GRU"));
        useCohort(small);
        live.on("array_agg(DISTINCT s.ordinal", row("Condition", "HP:0000822", ordinals(range(1, 5))));

        var response = visualize(ALL);

        assertThat(response).containsEntry("count_status", "BELOW_MIN_COUNT").doesNotContainKey("participant_count");
        assertThat(map(response.get("summary"))).isEmpty();
    }

    // ---- numeric distributions --------------------------------------------------------------------------

    @Test
    void aLabIsReleasedUnderTheModelsObservationTypeWithItsUnitAndQuartileBins() {
        useCohort(labCohort());
        live.onRows("readings AS", values("mmHg", 1, 80, 0));

        var measurements = list(map(visualize(List.of("diabetes-labs")).get("summary")).get("measurements"));

        assertThat(measurements).hasSize(1);
        var parent = measurements.getFirst();
        assertThat(parent).containsEntry("observation_type", "BP_SYSTOLIC").containsEntry("bin_unit", "mmHg")
                .containsEntry("count_status", "REPORTED").doesNotContainKey("record_count");
        var bins = list(parent.get("values"));
        // Values 1..80: quartile cut points 20.75, 40.5 and 60.25, with open first and last bins.
        assertThat(bins).hasSize(4);
        assertThat(bins.get(0)).doesNotContainKey("bin_low");
        assertThat(number(bins.get(0), "bin_high")).isEqualByComparingTo("20.75");
        assertThat(number(bins.get(1), "bin_low")).isEqualByComparingTo("20.75");
        assertThat(number(bins.get(1), "bin_high")).isEqualByComparingTo("40.5");
        assertThat(number(bins.get(2), "bin_high")).isEqualByComparingTo("60.25");
        assertThat(number(bins.get(3), "bin_low")).isEqualByComparingTo("60.25");
        assertThat(bins.get(3)).doesNotContainKey("bin_high");
        assertThat(bins).allSatisfy(b -> assertThat(b).containsEntry("observation_type", "BP_SYSTOLIC").containsEntry("count_status", "REPORTED"));
        // No bin carries the sample minimum (1) or maximum (80).
        assertThat(bins).flatExtracting(b -> List.of(b.getOrDefault("bin_low", BigDecimal.valueOf(-1)), b.getOrDefault("bin_high", BigDecimal.valueOf(-1))))
                .noneMatch(v -> ((BigDecimal) v).compareTo(BigDecimal.ONE) == 0 || ((BigDecimal) v).compareTo(BigDecimal.valueOf(80)) == 0);
    }

    @Test
    void quartilesComeFromEveryReadingAndAParticipantCountsInEachBinHoldingOneOfTheirReadings() {
        // 80 participants, each with two readings: i and 1000 + i. All 160 readings give the cut points 40.75, 540.5
        // and 1040.25, so participants 1-40 are in the first and third bins and 41-80 in the second and fourth.
        // One value per participant (the old rule) would have cut 80 values at 20.75, 40.5 and 60.25 instead.
        useCohort(labCohort());
        List<List<Object>> readings = new ArrayList<>(values("mmHg", 1, 80, 0));
        readings.addAll(values("mmHg", 1, 80, 1000));
        live.onRows("readings AS", readings);

        var parent = list(map(visualize(List.of("diabetes-labs")).get("summary")).get("measurements")).getFirst();
        var bins = list(parent.get("values"));

        assertThat(bins).hasSize(4);
        assertThat(number(bins.get(0), "bin_high")).isEqualByComparingTo("40.75");
        assertThat(number(bins.get(1), "bin_high")).isEqualByComparingTo("540.5");
        assertThat(number(bins.get(2), "bin_high")).isEqualByComparingTo("1040.25");
        assertThat(bins).allSatisfy(b -> assertThat(count(b)).isBetween(37L, 43L));
        // Participants are counted once per bin, not once overall: the bins add up to about twice the cohort
        // (at least 4 x 37 = 148 against a cohort of at most 83, whatever the noise).
        long total = count(parent);
        assertThat(total).isBetween(77L, 83L);
        assertThat(bins.stream().mapToLong(VisualizationSummaryServiceTest::count).sum()).isGreaterThan(total + 60);
    }

    @Test
    void severalReadingsOfOneParticipantInTheSameBinCountThatParticipantOnce() {
        // Participants 1-40 read 10, 11 and 12; participants 41-80 read 90, 91 and 92. The cut points over the 240
        // readings are 11, 51 and 91. Participants 1-40 have two readings in the second bin and 41-80 have two in
        // the fourth, but a bin counts participants, not readings: about 40 each, never about 80.
        useCohort(labCohort());
        List<List<Object>> readings = new ArrayList<>();
        for (int i = 1; i <= 40; i++) for (int v = 10; v <= 12; v++) readings.add(row(i, BP, "mmHg", new BigDecimal(v)));
        for (int i = 41; i <= 80; i++) for (int v = 90; v <= 92; v++) readings.add(row(i, BP, "mmHg", new BigDecimal(v)));
        live.onRows("readings AS", readings);

        var parent = list(map(visualize(List.of("diabetes-labs")).get("summary")).get("measurements")).getFirst();
        var bins = list(parent.get("values"));

        assertThat(bins).hasSize(4);
        assertThat(number(bins.get(0), "bin_high")).isEqualByComparingTo("11");
        assertThat(number(bins.get(1), "bin_high")).isEqualByComparingTo("51");
        assertThat(number(bins.get(2), "bin_high")).isEqualByComparingTo("91");
        assertThat(bins.get(3)).doesNotContainKey("bin_high");
        assertThat(bins).allSatisfy(b -> assertThat(count(b)).isBetween(37L, 43L));
        assertThat(count(parent)).isBetween(77L, 83L);
    }

    @Test
    void aDistributionWithAnyProtectedBinReleasesTheTotalButNotTheBinGeometry() {
        // The 40 participants of one consent group: 5 at 1, 15 at 50 and 20 at 99. The cut points are 50 and 74.5, so
        // the bins hold 5, 15 and 20. Two bins could be shown, but the 5 cannot, and showing only some bins would
        // reveal where the protected one sits, so none of the geometry is released.
        useCohort(labCohort());
        List<List<Object>> skewed = new ArrayList<>();
        for (int i = 1; i <= 40; i++) skewed.add(row(i, BP, "mmHg", new BigDecimal(i <= 5 ? 1 : i <= 20 ? 50 : 99)));
        live.onRows("readings AS", skewed);

        var measurements = list(map(visualize(List.of("diabetes-labs")).get("summary")).get("measurements"));

        assertThat(measurements).hasSize(1);
        assertThat(measurements.getFirst()).containsEntry("count_status", "REPORTED").doesNotContainKey("values");
    }

    @Test
    void aLabMeasuredFewerThanTheMinimumIsNotListed() {
        useCohort(labCohort());
        live.onRows("readings AS", values("mmHg", 1, 4, 0));

        assertThat(map(visualize(List.of("diabetes-labs")).get("summary"))).containsEntry("measurements", List.of());
    }

    @Test
    void theSameConceptInTwoUnitsIsTwoSeparateDistributions() {
        useCohort(labCohort());
        List<List<Object>> both = new ArrayList<>(values("mmHg", 1, 40, 0));
        both.addAll(values("kPa", 41, 80, 0));
        live.onRows("readings AS", both);

        var measurements = list(map(visualize(List.of("diabetes-labs")).get("summary")).get("measurements"));

        assertThat(measurements).extracting(m -> m.get("bin_unit")).containsExactlyInAnyOrder("mmHg", "kPa");
    }

    // ---- limits -----------------------------------------------------------------------------------------

    @Test
    void aCohortLargerThanTheConfiguredLimitFailsInsteadOfBeingTruncated() {
        var settings = new SearchSettings(PostgresSearchServiceTest.RELEASE, PostgresSearchServiceTest.KEY, 10, 1000);

        assertFails(() -> service(settings).search(null, ALL, true), Code.UPSTREAM_INVALID_RESPONSE, "participant limit");
    }

    @Test
    void anOrdinalOutsideTheSupportedRangeIsRefused() {
        for (int bad : new int[] {10_000_001, -1}) {
            useCohort(List.of(row(bad, "S1", "GRU")));
            assertFails(() -> visualize(ALL), Code.UPSTREAM_INVALID_RESPONSE, "ordinal");
        }
    }

    @Test
    void aParticipantWithoutAStudyOrConsentGroupCannotBeCharted() {
        for (var bad : List.of(row(1, "S1", null), row(1, null, "GRU"), row(1, "S1", " "))) {
            useCohort(List.of(bad));
            assertFails(() -> visualize(ALL), Code.UPSTREAM_INVALID_RESPONSE, "study and consent-group");
        }
    }

    @Test
    void moreConceptCellsThanConfiguredFailsTheRequest() {
        live.on("array_agg(DISTINCT s.ordinal", row("Condition", "HP:0000001", ordinals(range(1, 40))),
                row("Condition", "HP:0000002", ordinals(range(1, 30))), row("Condition", "HP:0000003", ordinals(range(1, 20))));
        var settings = new SearchSettings(PostgresSearchServiceTest.RELEASE, PostgresSearchServiceTest.KEY, 1000, 2);

        assertFails(() -> service(settings).search(null, List.of("condition-top-20"), true), Code.UPSTREAM_INVALID_RESPONSE, "cell limit");
    }

    @Test
    void moreMeasurementRowsThanTheGuardAllowsFailsTheRequest() {
        useCohort(List.of(row(1, "S1", "GRU"), row(2, "S1", "GRU")));
        List<List<Object>> flood = new ArrayList<>();
        for (int i = 0; i < 65; i++) flood.add(row(1, BP, "u" + i, BigDecimal.ONE));
        live.onRows("readings AS", flood);
        var settings = new SearchSettings(PostgresSearchServiceTest.RELEASE, PostgresSearchServiceTest.KEY, 2, 1000);

        assertFails(() -> service(settings).search(null, ALL, true), Code.UPSTREAM_INVALID_RESPONSE, "measurement limit");
    }

    @Test
    void aFailingQueryRollsTheTransactionBackAndLeaksNothing() {
        counting.failures.put("readings AS", "57014");

        assertFails(() -> visualize(ALL), Code.UPSTREAM_TIMEOUT, "");
        assertThat(counting.connectionCalls).contains("rollback").doesNotContain("commit");
    }
}
