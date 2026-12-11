package gov.nih.nhlbi.bdc.dataportal.cohortbuilder.postgres;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.assertj.core.api.Assertions.*;
class SearchFilterTest {
    static Map<String,Object> condition(String term){return Map.of("condition",Map.of("concept",term));}
    @Test void routesOnlySimpleInclusionsToPublic() {
        assertThat(SearchFilter.compile(null).publicTerms()).isEmpty();
        assertThat(SearchFilter.compile(condition("HP:1")).publicTerms()).containsExactly("HP:1");
        assertThat(SearchFilter.compile(Map.of("and",List.of(condition("MONDO:2"),condition("HP:1")))).publicTerms()).containsExactly("HP:1","MONDO:2");
        assertThat(SearchFilter.compile(Map.of("or",List.of(condition("HP:1")))).publicTerms()).isNull();
        assertThat(SearchFilter.compile(Map.of("not",condition("HP:1"))).publicTerms()).isNull();
    }
    @Test void exclusionsMeanNotPresentNotExplicitAbsent() {
        var f=SearchFilter.compile(Map.of("condition",Map.of("concept","HP:1","selection","EXCLUDE")));
        assertThat(f.sql()).startsWith("NOT EXISTS");assertThat(f.parameters()).contains("PRESENT").doesNotContain("ABSENT");
        var group=SearchFilter.compile(Map.of("not",Map.of("and",List.of(condition("HP:1"),condition("MONDO:2")))));
        assertThat(group.sql()).startsWith("NOT (").contains(" AND ");
    }
    @Test void explicitAbsentRemainsDistinct() {
        var f=SearchFilter.compile(Map.of("condition",Map.of("concept","HP:1","status","ABSENT")));
        assertThat(f.sql()).startsWith("EXISTS");assertThat(f.parameters()).contains("ABSENT");assertThat(f.publicTerms()).isNull();
    }
    @Test void ageUsesIndexDaysWithoutFallback() {
        var f=SearchFilter.compile(Map.of("age",Map.of("gteDays",100,"ltDays",3750)));
        assertThat(f.parameters()).containsExactly(100,3750);
        assertThat(f.sql()).contains("a.age_at_index_days>=?", "a.age_at_index_days<?").doesNotContain("baseline", "coalesce");
        assertThat(f.publicTerms()).isNull();
        assertThat(SearchFilter.compile(Map.of("age",Map.of("gteDays",0))).parameters()).containsExactly(0);
        assertThat(SearchFilter.compile(Map.of("age",Map.of("ltDays",3650))).parameters()).containsExactly(3650);
        for (Map<String,Object> bounds : List.of(Map.<String,Object>of(), Map.<String,Object>of("gteDays",-1),
                Map.<String,Object>of("gteDays",1.5), Map.<String,Object>of("gteDays",2147483648L),
                Map.<String,Object>of("gteDays",200,"ltDays",100), Map.<String,Object>of("gteDays",100,"ltDays",100),
                Map.<String,Object>of("source","BASELINE","gteDays",0))) {
            assertThatThrownBy(()->SearchFilter.compile(Map.of("age",bounds))).isInstanceOf(RuntimeException.class);
        }
    }
    @Test void ageRangesAreFreeFormButAtLeastOnePolicyBinWide() {
        var bins=SearchProfileContract.current().ageBins();
        assertThat(bins.widthDays()).isEqualTo(3650);assertThat(bins.openEndedFromDays()).isEqualTo(32850);
        // 50 to 60 years is exactly one bin and is searched as typed, not snapped to a preset bucket.
        assertThat(SearchFilter.compile(Map.of("age",Map.of("gteDays",18250,"ltDays",21900))).parameters()).containsExactly(18250,21900);
        for (Map<String,Object> narrow : List.of(Map.<String,Object>of("gteDays",19000,"ltDays",20000),   // 52-55 years
                Map.<String,Object>of("gteDays",18250,"ltDays",21899), Map.<String,Object>of("ltDays",3649),
                Map.<String,Object>of("ltDays",1), Map.<String,Object>of("gteDays",32851)))
            assertThatThrownBy(()->SearchFilter.compile(Map.of("age",narrow))).hasMessageContaining("at least one 10-year bin");
        assertThat(SearchFilter.compile(Map.of("age",Map.of("gteDays",32850))).parameters()).containsExactly(32850);
    }
    @Test void categoriesUseRecordedValuesAndOrWithinEachSelection() {
        for (String key : List.of("sex","race","ethnicity")) {
            var values=new ArrayList<>(SearchEnums.values(key));
            var f=SearchFilter.compile(Map.of(key,values));
            assertThat(f.parameters()).containsExactlyElementsOf(values);
            assertThat(f.publicTerms()).isNull();
            assertThat(f.sql()).contains(" IN (");
            assertThatThrownBy(()->SearchFilter.compile(Map.of(key,List.of()))).hasMessageContaining("values");
            assertThatThrownBy(()->SearchFilter.compile(Map.of(key,List.of("INVALID")))).hasMessageContaining("Invalid");
            assertThatThrownBy(()->SearchFilter.compile(Map.of(key,Collections.nCopies(9,values.getFirst())))).hasMessageContaining("eight");
            assertThatThrownBy(()->SearchFilter.compile(Map.of(key,values.getFirst()))).hasMessageContaining("values");
        }
        var race=SearchFilter.compile(Map.of("race",List.of("WHITE","WHITE","ASIAN")));
        assertThat(race.parameters()).containsExactly("WHITE","ASIAN");
        assertThat(race.sql()).contains("unnest(a.race)");
    }
    @ParameterizedTest @ValueSource(strings={"EQ","GT","GTE","LT","LTE","BETWEEN"})
    void measurementRequiresSameRecordAndUnit(String op) {
        Map<String,Object> m=new HashMap<>(Map.of("concept","OMOP:4152194","operator",op,"value",130,"unit","mmHg"));
        if(op.equals("BETWEEN"))m.put("upperValue",160);
        var f=SearchFilter.compile(Map.of("measurement",m));
        assertThat(f.sql()).contains("e.unit=?","e.value_numeric","EQUAL_TO").doesNotContain("130","mmHg");
        assertThat(f.parameters()).contains("mmHg");assertThat(f.publicTerms()).isNull();
    }
    @Test void validatesMalformedInputsAndLimits() {
        for(var m:List.of(Map.<String,Object>of(),Map.<String,Object>of("role","api_counting"),Map.<String,Object>of("or",List.of()),
            Map.<String,Object>of("sex","Gender"),Map.<String,Object>of("age",Map.of("minYears",80,"maxYears",40)),
            Map.<String,Object>of("measurement",Map.of("concept","HP:1")),Map.<String,Object>of("condition",Map.of("concept","x'; DROP TABLE hm.event")),
            Map.<String,Object>of("condition",Map.of("concept","HP:1","selection","EXCLUDE","status","ABSENT"))))
            assertThatThrownBy(()->SearchFilter.compile(m)).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(()->SearchFilter.compile(Map.of("and",Collections.nCopies(21,condition("HP:1"))))).hasMessageContaining("20");
        Map<String,Object> nested=condition("HP:1");for(int i=0;i<5;i++)nested=Map.of("not",nested);
        final var deep=nested;assertThatThrownBy(()->SearchFilter.compile(deep)).hasMessageContaining("nesting");
    }
    @Test void curatedEnumsAreComparedWithoutChangingStoredValues() {
        var f=SearchFilter.compile(Map.of("sex",List.of("MALE")));assertThat(f.sql()).contains("OMOP:8507");
        assertThat(SearchEnums.expression("race","v")).contains("OMOP:8527");
        assertThat(SearchFilter.focus(List.of("HP:1","HP:1"))).containsExactly("HP:1");
    }
}
