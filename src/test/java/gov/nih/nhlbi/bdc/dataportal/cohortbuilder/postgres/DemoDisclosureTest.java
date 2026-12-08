package gov.nih.nhlbi.bdc.dataportal.cohortbuilder.postgres;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
class DemoDisclosureTest {
    static BitSet set(int to){BitSet s=new BitSet();s.set(1,to);return s;}
    @Test void neverReportsSmallCellsAndWithholdsSmallDifferences() {
        var all=set(41);var near=set(40);var small=set(5);var half=set(21);
        var policy=new DemoDisclosure("release","a-test-key-long-enough-for-the-demo");
        var result=policy.release(List.of(all,near,small,half));
        assertThat(result.get(all).get("count_status")).isEqualTo("REPORTED");
        assertThat(result.get(near).get("count_status")).isEqualTo("WITHHELD");
        assertThat(result.get(small)).doesNotContainKey("participant_count");
        assertThat(result.get(half).get("count_status")).isEqualTo("REPORTED");
        assertThat(result).isEqualTo(policy.release(List.of(half,small,near,all,half)));
        int n=(Integer)result.get(all).get("participant_count");assertThat(n).isBetween(37,43);
    }
    @Test void noisyCountsNeverFallBelowMinimum() {
        for(int i=0;i<100;i++) {
            var result=new DemoDisclosure("release-"+i,"a-test-key-long-enough-for-the-demo").release(List.of(set(11)));
            assertThat((Integer)result.get(set(11)).get("participant_count")).isBetween(10,13);
        }
    }
    @Test void configurationValidatesSearchSettingsAndMasksKey() {
        assertThatThrownBy(()->new SearchSettings("2026.10","short",100,100).validateEnabledSearch()).hasMessageContaining("noise key");
        assertThatThrownBy(()->new SearchSettings("","",100,100).validateEnabledSearch()).hasMessageContaining("release");
        assertThatThrownBy(()->new SearchSettings("demo","key",0,100)).hasMessageContaining("bounds");
        assertThat(new SearchSettings("2026.10","12345678901234567890123456789012",100,100).toString()).doesNotContain("1234567890");
    }
}
