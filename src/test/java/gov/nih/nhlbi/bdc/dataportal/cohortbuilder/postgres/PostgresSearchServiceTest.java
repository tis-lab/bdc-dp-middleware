package gov.nih.nhlbi.bdc.dataportal.cohortbuilder.postgres;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import gov.nih.nhlbi.bdc.dataportal.cohortbuilder.shared.ApiException;
import gov.nih.nhlbi.bdc.dataportal.cohortbuilder.shared.ApiException.Code;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static gov.nih.nhlbi.bdc.dataportal.cohortbuilder.postgres.FakeJdbc.row;

/**
 * The search service against a scripted JDBC layer: the disclosure flow, the role and timeout of each
 * route, and what happens when a query or the release metadata is wrong. The SQL itself is exercised by
 * {@link SearchDatabaseIntegrationTest} against a real PostgreSQL.
 */
class PostgresSearchServiceTest {
    static final String RELEASE = "unit-test-release";
    static final String KEY = "synthetic-unit-test-key-32-characters";
    static final String STIGMATIZING = "MONDO:0005015";

    final FakeJdbc published = new FakeJdbc();
    final FakeJdbc counting = new FakeJdbc();
    final FakeJdbc metadata = new FakeJdbc();
    Script publishedRows;
    Script metadataRows;

    /** Answers a query with the rows of the first route whose fragment the SQL contains. */
    static final class Script implements FakeJdbc.Responder {
        private record Route(Predicate<String> match, List<List<Object>> rows) {}
        private final List<Route> routes = new ArrayList<>();
        final List<List<Object>> arguments = new ArrayList<>();

        @SafeVarargs
        final Script on(String fragment, List<Object>... rows) {
            return onRows(fragment, List.of(rows));
        }

        Script onRows(String fragment, List<List<Object>> rows) {
            routes.add(new Route(sql -> sql.contains(fragment), rows));
            return this;
        }

        @Override
        public List<List<Object>> rows(String sql, List<Object> args) {
            arguments.add(args);
            return routes.stream().filter(r -> r.match().test(sql)).findFirst().map(Route::rows).orElse(List.of());
        }
    }

    @BeforeEach
    void happyPath() {
        publishedRows = new Script().on("FROM hm.public_summary",
                row("REPORTED", 37, FakeJdbc.texts("S1", "S2"), 0, "{\"participants\":{\"count_mode\":\"OBFUSCATED\",\"count_status\":\"REPORTED\",\"participant_count\":37}}"));
        metadataRows = new Script()
                .on("FROM catalog.release", row("loading"))
                .on("FROM catalog.study", row("S1", "Study one"), row("S2", null));
    }

    PostgresSearchService service() {
        return service(new SearchSettings(RELEASE, KEY, 1000, 1000, List.of(STIGMATIZING)));
    }

    PostgresSearchService service(SearchSettings settings) {
        return new PostgresSearchService(published.dataSource(publishedRows), counting.dataSource((sql, args) -> List.of()),
                metadata.dataSource(metadataRows), settings);
    }

    static void assertFails(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, Code code, String message) {
        assertThatThrownBy(call)
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo(code))
                .hasMessageContaining(message);
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> map(Object value) {
        return (Map<String, Object>) value;
    }

    private static String ethnicityFacets(String unknown) {
        return """
            {"demographics":[{"id":"urn:test:ethnicity","summarized_slot":"ethnicity",
              "count_mode":"OBFUSCATED","count_status":"REPORTED","participant_count":37,
              "values":[
                {"id":"urn:test:hispanic","summarized_slot":"ethnicity","ethnicity":"HISPANIC_OR_LATINO",
                 "count_mode":"OBFUSCATED","count_status":"WITHHELD"},
                {"id":"urn:test:non-hispanic","summarized_slot":"ethnicity","ethnicity":"NOT_HISPANIC_OR_LATINO",
                 "count_mode":"OBFUSCATED","count_status":"WITHHELD"},%s]}]}
            """.formatted(unknown);
    }

    private static final String UNKNOWN_ETHNICITY = """
        {"id":"urn:test:unknown","summarized_slot":"ethnicity","ethnicity":"UNKNOWN",
         "count_mode":"OBFUSCATED","count_status":"WITHHELD"}
        """;

