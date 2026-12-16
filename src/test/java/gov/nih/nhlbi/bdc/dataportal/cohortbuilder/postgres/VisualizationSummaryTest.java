package gov.nih.nhlbi.bdc.dataportal.cohortbuilder.postgres;

import java.math.BigDecimal;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class VisualizationSummaryTest {
    @Test void percentilesInterpolateWithoutSplittingTiesOrPublishingExtrema() {
        assertThat(VisualizationSummary.cuts(List.of(new BigDecimal("1"),new BigDecimal("2"),new BigDecimal("3"),new BigDecimal("4"))))
                .containsExactly(new BigDecimal("1.75"),new BigDecimal("2.5"),new BigDecimal("3.25"));
        assertThat(VisualizationSummary.cuts(Collections.nCopies(40,new BigDecimal("7")))).isEmpty();
        assertThat(VisualizationSummary.cuts(List.of())).isEmpty();
        assertThat(VisualizationSummary.cuts(List.of(BigDecimal.ONE,BigDecimal.ONE,BigDecimal.ONE,BigDecimal.TEN))).containsExactly(new BigDecimal("3.25"));
    }
    @Test void selectorsCannotBeMixedWithConceptsAndDoNotIntroduceAStageInput() {
        assertThat(VisualizationSummary.selectors(List.of("condition-top-20","diabetes-labs"))).hasSize(2);
        assertThat(VisualizationSummary.selectors(List.of("HP:0000822"))).isEmpty();
        assertThatThrownBy(()->VisualizationSummary.selectors(List.of("condition-top-20","HP:0000822"))).hasMessageContaining("do not mix");
        assertThatThrownBy(()->SearchFilter.compile(Map.of("stage",5),"r1")).hasMessageContaining("Unsupported");
        assertThatThrownBy(()->SearchProfileContract.current().selectStage(false,5)).hasMessageContaining("unavailable");
        assertThat(SearchProfileContract.current().selectStage(true,5).profile()).isEqualTo("BreakdownSummaryResponse");
    }
    @Test void breakdownAllowsOnlyObfuscatedParticipantContributions() {
        var contract=SearchProfileContract.current();var selection=contract.selectStage(true,5);
        Map<String,Object> response=new LinkedHashMap<>(Map.of("release","fixture","min_count",10,"count_mode","OBFUSCATED","count_status","REPORTED","participant_count",40,
                "studies",List.of(Map.of("research_study","study:one","consent_group","group:A","count_mode","OBFUSCATED","count_status","BELOW_MIN_COUNT")),"summary",Map.of()));
        contract.validate(response,selection);
        response.put("record_count",400);
        assertThatThrownBy(()->contract.validate(response,selection)).hasMessageContaining("Summary Profile");
        response.remove("record_count");response.put("count_mode","EXACT");
        assertThatThrownBy(()->contract.validate(response,selection)).hasMessageContaining("Summary Profile");
    }
}
