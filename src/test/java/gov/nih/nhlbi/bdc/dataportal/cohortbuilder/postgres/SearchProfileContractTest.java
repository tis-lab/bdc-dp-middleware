package gov.nih.nhlbi.bdc.dataportal.cohortbuilder.postgres;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

class SearchProfileContractTest {
    private final SearchProfileContract contract = SearchProfileContract.current();
    private static Map<String,Object> valid() {
        return new LinkedHashMap<>(Map.of("release","fixture","min_count",SearchProfileContract.current().minCount(),
                "count_mode","OBFUSCATED","count_status","REPORTED","participant_count",120,
                "summary",Map.of(),"studies",List.of(Map.of("research_study","study:one","count_status","LISTED"))));
    }
    private void validate(Map<String,Object> response) { contract.validate(response,contract.select(false,null)); }

    @Test void selectsEachSupportedStageFromThePolicy() {
        for (boolean auth : List.of(false,true)) for (int stage : List.of(2,3,4)) {
            var tiers = SearchProfileContract.resource("policy.json").path("tiers");
            for (var tier:tiers) if(tier.path("name").asText().equals(auth?"authenticated":"public"))
                for(var configured:tier.path("stages")) if(configured.path("number").asInt()==stage) {
                    if(!configured.path("available").asBoolean()) {
                        assertThatThrownBy(()->contract.selectStage(auth,stage)).hasMessageContaining("unavailable");
                    } else {
                        var selection=contract.selectStage(auth,stage);
                        assertThat(selection.pool()).isEqualTo(configured.path("pool").asText());
                        assertThat(selection.profile()).isEqualTo(configured.path("profile").asText());
                    }
                }
        }
    }
    @Test void infersStagesAndRejectsDowngradesAndUnimplementedStages() {
        var h=SearchFilterTest.condition("HP:0000822");
        assertThat(contract.select(true,h).live()).isFalse();
        assertThat(contract.select(true,Map.of("not",h)).stage()).isEqualTo(3);
        assertThat(contract.select(true,Map.of("and",List.of(h,Map.of("sex",List.of("MALE"))))).stage()).isEqualTo(4);
        assertThatThrownBy(()->contract.select(false,Map.of("sex",List.of("MALE")))).hasMessageContaining("unavailable");
        for(int stage:List.of(0,1,5,6,99)) assertThatThrownBy(()->contract.selectStage(true,stage)).isInstanceOf(gov.nih.nhlbi.bdc.dataportal.cohortbuilder.shared.ApiException.class);
    }
    @Test void policyChangesCannotSilentlyReleaseAnUnsupportedProfileOrPool() {
        ObjectNode policy=(ObjectNode)SearchProfileContract.resource("policy.json");
        var stage=(ObjectNode)policy.path("tiers").get(0).path("stages").get(2);
        stage.put("profile","ExactTotalsSummaryResponse");
        assertThatThrownBy(()->new SearchProfileContract(policy).selectStage(false,2)).hasMessageContaining("Totals");
        stage.put("profile","TotalsSummaryResponse");stage.put("pool","api_counting");
        assertThatThrownBy(()->new SearchProfileContract(policy).selectStage(false,2)).hasMessageContaining("pool");
    }
    @Test void validatesReportedAndOmittedCountsWithoutCoercingInvalidValues() {
        validate(valid());
        for(String status:List.of("BELOW_MIN_COUNT","WITHHELD")) {
            var response=valid();response.put("count_status",status);response.remove("participant_count");validate(response);
            response.put("participant_count",null);assertThatThrownBy(()->validate(response)).isInstanceOf(gov.nih.nhlbi.bdc.dataportal.cohortbuilder.shared.ApiException.class);
            response.put("participant_count",15);assertThatThrownBy(()->validate(response)).isInstanceOf(gov.nih.nhlbi.bdc.dataportal.cohortbuilder.shared.ApiException.class);
        }
        for(Object value:List.of(-1,3,2.5,"120")) {
            var response=valid();response.put("participant_count",value);assertThatThrownBy(()->validate(response)).isInstanceOf(gov.nih.nhlbi.bdc.dataportal.cohortbuilder.shared.ApiException.class);
        }
        var missing=valid();missing.remove("participant_count");assertThatThrownBy(()->validate(missing)).isInstanceOf(gov.nih.nhlbi.bdc.dataportal.cohortbuilder.shared.ApiException.class);
    }
    @Test void rejectsExactCountsStudyCountsAndMalformedNestedFacets() {
        var exact=valid();exact.put("count_mode","EXACT");assertThatThrownBy(()->validate(exact)).isInstanceOf(gov.nih.nhlbi.bdc.dataportal.cohortbuilder.shared.ApiException.class);
        var studies=valid();studies.put("studies",List.of(Map.of("research_study","study:one","count_status","LISTED","participant_count",20)));
        assertThatThrownBy(()->validate(studies)).isInstanceOf(gov.nih.nhlbi.bdc.dataportal.cohortbuilder.shared.ApiException.class);
        var node=new LinkedHashMap<String,Object>(Map.of("id","summary:sex","summarized_slot","sex",
                "count_mode","OBFUSCATED","count_status","REPORTED","participant_count",50));
        var response=valid();response.put("summary",Map.of("demographics",List.of(node)));validate(response);
        node.put("values",List.of(Map.of("id","summary:bad","summarized_slot","sex","sex","INVALID",
                "count_mode","OBFUSCATED","count_status","REPORTED","participant_count",50)));
        assertThatThrownBy(()->validate(response)).hasMessage("Search response failed its disclosure Summary Profile");
    }
    @Test void enforcesDrugStatusAndCompleteStudyMetadata() {
        var drug=new LinkedHashMap<String,Object>(Map.of("id","summary:drug","drug_concept","RxCUI:1",
                "count_mode","OBFUSCATED","count_status","REPORTED","participant_count",50));
        var response=valid();response.put("summary",Map.of("drug_exposures",List.of(drug)));
        assertThatThrownBy(()->validate(response)).isInstanceOf(gov.nih.nhlbi.bdc.dataportal.cohortbuilder.shared.ApiException.class);drug.put("exposure_status","PRESENT");validate(response);
        response.put("research_studies",List.of(Map.of("id","study:one","name","Study One")));
        assertThatThrownBy(()->validate(response)).isInstanceOf(gov.nih.nhlbi.bdc.dataportal.cohortbuilder.shared.ApiException.class);
    }
    @Test void mapsOnlyUnambiguousSchemaObservationMeanings() {
        assertThat(SearchProfileContract.observationType("OMOP:4152194")).isEqualTo("BP_SYSTOLIC");
        assertThat(SearchProfileContract.observationType("BP_SYSTOLIC")).isEqualTo("BP_SYSTOLIC");
        assertThatThrownBy(()->SearchProfileContract.observationType("UNKNOWN:1")).hasMessageContaining("Summary Profile");
        assertThatThrownBy(()->SearchProfileContract.observationType("OBA:2045303")).hasMessageContaining("Summary Profile");
    }
    @Test void usesPolicyThresholdAndNoiseParameters() {
        ObjectNode policy=(ObjectNode)SearchProfileContract.resource("policy.json");
        ((ObjectNode)policy.path("counting")).put("min_count",20);
        ((ObjectNode)policy.path("counting").path("noise")).put("min",-2).put("max",2);
        var changed=new SearchProfileContract(policy);
        assertThat(changed.minCount()).isEqualTo(20);assertThat(changed.noiseMin()).isEqualTo(-2);assertThat(changed.noiseMax()).isEqualTo(2);
        var response=valid();response.put("participant_count",15);
        assertThatThrownBy(()->changed.validate(response,changed.selectStage(true,3))).isInstanceOf(gov.nih.nhlbi.bdc.dataportal.cohortbuilder.shared.ApiException.class);
        response.put("min_count",20);assertThatThrownBy(()->changed.validate(response,changed.selectStage(true,3))).isInstanceOf(gov.nih.nhlbi.bdc.dataportal.cohortbuilder.shared.ApiException.class);
        response.put("participant_count",25);changed.validate(response,changed.selectStage(true,3));
    }
    @Test void reportsWhichConceptsHaveAnObservationMapping() {
        for (String c : List.of("OMOP:3000905","OMOP:3007070","OMOP:3013682","OMOP:3025315","OMOP:3036277","OMOP:3038553","OMOP:4152194","BMI"))
            assertThat(SearchProfileContract.hasObservationMapping(c)).as(c).isTrue();
        assertThat(SearchProfileContract.hasObservationMapping("OMOP:0")).isFalse();
        assertThat(SearchProfileContract.safe("OMOP:1\nforged line")).doesNotContain("\n");
        assertThat(SearchProfileContract.safe("x".repeat(500)).length()).isLessThan(110);
    }
    @Test void startupCheckFailsOnUnmappedMeasurementConceptsUnlessRelaxed() {
        var template = org.mockito.Mockito.mock(org.springframework.jdbc.core.JdbcTemplate.class);
        org.mockito.Mockito.when(template.queryForList(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.eq(String.class),
                org.mockito.ArgumentMatchers.<Object[]>any())).thenAnswer(call -> {
                    String sql = call.getArgument(0);
                    if (sql.contains("DISTINCT concept")) return List.of("OMOP:4152194","OMOP:999");
                    if (sql.contains("source_class ||") || sql.contains("'|'")) return List.of("Condition|PRESENT","DrugExposure|PRESENT","Procedure|ABSENT");
                    return List.of("ONESELF","NATURAL_MOTHER");
                });
        var jdbc = new gov.nih.nhlbi.bdc.dataportal.cohortbuilder.db.TieredJdbc(template, template);
        var settings = new SearchSettings("2026.10","12345678901234567890123456789012",100,100);
        assertThatThrownBy(() -> new ReleaseConceptCheck(jdbc, settings, true).run(null))
                .hasMessageContaining("OMOP:999").hasMessageNotContaining("OMOP:4152194");
        new ReleaseConceptCheck(jdbc, settings, false).run(null);
    }
    @Test void stigmatizingTermsCannotBeUsedAsFilterOrFocus() {
        var settings = new SearchSettings("2026.10","12345678901234567890123456789012",100,100,List.of("HP:0009999"));
        var service = new PostgresSearchService(null, null, null, settings);   // the guard runs before any database access
        for (boolean authenticated : List.of(false, true)) {
            assertThatThrownBy(() -> service.search(SearchFilterTest.condition("HP:0009999"), null, authenticated))
                    .hasMessageContaining("cannot be used as a filter or focus");
            assertThatThrownBy(() -> service.search(SearchFilterTest.condition("HP:0000822"), List.of("HP:0009999"), authenticated))
                    .hasMessageContaining("cannot be used as a filter or focus");
        }
        assertThat(new SearchSettings("r","12345678901234567890123456789012",1,1).stigmatizingTerms()).isEmpty();
        assertThatThrownBy(() -> new SearchSettings("r","12345678901234567890123456789012",1,1,List.of("not a curie")))
                .isInstanceOf(RuntimeException.class);
    }
    @Test void settingsBindFromPropertiesIncludingAnEmptyStigmatizingList() {
        for (String listed : List.of("", "HP:1, HP:2")) {
            var source = new org.springframework.boot.context.properties.source.MapConfigurationPropertySource(Map.of(
                    "app.search.release", "2026.10", "app.search.noise-key", "12345678901234567890123456789012",
                    "app.search.stigmatizing-terms", listed));
            var bound = new org.springframework.boot.context.properties.bind.Binder(source).bind("app.search", SearchSettings.class).get();
            assertThat(bound.release()).isEqualTo("2026.10");
            assertThat(bound.maxCells()).isEqualTo(1000);
            assertThat(bound.stigmatizingTerms()).isEqualTo(listed.isEmpty() ? List.of() : List.of("HP:1", "HP:2"));
        }
    }
    @Test void retiredReleasesAreNotServed() {
        PostgresSearchService.requireServable("active");
        PostgresSearchService.requireServable("loading");   // synthetic fixtures are loaded in this state
        assertThatThrownBy(() -> PostgresSearchService.requireServable("retired")).hasMessageContaining("retired");
    }
    @Test void startupCheckRejectsOutOfEnumStatusesAndRelationships() {
        var template = org.mockito.Mockito.mock(org.springframework.jdbc.core.JdbcTemplate.class);
        org.mockito.Mockito.when(template.queryForList(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.eq(String.class),
                org.mockito.ArgumentMatchers.<Object[]>any())).thenAnswer(call -> {
                    String sql = call.getArgument(0);
                    if (sql.contains("DISTINCT concept")) return List.of("OMOP:4152194");
                    if (sql.contains("'|'")) return List.of("Condition|PRESENT","Condition|HISTORICAL","Procedure|HISTORICAL","DrugExposure|<null>","DrugExposure|BOGUS");
                    return List.of("ONESELF","COUSIN");
                });
        var jdbc = new gov.nih.nhlbi.bdc.dataportal.cohortbuilder.db.TieredJdbc(template, template);
        var settings = new SearchSettings("2026.10","12345678901234567890123456789012",100,100);
        assertThatThrownBy(() -> new ReleaseConceptCheck(jdbc, settings, true).run(null))
                .hasMessageContaining("Procedure|HISTORICAL").hasMessageContaining("DrugExposure|<null>")
                .hasMessageContaining("DrugExposure|BOGUS").hasMessageContaining("COUSIN")
                .hasMessageNotContaining("Condition|HISTORICAL").hasMessageNotContaining("Condition|PRESENT");
    }
}