    @Test
    void publishedUnknownEthnicityIsOmittedWithoutChangingCountsOrSuppressionOnEitherRoute() {
        String facets = ethnicityFacets(UNKNOWN_ETHNICITY);
        publishedRows = new Script().on("FROM hm.public_summary", row("REPORTED", 37, FakeJdbc.texts("S1"), 0, facets));
        for (boolean authenticated : List.of(false, true)) {
            var response = service().search(null, null, authenticated);
            assertThat(response).containsEntry("participant_count", BigInteger.valueOf(37));
            var demographics = (List<?>) map(response.get("summary")).get("demographics");
            var ethnicity = map(demographics.getFirst());
            assertThat(ethnicity).containsEntry("participant_count", BigInteger.valueOf(37));
            var values = (List<?>) ethnicity.get("values");
            assertThat(values).hasSize(2);
            for (Object value : values) {
                assertThat(map(value)).containsEntry("count_status", "WITHHELD").doesNotContainKey("participant_count");
            }
            assertThat(values.toString()).contains("HISPANIC_OR_LATINO", "NOT_HISPANIC_OR_LATINO").doesNotContain("UNKNOWN");
        }
        assertThat(counting.connectionsOpened).isZero();
    }

    @Test
    void reportedUnknownEthnicityStillFailsProfileValidation() {
        String unknown = UNKNOWN_ETHNICITY.replace("\"WITHHELD\"", "\"REPORTED\",\"participant_count\":12");
        publishedRows = new Script().on("FROM hm.public_summary", row("REPORTED", 37, FakeJdbc.texts("S1"), 0, ethnicityFacets(unknown)));
        assertFails(() -> service().search(null, null, false), Code.UPSTREAM_INVALID_RESPONSE, "Summary Profile");
    }

    @Test
    void withheldUnknownWithACountStillFailsDisclosureChecks() {
        String unknown = UNKNOWN_ETHNICITY.replace("\"WITHHELD\"", "\"WITHHELD\",\"participant_count\":12");
        publishedRows = new Script().on("FROM hm.public_summary", row("REPORTED", 37, FakeJdbc.texts("S1"), 0, ethnicityFacets(unknown)));
        assertFails(() -> service().search(null, null, false), Code.UPSTREAM_INVALID_RESPONSE, "count/status mismatch");
    }

    @Test
    void otherInvalidEthnicityValuesStillFailProfileValidation() {
        publishedRows = new Script().on("FROM hm.public_summary", row("REPORTED", 37, FakeJdbc.texts("S1"), 0,
                ethnicityFacets(UNKNOWN_ETHNICITY.replace("UNKNOWN", "UNRECOGNIZED"))));
        assertFails(() -> service().search(null, null, false), Code.UPSTREAM_INVALID_RESPONSE, "Summary Profile");
    }

    // ---- start-up ---------------------------------------------------------------------------------

    @Test
    void refusesToStartWithoutAReleaseOrAStrongNoiseKey() {
        for (var weak : List.of(new SearchSettings("", KEY, 10, 10), new SearchSettings("bad release!", KEY, 10, 10),
                new SearchSettings(RELEASE, "", 10, 10), new SearchSettings(RELEASE, "too-short", 10, 10))) {
            assertThatThrownBy(() -> service(weak)).isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("PG_RELEASE");
        }
    }

    // ---- the open route: published summaries only -------------------------------------------------

    @Test
    void theOpenRouteAnswersFromThePublishedSummaryUnderThePublicRoleOnly() {
        var response = service().search(null, null, false);

        assertThat(response).containsEntry("release", RELEASE).containsEntry("count_mode", "OBFUSCATED")
                .containsEntry("count_status", "REPORTED")
                .containsEntry("participant_count", BigInteger.valueOf(37))
                .containsEntry("suppressed_study_count", BigInteger.ZERO)
                .doesNotContainKey("research_studies");
        // The model's participants block is not exported; the count is carried by the response itself.
        assertThat(map(response.get("summary"))).doesNotContainKey("participants");
        // Listed studies carry a label only when the catalog has one.
        assertThat(response.get("studies").toString()).contains("research_study=S1", "name=Study one")
                .contains("research_study=S2").doesNotContain("name=null");

        // Never the counting pool, and read-only, repeatable-read and committed on the public pool.
        assertThat(counting.connectionsOpened).isZero();
        assertThat(published.statements).anyMatch(s -> s.equals("SET LOCAL ROLE api_public"))
                .anyMatch(s -> s.equals("SET LOCAL statement_timeout = '2s'"));
        assertThat(published.connectionCalls).containsSubsequence("readOnly=true", "isolation=4", "autoCommit=false", "commit", "close");
        assertThat(published.connectionCalls).doesNotContain("rollback");
        assertThat(metadata.statements).contains("SET LOCAL ROLE api_public");
    }

