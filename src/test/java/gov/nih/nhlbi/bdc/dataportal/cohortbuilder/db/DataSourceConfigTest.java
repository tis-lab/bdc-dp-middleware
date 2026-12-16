package gov.nih.nhlbi.bdc.dataportal.cohortbuilder.db;

import javax.sql.DataSource;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.jdbc.support.JdbcTransactionManager;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The wiring around the pools: with the search off nothing database-related exists, and with it on each
 * access tier gets its own pool, template and transaction manager, the public tier being the default.
 * Pools do not connect while they are built, so this runs without a database.
 */
class DataSourceConfigTest {
    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner()
                .withUserConfiguration(DataSourceConfig.class)
                .withBean(PgDataSourceFactory.class)
                .withPropertyValues(
                        "app.pg.auth-mode=password", "app.pg.host=db.example.org", "app.pg.port=5432",
                        "app.pg.database=bdc_dp_hm_index", "app.pg.metadata-database=bdc_dp_metadata", "app.pg.ssl-mode=disable",
                        "app.pg.tiers.public.username=middleware", "app.pg.tiers.public.password=secret", "app.pg.tiers.public.max-pool-size=2",
                        "app.pg.tiers.counting.username=middleware", "app.pg.tiers.counting.password=secret", "app.pg.tiers.counting.max-pool-size=3");
    }

    @Test
    void withTheSearchOffNoDatabaseBeanIsCreated() {
        runner().run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(DataSource.class).doesNotHaveBean(JdbcTemplate.class)
                    .doesNotHaveBean(PlatformTransactionManager.class);
        });
    }

    @Test
    void eachTierGetsItsOwnPoolRoleAndSizeAndThePublicTierIsTheDefault() {
        runner().withPropertyValues("app.pg.enabled=true").run(context -> {
            assertThat(context).hasNotFailed();
            var publicPool = context.getBean("publicDataSource", HikariDataSource.class);
            var countingPool = context.getBean("countingDataSource", HikariDataSource.class);
            var metadataPool = context.getBean("metadataPublicDataSource", HikariDataSource.class);

            assertThat(publicPool.getConnectionInitSql()).contains("SET ROLE api_public");
            assertThat(countingPool.getConnectionInitSql()).contains("SET ROLE api_counting");
            assertThat(publicPool.getMaximumPoolSize()).isEqualTo(2);
            assertThat(countingPool.getMaximumPoolSize()).isEqualTo(3);
            // The catalog is read as the public role, from the metadata database.
            assertThat(metadataPool.getConnectionInitSql()).contains("SET ROLE api_public");
            assertThat(metadataPool.getJdbcUrl()).contains("/bdc_dp_metadata?");
            assertThat(publicPool.getJdbcUrl()).contains("/bdc_dp_hm_index?");

            // Anything that asks for a plain DataSource, template or transaction manager gets the public tier.
            assertThat(context.getBean(DataSource.class)).isSameAs(publicPool);
            assertThat(context.getBean(JdbcTemplate.class).getDataSource()).isSameAs(publicPool);
            assertThat(context.getBean(PlatformTransactionManager.class)).isSameAs(context.getBean("publicTx"));
        });
    }

    @Test
    void theCountingTierIsReachedOnlyByName() {
        runner().withPropertyValues("app.pg.enabled=true").run(context -> {
            var counting = context.getBean("countingJdbc", JdbcTemplate.class);
            var tx = context.getBean("countingTx", JdbcTransactionManager.class);

            assertThat(counting.getDataSource()).isSameAs(context.getBean("countingDataSource"));
            assertThat(tx.getDataSource()).isSameAs(context.getBean("countingDataSource"));
            assertThat(context.getBean("publicTx", JdbcTransactionManager.class).getDataSource())
                    .isSameAs(context.getBean("publicDataSource"));
            assertThat(counting).isNotSameAs(context.getBean("publicJdbc"));
        });
    }

    @Test
    void aMissingPasswordStopsTheApplicationFromStartingWithAMessageNamingIt() {
        new ApplicationContextRunner()
                .withUserConfiguration(DataSourceConfig.class)
                .withBean(PgDataSourceFactory.class)
                .withPropertyValues("app.pg.enabled=true", "app.pg.auth-mode=password", "app.pg.host=db.example.org",
                        "app.pg.port=5432", "app.pg.database=bdc_dp_hm_index", "app.pg.metadata-database=bdc_dp_metadata",
                        "app.pg.ssl-mode=disable",
                        "app.pg.tiers.public.username=middleware", "app.pg.tiers.counting.username=middleware")
                .run(context -> assertThat(context).hasFailed().getFailure()
                        .hasStackTraceContaining("pg-public password is required when PG_AUTH_MODE=password"));
    }
}
