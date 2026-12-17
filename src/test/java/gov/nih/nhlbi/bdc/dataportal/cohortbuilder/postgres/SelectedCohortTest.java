package gov.nih.nhlbi.bdc.dataportal.cohortbuilder.postgres;

import java.util.BitSet;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class SelectedCohortTest {
    @Test void bindsAnExactSnapshotOfMembershipIncludingZeroAndSparseOrdinals() {
        var members = new BitSet();members.set(0);members.set(3);members.set(10000);
        var parameters = SelectedCohort.parameters("synthetic-release",members);
        members.clear();
        assertThat(parameters.getFirst()).isEqualTo("synthetic-release");
        assertThat((int[])parameters.get(1)).containsExactly(0,3,10000);
        assertThat(SelectedCohort.SQL).doesNotContain("synthetic-release");
    }
    @Test void emptyCohortStaysEmptyRatherThanFallingBackToAllParticipants() {
        assertThat((int[])SelectedCohort.parameters("release",new BitSet()).get(1)).isEmpty();
    }
}
