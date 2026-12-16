package gov.nih.nhlbi.bdc.dataportal.cohortbuilder.postgres;

import java.util.*;
import com.zaxxer.hikari.HikariDataSource;
import gov.nih.nhlbi.bdc.dataportal.cohortbuilder.db.*;
import org.springframework.mock.env.MockEnvironment;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import static org.assertj.core.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="PG_SEARCH_INTEGRATION",matches="true")
class VisualizationDatabaseIntegrationTest {
    static HikariDataSource pub,count,meta;
    static PostgresSearchService service;
    @BeforeAll static void setup() {
        var t=new PgProperties.Tier("middleware",null,null,"fixture",2);
        var props=new PgProperties(PgProperties.AuthMode.PASSWORD,"127.0.0.1",Integer.parseInt(System.getenv().getOrDefault("PG_TEST_PORT","55439")),
                "bdc_dp_hm_index","bdc_dp_metadata","disable",null,Map.of("public",t,"counting",t));
        var factory=new PgDataSourceFactory(props,new MockEnvironment());
        pub=factory.build(AccessTier.PUBLIC);count=factory.build(AccessTier.COUNTING);meta=factory.metadata();
        service=new PostgresSearchService(pub,count,meta,new SearchSettings("viz-test","visualization-fixture-secret-at-least-32",1000,1000));
    }
    @AfterAll static void close(){pub.close();count.close();meta.close();}
    @SuppressWarnings("unchecked") static List<Map<String,Object>> facet(Map<String,Object> response,String facet){
        return (List<Map<String,Object>>)((Map<String,Object>)response.get("summary")).get(facet);
    }
    @Test void publicCannotRequestAnyVisualizationEvenWithoutFilters() {
        assertThatThrownBy(()->service.search(null,List.of("condition-top-20"),false)).hasMessageContaining("unavailable");
    }
    @Test void topTwentyAndUnitSeparatedQuartilesUseTheSameCohort() {
        var response=service.search(null,List.of("condition-top-20","procedure-top-20","diabetes-labs"),true);
        assertThat(facet(response,"conditions")).hasSize(20);
        assertThat(facet(response,"conditions").getFirst().get("condition_concept")).isEqualTo("TEST:C01");
        assertThat(facet(response,"procedures")).hasSize(1);
        // Every reading counts, whatever its timing: untimed repeats and equal-age readings included.
        assertThat(facet(response,"measurements")).extracting(m->m.get("bin_unit"))
                .containsExactlyInAnyOrder("mm[Hg]","kPa","%","mL/min","mg/L");
        var bp=facet(response,"measurements").stream().filter(n->n.get("bin_unit").equals("mm[Hg]")).findFirst().orElseThrow();
        // 160 participants, each with a reading in 1..160 and one in 1001..1160: 320 readings, quartile cuts
        // 80.75, 580.5 and 1080.25 taken over all of them. Each participant has a reading in two different
        // bins, so every bin holds 80 participants and the four bins together count each participant twice.
        assertThat(((Number)bp.get("participant_count")).intValue()).isBetween(157,163);
        @SuppressWarnings("unchecked") var bins=(List<Map<String,Object>>)bp.get("values");
        assertThat(bins).hasSize(4);
        assertThat(bins.getFirst()).doesNotContainKey("bin_low");
        assertThat(bins.getLast()).doesNotContainKey("bin_high");
        assertThat(bins.stream().map(b->b.get("bin_high")).filter(Objects::nonNull).map(Object::toString).toList())
                .containsExactly("80.75","580.5","1080.25");
        assertThat(bins).allSatisfy(b->assertThat(((Number)b.get("participant_count")).intValue()).isBetween(77,83));
        assertThat(bins.stream().mapToInt(b->((Number)b.get("participant_count")).intValue()).sum()).isGreaterThan(300);
        // Readings of one value (HbA1c 7 for everyone) have no interior cut: one open bin.
        var a1c=facet(response,"measurements").stream().filter(n->n.get("bin_unit").equals("%")).findFirst().orElseThrow();
        @SuppressWarnings("unchecked") var a1cBins=(List<Map<String,Object>>)a1c.get("values");
        assertThat(a1cBins).hasSize(1);
        assertThat(a1cBins.getFirst()).doesNotContainKeys("bin_low","bin_high");
        assertThat(response.toString()).contains("consent_group=group:A","consent_group=group:B").doesNotContain("record_count","ordinal=","TEST:family","TEST:absent");
        assertThat(((List<?>)response.get("studies"))).hasSize(2);
        var only=service.search(null,List.of("diabetes-labs"),true);
        assertThat(facet(only,"measurements")).isEqualTo(facet(response,"measurements"));
        assertThat((Map<?,?>)only.get("summary")).hasSize(1);
    }
    @Test void actualFilterControlsAllChartsAndEmptyCohortsDoNotInventData() {
        var empty=service.search(Map.of("condition",Map.of("concept","TEST:missing")),List.of("diabetes-labs"),true);
        assertThat(empty.get("count_status")).isEqualTo("BELOW_MIN_COUNT");
        assertThat(empty).doesNotContainKey("participant_count");
        assertThat((Map<?,?>)empty.get("summary")).isEmpty();
        var subset=service.search(Map.of("condition",Map.of("concept","TEST:subset")),List.of("diabetes-labs"),true);
        var bp=facet(subset,"measurements").stream().filter(n->n.get("bin_unit").equals("mm[Hg]")).findFirst().orElseThrow();
        @SuppressWarnings("unchecked") var bins=(List<Map<String,Object>>)bp.get("values");
        // Participants 1..80 hold readings 1..80 and 1001..1080: cuts 40.75, 540.5 and 1040.25, 40 per bin.
        assertThat(bins).hasSize(4);
        assertThat(bins.getFirst().get("bin_high").toString()).isEqualTo("40.75");
        assertThat(bins).allSatisfy(b->assertThat(((Number)b.get("participant_count")).intValue()).isBetween(37,43));
        var all=service.search(Map.of("condition",Map.of("concept","TEST:C01")),List.of("condition-top-20"),true);
        assertThat(facet(all,"conditions")).hasSize(20);
    }
}
