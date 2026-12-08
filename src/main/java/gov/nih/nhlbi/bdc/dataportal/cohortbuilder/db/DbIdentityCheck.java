package gov.nih.nhlbi.bdc.dataportal.cohortbuilder.db;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Connects every pool at startup and confirms it is logged in as the expected role. Turns a crossed
 * client ID, a wrong password, or an unreachable server into a failed deploy instead of a runtime surprise.
 */
@Component
@ConditionalOnProperty(prefix = "app.pg", name = "enabled", havingValue = "true")
public class DbIdentityCheck implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DbIdentityCheck.class);

    private final TieredJdbc jdbc;
    private final PgProperties props;
    private final javax.sql.DataSource metadata;

    public DbIdentityCheck(TieredJdbc jdbc, PgProperties props, @org.springframework.beans.factory.annotation.Qualifier("metadataPublicDataSource") javax.sql.DataSource metadata) {
        this.jdbc = jdbc;
        this.props = props;
        this.metadata = metadata;
    }

    @Override
    public void run(ApplicationArguments args) {
        var meta=new org.springframework.jdbc.core.JdbcTemplate(metadata);
        if (!props.tier(AccessTier.PUBLIC).username().equals(meta.queryForObject("SELECT session_user",String.class)) || !"api_public".equals(meta.queryForObject("SELECT current_user",String.class)) || !props.metadataDatabase().equals(meta.queryForObject("SELECT current_database()",String.class)))
            throw new IllegalStateException("Unexpected metadata database identity");
        for (AccessTier tier : AccessTier.values()) {
            String expected = tier.role();
            String actual = jdbc.forTier(tier).queryForObject("SELECT current_user", String.class);
            if (!expected.equals(actual)) {
                throw new IllegalStateException(
                        "Tier " + tier + " connected as '" + actual + "', expected '" + expected + "'");
            }
            String login = jdbc.forTier(tier).queryForObject("SELECT session_user", String.class);
            if (!props.tier(tier).username().equals(login)) throw new IllegalStateException("Unexpected database login for " + tier);
            String database = jdbc.forTier(tier).queryForObject("SELECT current_database()", String.class);
            if (!props.database().equals(database)) throw new IllegalStateException("Unexpected database for " + tier);
            log.info("Postgres tier {} verified as {} (auth mode {})", tier, actual, props.authMode());
        }
    }
}
