package gov.nih.nhlbi.bdc.dataportal.cohortbuilder.db;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import gov.nih.nhlbi.bdc.dataportal.cohortbuilder.postgres.FakeJdbc;
import static gov.nih.nhlbi.bdc.dataportal.cohortbuilder.postgres.FakeJdbc.row;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The start-up check turns a crossed login, a wrong role or a wrong database into a failed deploy.
 * Every pool must connect as the configured middleware login, switch to its own fixed role, and land
 * in the database it was configured for.
 */
class DbIdentityCheckTest {
    static final String LOGIN = "middleware";

    /** What one connection reports about itself. */
    record Identity(String login, String role, String database) {}

    final PgProperties props = new PgProperties(PgProperties.AuthMode.PASSWORD, "db.example.org", 5432,
            "bdc_dp_hm_index", "bdc_dp_metadata", "disable", null,
            Map.of("public", new PgProperties.Tier(LOGIN, null, null, "secret", 2),
                    "counting", new PgProperties.Tier(LOGIN, null, null, "secret", 2)));

    static JdbcTemplate reporting(Identity identity) {
        var jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject("SELECT session_user", String.class)).thenReturn(identity.login());
        when(jdbc.queryForObject("SELECT current_user", String.class)).thenReturn(identity.role());
        when(jdbc.queryForObject("SELECT current_database()", String.class)).thenReturn(identity.database());
        return jdbc;
    }

    static javax.sql.DataSource metadataReporting(Identity identity) {
        return new FakeJdbc().dataSource((sql, args) -> List.of(row(switch (sql) {
            case "SELECT session_user" -> identity.login();
            case "SELECT current_user" -> identity.role();
            case "SELECT current_database()" -> identity.database();
            default -> throw new IllegalArgumentException(sql);
        })));
    }

    static final Identity PUBLIC_OK = new Identity(LOGIN, "api_public", "bdc_dp_hm_index");
    static final Identity COUNTING_OK = new Identity(LOGIN, "api_counting", "bdc_dp_hm_index");
    static final Identity METADATA_OK = new Identity(LOGIN, "api_public", "bdc_dp_metadata");

    DbIdentityCheck check(Identity publicTier, Identity countingTier, Identity metadata) {
        return new DbIdentityCheck(new TieredJdbc(reporting(publicTier), reporting(countingTier)), props, metadataReporting(metadata));
    }

    @Test
    void passesWhenEveryPoolIsTheExpectedLoginRoleAndDatabase() {
        assertThatCode(() -> check(PUBLIC_OK, COUNTING_OK, METADATA_OK).run(null)).doesNotThrowAnyException();
    }

    @Test
    void failsWhenTheMetadataPoolIsNotTheMiddlewareLogin() {
        var wrong = new Identity("someone_else", "api_public", "bdc_dp_metadata");

        assertThatThrownBy(() -> check(PUBLIC_OK, COUNTING_OK, wrong).run(null))
                .isInstanceOf(IllegalStateException.class).hasMessage("Unexpected metadata database identity");
    }

    @Test
    void failsWhenTheMetadataPoolIsNotThePublicRole() {
        var wrong = new Identity(LOGIN, "api_counting", "bdc_dp_metadata");

        assertThatThrownBy(() -> check(PUBLIC_OK, COUNTING_OK, wrong).run(null))
                .isInstanceOf(IllegalStateException.class).hasMessage("Unexpected metadata database identity");
    }

    @Test
    void failsWhenTheMetadataPoolIsInTheWrongDatabase() {
        var wrong = new Identity(LOGIN, "api_public", "bdc_dp_hm_index");

        assertThatThrownBy(() -> check(PUBLIC_OK, COUNTING_OK, wrong).run(null))
                .isInstanceOf(IllegalStateException.class).hasMessage("Unexpected metadata database identity");
    }

    @Test
    void failsWhenATierSwitchedToTheWrongRoleAndNamesBothRoles() {
        var crossed = new Identity(LOGIN, "api_public", "bdc_dp_hm_index");

        assertThatThrownBy(() -> check(PUBLIC_OK, crossed, METADATA_OK).run(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Tier COUNTING connected as 'api_public', expected 'api_counting'");
    }

    @Test
    void failsWhenATierIsNotTheConfiguredLogin() {
        var wrong = new Identity("rebuild_job", "api_public", "bdc_dp_hm_index");

        assertThatThrownBy(() -> check(wrong, COUNTING_OK, METADATA_OK).run(null))
                .isInstanceOf(IllegalStateException.class).hasMessage("Unexpected database login for PUBLIC");
    }

    @Test
    void failsWhenATierIsInTheWrongDatabase() {
        var wrong = new Identity(LOGIN, "api_counting", "bdc_dp_metadata");

        assertThatThrownBy(() -> check(PUBLIC_OK, wrong, METADATA_OK).run(null))
                .isInstanceOf(IllegalStateException.class).hasMessage("Unexpected database for COUNTING");
    }

    @Test
    void theErrorNamesTheTierAndNeverTheCredentials() {
        var wrong = new Identity("rebuild_job", "api_public", "bdc_dp_hm_index");

        assertThatThrownBy(() -> check(wrong, COUNTING_OK, METADATA_OK).run(null))
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("secret", "rebuild_job"));
    }
}
