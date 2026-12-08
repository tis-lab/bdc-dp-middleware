package gov.nih.nhlbi.bdc.dataportal.cohortbuilder.db;

import javax.sql.DataSource;

import com.zaxxer.hikari.HikariDataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * One pool, one JdbcTemplate and one transaction manager per access tier.
 *
 * <p>The PUBLIC (least privileged) beans are {@code @Primary}: anything that injects a plain
 * DataSource, JdbcTemplate or PlatformTransactionManager, and a bare {@code @Transactional},
 * gets the public tier. Other tiers must be named explicitly:
 * <pre>
 *   &#64;Transactional("countingTx") // transaction on the counting pool
 *   &#64;Transactional               // public pool (default)
 * </pre>
 * A transaction manager only covers its own pool. Executing through countingJdbc inside a
 * {@code @Transactional} (public) method is NOT transactional on the counting pool.
 *
 * <p>Defining these transaction managers makes Spring Boot's auto-configured one back off,
 * so there is exactly one per tier and no other.
 */
@Configuration(proxyBeanMethods = false)
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(prefix="app.pg", name="enabled", havingValue="true")
@EnableConfigurationProperties(PgProperties.class)
public class DataSourceConfig {

    // ---- pools ----------------------------------------------------------------------------

    @Bean
    @Primary
    public HikariDataSource publicDataSource(PgDataSourceFactory factory) {
        return factory.build(AccessTier.PUBLIC);
    }

    @Bean
    public HikariDataSource countingDataSource(PgDataSourceFactory factory) {
        return factory.build(AccessTier.COUNTING);
    }

    @Bean public HikariDataSource metadataPublicDataSource(PgDataSourceFactory factory) { return factory.metadata(); }

    // ---- JdbcTemplates --------------------------------------------------------------------

    @Bean
    @Primary
    public JdbcTemplate publicJdbc(@Qualifier("publicDataSource") DataSource ds) {
        return new JdbcTemplate(ds);
    }

    @Bean
    public JdbcTemplate countingJdbc(@Qualifier("countingDataSource") DataSource ds) {
        return new JdbcTemplate(ds);
    }

    // ---- transaction managers -------------------------------------------------------------

    @Bean
    @Primary
    public PlatformTransactionManager publicTx(@Qualifier("publicDataSource") DataSource ds) {
        return new JdbcTransactionManager(ds);
    }

    @Bean
    public PlatformTransactionManager countingTx(@Qualifier("countingDataSource") DataSource ds) {
        return new JdbcTransactionManager(ds);
    }

}
