package gov.nih.nhlbi.bdc.dataportal.cohortbuilder.postgres;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class SyntheticSummaryCompatibilityTest {
    private static Map<String,Object> response(Map<String,Object> summary) {
        return new LinkedHashMap<>(Map.of("release","fixture", "min_count",10,
                "count_mode","OBFUSCATED","count_status","REPORTED","participant_count",120,
                "summary",summary,"studies",List.of()));
    }
    private static Map<String,Object> node(Map<String,Object> fields) {
        var node = new LinkedHashMap<String,Object>(Map.of("id","urn:test:summary", "count_mode","OBFUSCATED",
                "count_status","WITHHELD"));
        node.putAll(fields);return node;
    }
    @Test void omitsUnmappedMeasurementsButKeepsMappedConceptsAndCountsUntouched() {
        var mapped=node(Map.of("observation_type","OBA:0000061"));
        var summary=Map.<String,Object>of("measurements",List.of(mapped,node(Map.of("observation_type","OBA:2045303"))));
        var response=response(summary);
        SyntheticSummaryCompatibility.omitUnmapped(response);
        assertThat(response).containsEntry("participant_count",120);
        assertThat(response.get("summary")).isEqualTo(Map.of("measurements",List.of(mapped)));
        assertThat(summary.get("measurements")).asList().hasSize(2);
    }
    @Test void dropsTheWholeDemographicDistributionWhenOneCategoryCannotBeRepresented() {
        var bad=node(Map.of("summarized_slot","ethnicity", "values",List.of(
                node(Map.of("ethnicity","HISPANIC_OR_LATINO")),node(Map.of("ethnicity","UNKNOWN")))));
        var sex=node(Map.of("summarized_slot","sex","values",List.of(node(Map.of("sex","FEMALE")))));
        var response=response(Map.of("demographics",List.of(bad,sex)));
        SyntheticSummaryCompatibility.omitUnmapped(response);
        assertThat(response.get("summary")).isEqualTo(Map.of("demographics",List.of(sex)));
    }
    @Test void omitsUnsupportedRaceStatusAndRelationshipLabels() {
        for(var field:List.of(Map.<String,Object>of("race",List.of("BAD")),
                Map.<String,Object>of("procedure_status","BAD"),
                Map.<String,Object>of("relationship_to_participant","BAD"))) {
            var response=response(Map.of("conditions",List.of(node(field))));
            SyntheticSummaryCompatibility.omitUnmapped(response);
            assertThat(response.get("summary")).isEqualTo(Map.of("conditions",List.of()));
        }
    }
    @Test void retainsAllSchemaPermittedHistoricalStatuses() {
        for(String status:List.of("PRESENT", "ABSENT", "HISTORICAL", "UNKNOWN")) {
            var item=node(Map.of("condition_status",status));
            var response=response(Map.of("conditions",List.of(item)));
            SyntheticSummaryCompatibility.omitUnmapped(response);
            assertThat(response.get("summary")).isEqualTo(Map.of("conditions",List.of(item)));
        }
    }
    @Test void doesNotDisableValidationOfCountsOrForbiddenFields() {
        var contract=SearchProfileContract.current();
        for(var fields:List.of(Map.<String,Object>of("participant_count",2),Map.<String,Object>of("records",List.of("record:1")))) {
            var response=response(Map.of());response.putAll(fields);
            SyntheticSummaryCompatibility.omitUnmapped(response);
            assertThatThrownBy(()->contract.validate(response,contract.select(false,null)))
                    .isInstanceOf(gov.nih.nhlbi.bdc.dataportal.cohortbuilder.shared.ApiException.class);
        }
    }
    @Test void doesNotHideUnexpectedFacetsOrMalformedValues() {
        var response=response(Map.of("unexpected",List.of(node(Map.of("ethnicity","UNKNOWN"))),"demographics","bad"));
        var original=response.get("summary");
        SyntheticSummaryCompatibility.omitUnmapped(response);
        assertThat(response.get("summary")).isEqualTo(original);
    }
    @Test void compatibilityIsOffUnlessExplicitlyEnabled() {
        assertThat(new SearchSettings("fixture","k".repeat(32),100,100).syntheticOmitUnmappedSummaries()).isFalse();
    }
}
