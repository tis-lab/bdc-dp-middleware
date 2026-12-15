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
    @Test void overlapUsesSymmetricDifferenceRatherThanEitherOneSidedDifference() {
        BitSet a=set(41);                         // participants 1..40
        BitSet b=set(36);b.set(41,56);            // 1..35 and 41..55
        // a-b has 5, b-a has 15: symmetric difference is 20, not below 10.
        var disclosure=new DemoDisclosure("release","a-test-key-long-enough-for-the-demo");
        var result=disclosure.release(List.of(a,b));
        assertThat(result.get(a).get("count_status")).isEqualTo("REPORTED");
        assertThat(result.get(b).get("count_status")).isEqualTo("REPORTED");
        assertThat(result).isEqualTo(disclosure.release(List.of(b,a)));
        assertThat(a.cardinality()).isEqualTo(40);
        assertThat(b.cardinality()).isEqualTo(50);
    }
    @Test void symmetricDifferenceBoundaryAndIdenticalSetsFollowThePolicy() {
        BitSet a=set(41);
        BitSet boundary=set(36);boundary.set(41,46); // 5 removed + 5 added = 10
        BitSet close=set(38);close.set(41,43);      // 3 removed + 2 added = 5
        var disclosure=new DemoDisclosure("release","a-test-key-long-enough-for-the-demo");
        var allowed=disclosure.release(List.of(a,boundary));
        assertThat(allowed.values()).isNotEmpty().allSatisfy(v -> assertThat(v.get("count_status")).isEqualTo("REPORTED"));
        var blocked=disclosure.release(List.of(a,close));
        assertThat(blocked.get(a).get("count_status")).isEqualTo("REPORTED");
        assertThat(blocked.get(close).get("count_status")).isEqualTo("WITHHELD");
        assertThat(blocked.get(close)).doesNotContainKey("participant_count");
        assertThat(disclosure.release(List.of(a,(BitSet)a.clone()))).hasSize(1);
    }
    static BitSet range(int from,int to){BitSet s=new BitSet();s.set(from,to);return s;}
    private static final String KEY="a-test-key-long-enough-for-the-demo";
    @Test void remainderSuppressionWithholdsSmallestShownPartUntilTheRemainderIsSafe() {
        BitSet parent=range(1,61),a=range(1,29),c=range(29,53),b=range(53,57);   // 60 = 28 + 24 + 4 hidden + 4 not recorded
        var group=new DemoDisclosure.Group(parent,List.of(a,c,b));
        var result=new DemoDisclosure("release",KEY).release(List.of(parent,a,c,b),List.of(group));
        assertThat(result.get(b).get("count_status")).isEqualTo("BELOW_MIN_COUNT");
        assertThat(result.get(c).get("count_status")).isEqualTo("WITHHELD");      // smallest shown part goes first
        assertThat(result.get(c)).doesNotContainKey("participant_count");
        assertThat(result.get(a).get("count_status")).isEqualTo("REPORTED");
        assertThat(result.get(parent).get("count_status")).isEqualTo("REPORTED");
        // What a reader can still derive about hidden people (everything outside A) is 32, never 1..9.
        BitSet derivable=(BitSet)parent.clone();derivable.andNot(a);
        assertThat(derivable.cardinality()).isGreaterThanOrEqualTo(10);
    }
    @Test void remainderSuppressionLeavesSafeGroupsAndIsOrderIndependent() {
        BitSet parent=range(1,51),a=range(1,26),c=range(26,51);                  // parts cover the parent exactly
        var group=new DemoDisclosure.Group(parent,List.of(a,c));
        var disclosure=new DemoDisclosure("release",KEY);
        var result=disclosure.release(List.of(parent,a,c),List.of(group));
        assertThat(result.values()).isNotEmpty().allSatisfy(v->assertThat(v.get("count_status")).isEqualTo("REPORTED"));
        BitSet safe=range(1,31),d=range(1,21),e=range(21,31);                    // remainder 0 again
        assertThat(disclosure.release(List.of(safe,d,e),List.of(new DemoDisclosure.Group(safe,List.of(d,e))))).hasSize(3);
        BitSet p2=range(1,61),x=range(1,29),y=range(29,53),z=range(53,57);
        var one=disclosure.release(List.of(p2,x,y,z),List.of(new DemoDisclosure.Group(p2,List.of(x,y,z))));
        var two=disclosure.release(List.of(z,y,x,p2),List.of(new DemoDisclosure.Group(p2,List.of(z,y,x))));
        assertThat(one).isEqualTo(two);
    }
    @Test void cohortGroupProtectsTheImpliedNotRecordedPart() {
        // 70 in the cohort, 64 with a recorded value: 6 not recorded. Values 40 + 24 cover all recorded people.
        BitSet all=range(1,71),recorded=range(1,65),m=range(1,41),f=range(41,65);
        var groups=List.of(new DemoDisclosure.Group(all,List.of(recorded)),new DemoDisclosure.Group(recorded,List.of(m,f)),
                new DemoDisclosure.Group(all,List.of(m,f)));
        var result=new DemoDisclosure("release",KEY).release(List.of(all,recorded,m,f),groups);
        assertThat(result.get(all).get("count_status")).isEqualTo("REPORTED");
        // all minus recorded = 6 would reveal the unrecorded people, so the recorded total and the values go.
        assertThat(result.get(recorded).get("count_status")).isEqualTo("WITHHELD");
        assertThat(result.get(f).get("count_status")).isEqualTo("WITHHELD");
        BitSet shownUnion=new BitSet();
        for(BitSet part:List.of(recorded,m,f))if("REPORTED".equals(result.get(part).get("count_status")))shownUnion.or(part);
        BitSet derivable=(BitSet)all.clone();derivable.andNot(shownUnion);
        assertThat(derivable.cardinality()).isGreaterThanOrEqualTo(10);
    }
    @Test void groupsWithAnUnreportedParentAreIgnored() {
        BitSet parent=range(1,6),part=range(1,4);
        var result=new DemoDisclosure("release",KEY).release(List.of(parent,part),List.of(new DemoDisclosure.Group(parent,List.of(part))));
        assertThat(result.get(parent).get("count_status")).isEqualTo("BELOW_MIN_COUNT");
        assertThat(result.get(part).get("count_status")).isEqualTo("BELOW_MIN_COUNT");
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
