package gov.nih.nhlbi.bdc.dataportal.cohortbuilder.postgres;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import gov.nih.nhlbi.bdc.dataportal.cohortbuilder.shared.ApiException;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** What the search refuses to run with: a bad release name, a weak noise key, or unbounded limits. */
class SearchSettingsTest {
    static final String KEY = "k".repeat(32);

    @ParameterizedTest
    @ValueSource(strings = {"2026-12-11-SYNTH-V2", "2026.10", "a", "A_B", "r1.2-3", "x234567890123456789012345678901"})
    void acceptsReleaseNamesMadeOfLettersDigitsDotsDashesAndUnderscores(String release) {
        assertThatCode(() -> new SearchSettings(release, KEY, 10, 10).validateEnabledSearch()).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "-starts-with-dash", ".starts-with-dot", "has space", "semi;colon", "quote'", "x2345678901234567890123456789012"})
    void rejectsReleaseNamesThatCouldNotBeASafeIdentifier(String release) {
        assertThatThrownBy(() -> new SearchSettings(release, KEY, 10, 10).validateEnabledSearch())
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("PG_RELEASE");
    }

    @Test
    void aMissingReleaseOrKeyIsRefusedToo() {
        assertThatThrownBy(() -> new SearchSettings(null, KEY, 10, 10).validateEnabledSearch())
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SearchSettings("r1", null, 10, 10).validateEnabledSearch())
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("PG_SYNTHETIC_NOISE_KEY");
    }

    @Test
    void theNoiseKeyNeedsAtLeast32Characters() {
        assertThatThrownBy(() -> new SearchSettings("r1", "k".repeat(31), 10, 10).validateEnabledSearch())
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("at least 32 characters");
        assertThatCode(() -> new SearchSettings("r1", "k".repeat(32), 10, 10).validateEnabledSearch()).doesNotThrowAnyException();
    }

    @ParameterizedTest(name = "participants {0}, cells {1}")
    @CsvSource({"0,10", "1000001,10", "-5,10", "10,0", "10,5001", "10,-1"})
    void unboundedOrNonsensicalLimitsAreRefused(int participants, int cells) {
        assertThatThrownBy(() -> new SearchSettings("r1", KEY, participants, cells))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("Invalid synthetic search bounds");
    }

    @ParameterizedTest(name = "participants {0}, cells {1}")
    @CsvSource({"1,1", "1000000,5000", "100000,1000"})
    void theLimitsAreInclusiveAtTheirBounds(int participants, int cells) {
        var settings = new SearchSettings("r1", KEY, participants, cells);

        assertThat(settings.maxParticipants()).isEqualTo(participants);
        assertThat(settings.maxCells()).isEqualTo(cells);
    }

    @Test
    void stigmatizingTermsAreTrimmedDeduplicatedAndStripOfBlanks() {
        var terms = Arrays.asList(" MONDO:0005015 ", "MONDO:0005015", "", "  ", null, "HP:0000822");

        assertThat(new SearchSettings("r1", KEY, 10, 10, terms).stigmatizingTerms())
                .containsExactly("MONDO:0005015", "HP:0000822");
    }

    @Test
    void noStigmatizingTermsMeansNoneEvenWhenNullIsSupplied() {
        assertThat(new SearchSettings("r1", KEY, 10, 10, null).stigmatizingTerms()).isEmpty();
        assertThat(new SearchSettings("r1", KEY, 10, 10).stigmatizingTerms()).isEmpty();
    }

    @Test
    void aStigmatizingTermThatIsNotAConceptIdentifierIsRefusedAtStartUp() {
        assertThatThrownBy(() -> new SearchSettings("r1", KEY, 10, 10, List.of("not a curie")))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo(ApiException.Code.BAD_USER_INPUT));
    }

    @Test
    void theDescriptionNeverShowsTheNoiseKey() {
        var description = new SearchSettings("r1", "a-secret-noise-key-of-32-characters!", 10, 10).toString();

        assertThat(description).contains("release=r1").doesNotContain("a-secret-noise-key");
    }
}