    @Test
    void theOpenRouteAsksForTheNormalizedTermsOfTheFilterOnly() {
        service().search(SearchFilterTest.condition("HP:0000822"), null, false);

        // The published row is looked up by release and by the sorted term list, never by free text.
        assertThat(publishedRows.arguments).anySatisfy(args -> assertThat(args).hasSize(2).first().isEqualTo(RELEASE));
    }

    @Test
    void anOpenSearchThatNeedsMoreThanSimpleInclusionIsRefusedBeforeAnyQuery() {
        var filter = Map.<String, Object>of("or", List.of(SearchFilterTest.condition("HP:1"), SearchFilterTest.condition("HP:2")));

        assertFails(() -> service().search(filter, null, false), Code.BAD_USER_INPUT, "Open search supports only");
        assertThat(published.statements).isEmpty();
        assertThat(published.connectionsOpened).isZero();
    }

    @Test
    void aStigmatizingConceptCannotBeUsedAsAFilterOrAsAFocus() {
        assertFails(() -> service().search(SearchFilterTest.condition(STIGMATIZING), null, false),
                Code.BAD_USER_INPUT, "cannot be used as a filter or focus");
        assertFails(() -> service().search(SearchFilterTest.condition("HP:0000822"), List.of(STIGMATIZING), false),
                Code.BAD_USER_INPUT, "cannot be used as a filter or focus");
        assertThat(published.connectionsOpened).isZero();
    }

