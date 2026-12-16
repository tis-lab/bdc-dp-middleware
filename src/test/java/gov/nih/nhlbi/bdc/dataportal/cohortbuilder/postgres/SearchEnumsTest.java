package gov.nih.nhlbi.bdc.dataportal.cohortbuilder.postgres;

import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SearchEnumsTest {
    @Test
    void aStoredAliasIsMappedToItsEnumNameAndAnythingElseIsLeftAlone() {
        assertThat(SearchEnums.canonical("relationship", "OMOP:45884467")).isEqualTo("ONESELF");
        assertThat(SearchEnums.canonical("relationship", "ONESELF")).isEqualTo("ONESELF");
        assertThat(SearchEnums.canonical("sex", "OMOP:8507")).isEqualTo("MALE");
        assertThat(SearchEnums.canonical("relationship", "OMOP:0")).isEqualTo("OMOP:0");
    }

    @Test
    void everyStoredCodeForAnEnumValueIsListedIncludingTheNameItself() {
        assertThat(SearchEnums.storedValues("relationship", "ONESELF")).containsExactly("OMOP:45884467", "ONESELF");
        // UNKNOWN is the stored alias of two different kinds; each kind lists only its own.
        assertThat(SearchEnums.storedValues("sex", "UNKNOWN")).containsExactly("OMOP:8552", "UNKNOWN");
        assertThat(SearchEnums.storedValues("relationship", "NOT_A_VALUE")).containsExactly("NOT_A_VALUE");
    }

    @Test
    void aStoredCodeListAgreesWithTheSqlExpressionItReplaces() {
        // The expression maps every alias to its name, so a code is ONESELF exactly when it is listed here.
        for (String code : SearchEnums.storedValues("relationship", "ONESELF"))
            assertThat(SearchEnums.canonical("relationship", code)).isEqualTo("ONESELF");
        assertThat(SearchEnums.expression("relationship", "e.relationship")).contains("WHEN 'OMOP:45884467' THEN 'ONESELF'");
    }

    @Test
    void anUnknownKindIsRefused() {
        assertThatThrownBy(() -> SearchEnums.canonical("nope", "x")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SearchEnums.storedValues("nope", "x")).isInstanceOf(IllegalArgumentException.class);
    }
}