    @Test
    void aFilterWithNoPublishedSummaryIsUnavailableAndNeverFallsBackToALiveCount() {
        publishedRows = new Script();

        assertFails(() -> service().search(SearchFilterTest.condition("HP:0000822"), null, false),
                Code.UPSTREAM_UNAVAILABLE, "No published summary exists");
        assertThat(counting.connectionsOpened).isZero();
        assertThat(published.connectionCalls).contains("rollback").doesNotContain("commit");
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', value = {
            "a field the profile does not know       | {\"participants\":{\"count_mode\":\"OBFUSCATED\",\"count_status\":\"REPORTED\",\"participant_count\":37},\"record_count\":5} | Unsupported field",
            "a status that is not a disclosure state | {\"conditions\":[{\"count_mode\":\"OBFUSCATED\",\"count_status\":\"MAYBE\"}]} | Invalid public count disclosure",
            "an exact count mode                     | {\"conditions\":[{\"count_mode\":\"EXACT\",\"count_status\":\"REPORTED\",\"participant_count\":12}]} | Invalid public count disclosure",
            "a reported count with no number         | {\"conditions\":[{\"count_mode\":\"OBFUSCATED\",\"count_status\":\"REPORTED\"}]} | count/status mismatch",
            "a withheld count that carries a number  | {\"conditions\":[{\"count_mode\":\"OBFUSCATED\",\"count_status\":\"WITHHELD\",\"participant_count\":12}]} | count/status mismatch",
            "facets nested deeper than allowed       | {\"conditions\":[[[[[[[[[1]]]]]]]]]} | nesting limit",
            "facets that are not JSON                | {not json | Invalid published facets JSON"})
    void publishedFacetsThatBreakThePolicyAreNeverReleased(String reason, String facets, String message) {
        publishedRows = new Script().on("FROM hm.public_summary", row("REPORTED", 37, FakeJdbc.texts("S1"), 0, facets));

        assertFails(() -> service().search(null, null, false), Code.UPSTREAM_INVALID_RESPONSE, message);
    }

    // ---- release metadata -------------------------------------------------------------------------

    @Test
    void aReleaseMissingFromTheCatalogIsUnavailable() {
        metadataRows = new Script();

        assertFails(() -> service().search(null, null, false), Code.UPSTREAM_UNAVAILABLE, "missing from metadata");
    }

    @Test
    void aRetiredReleaseServesNobody() {
        metadataRows = new Script().on("FROM catalog.release", row("retired"));

        assertFails(() -> service().search(null, null, false), Code.UPSTREAM_UNAVAILABLE, "retired");
    }

    @ParameterizedTest
    @ValueSource(strings = {"loading", "active", "staged"})
    void everyStatusExceptRetiredIsServable(String status) {
        PostgresSearchService.requireServable(status);
    }

    @Test
    void conceptsAreLabelledFromTheCatalogAndUnknownOnesStayUnlabelled() {
        metadataRows = new Script()
                .on("FROM catalog.release", row("loading"))
                .on("FROM catalog.term", row("HP:0000822", "Hypertension", "HP", "Condition"))
                .on("FROM catalog.study", row("S1", "Study one"));
        publishedRows = new Script().on("FROM hm.public_summary", row("REPORTED", 37, FakeJdbc.texts("S1"), 0, "{}"));

        var terms = map(service().search(SearchFilterTest.condition("HP:0000822"), List.of("HP:9999999"), false).get("terms"));

        assertThat(terms).containsOnlyKeys("HP:0000822", "HP:9999999");
        assertThat(terms.get("HP:0000822").toString()).contains("Hypertension", "HP");
        assertThat(terms.get("HP:9999999").toString()).doesNotContain("Hypertension");
    }

    @Test
    void aConceptWhoseCatalogClassDiffersFromTheFilterIsRefused() {
        metadataRows = new Script()
                .on("FROM catalog.release", row("loading"))
                .on("FROM catalog.term", row("HP:0000822", "Hypertension", "HP", "Procedure"));

        assertFails(() -> service().search(SearchFilterTest.condition("HP:0000822"), null, false),
                Code.BAD_USER_INPUT, "Concept class does not match the catalog");
    }

    // ---- failures of the database itself ----------------------------------------------------------

    @ParameterizedTest
    @CsvSource({"57014,UPSTREAM_TIMEOUT", "08006,UPSTREAM_UNAVAILABLE", "42501,UPSTREAM_UNAVAILABLE"})
    void aFailingDatabaseIsReportedWithoutItsDetailsAndTheTransactionIsRolledBack(String sqlState, Code expected) {
        published.failures.put("hm.public_summary", sqlState);

        assertThatThrownBy(() -> service().search(null, null, false))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo(expected))
                .hasMessage("PostgreSQL search failed; check connectivity, grants and release readiness");
        assertThat(published.connectionCalls).contains("rollback", "close").doesNotContain("commit");
    }

    @Test
    void aDatabaseThatCannotBeReachedIsUnavailable() {
        published.connectFailure = "08001";

        assertFails(() -> service().search(null, null, false), Code.UPSTREAM_UNAVAILABLE, "PostgreSQL search failed");
    }

    @Test
    void aFailedRollbackDoesNotHideTheOriginalError() {
        published.failures.put("hm.public_summary", "57014");
        published.rollbackFails = true;

        assertFails(() -> service().search(null, null, false), Code.UPSTREAM_TIMEOUT, "PostgreSQL search failed");
        assertThat(published.connectionCalls).contains("rollback", "close");
    }

    @Test
    void theRoleIsSetBeforeAnythingIsReadSoNoQueryRunsAsTheLoginRole() {
        service().search(null, null, false);

        assertThat(published.statements.getFirst()).isEqualTo("SET LOCAL ROLE api_public");
        assertThat(metadata.statements.getFirst()).isEqualTo("SET LOCAL ROLE api_public");
    }

    @Test
    void aSqlExceptionFromTheRoleSwitchIsAlsoReportedGenerically() {
        published.failures.put("SET LOCAL ROLE", "42501");

        assertFails(() -> service().search(null, null, false), Code.UPSTREAM_UNAVAILABLE, "PostgreSQL search failed");
        assertThat(published.statements).noneMatch(s -> s.contains("hm.public_summary"));
    }
}
