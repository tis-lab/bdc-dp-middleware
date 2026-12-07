package gov.nih.nhlbi.bdc.dataportal.cohortbuilder.db;

import java.nio.file.Files;
import java.nio.file.Path;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * Builds one connection pool per access tier. PG_AUTH_MODE decides how every pool authenticates:
 * <ul>
 *   <li>MANAGED_IDENTITY: Azure workload identity; the Entra token is the password.</li>
 *   <li>SERVICE_PRINCIPAL: Azure app registration client ID + client secret; the Entra token is the password.</li>
 *   <li>PASSWORD: per-tier Postgres username and password.</li>
 * </ul>
 * Each mode requires its own credentials and rejects the others, so a deployment cannot be
 * half-configured for two modes. Misconfiguration fails at startup with a message naming the value.
 */
@Component
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(prefix="app.pg", name="enabled", havingValue="true")
public class PgDataSourceFactory {

    private static final Logger log = LoggerFactory.getLogger(PgDataSourceFactory.class);

    static final String ENTRA_PLUGIN =
            "com.azure.identity.extensions.jdbc.postgresql.AzurePostgresqlAuthenticationPlugin";

    // Read by the Entra plugin from the JDBC connection properties. Passed as driver properties,
    // not URL parameters, so the client secret never appears in the JDBC URL.
    static final String PROP_CLIENT_ID = "azure.clientId";
    static final String PROP_CLIENT_SECRET = "azure.clientSecret";
    static final String PROP_TENANT_ID = "azure.tenantId";

    private final PgProperties props;
    private final String tenantId;

    public PgDataSourceFactory(PgProperties props, Environment env) {
        this.props = props;
        if (props.authMode() == null) {
            throw new IllegalStateException(
                    "PG_AUTH_MODE must be set to managed-identity, service-principal or password");
        }
        for (AccessTier tier : AccessTier.values()) {
            if (props.tier(tier) == null) {
                throw new IllegalStateException("Missing configuration block app.pg.tiers." + tier.key());
            }
        }
        this.tenantId = switch (props.authMode()) {
            case MANAGED_IDENTITY -> {
                String tenant = requireEnv(env, "AZURE_TENANT_ID");
                String tokenFile = requireEnv(env, "AZURE_FEDERATED_TOKEN_FILE");
                if (!Files.isReadable(Path.of(tokenFile))) {
                    throw new IllegalStateException("AZURE_FEDERATED_TOKEN_FILE " + tokenFile
                            + " is not readable; is the projected service account token mounted?");
                }
                yield tenant;
            }
            case SERVICE_PRINCIPAL -> requireEnv(env, "AZURE_TENANT_ID");
            case PASSWORD -> null;
        };
        log.info("Postgres auth mode: {}", props.authMode());
    }

    public HikariDataSource build(AccessTier tier) {
        return build(tier, props.database(), "pg-"+tier.key());
    }

    public HikariDataSource metadata() { return build(AccessTier.PUBLIC, props.metadataDatabase(), "pg-metadata-public"); }

    private HikariDataSource build(AccessTier tier, String database, String name) {
        PgProperties.Tier t = props.tier(tier);

        if (props.port()<1 || props.port()>65535) throw new IllegalStateException("PG_PORT must be 1..65535");
        if (!required(props.host(), "PG_HOST").matches("[A-Za-z0-9.:-]+")) throw new IllegalStateException("Invalid PG_HOST");
        if (!required(database, "PG_DATABASE").matches("[A-Za-z0-9_-]+")) throw new IllegalStateException("Invalid PG_DATABASE");
        if (!java.util.Set.of("disable","require","verify-ca","verify-full").contains(props.sslMode())) throw new IllegalStateException("Invalid PG_SSL_MODE");
        if (props.authMode()!=PgProperties.AuthMode.PASSWORD && !"verify-full".equals(props.sslMode())) throw new IllegalStateException("Entra authentication requires verify-full TLS");
        StringBuilder url = new StringBuilder("jdbc:postgresql://%s:%d/%s?sslmode=%s".formatted(
                required(props.host(), "PG_HOST"),
                props.port(),
                required(database, "PG_DATABASE"),
                required(props.sslMode(), "PG_SSL_MODE")));
        if (StringUtils.hasText(props.sslRootCert())) {
            url.append("&sslrootcert=").append(java.net.URLEncoder.encode(props.sslRootCert(), java.nio.charset.StandardCharsets.UTF_8));
        }

        HikariConfig cfg = new HikariConfig();
        cfg.setPoolName(name);
        cfg.setUsername(required(t.username(), name + " username"));
        int size=t.maxPoolSize()!=null ? t.maxPoolSize() : 5;
        if(size<1 || size>50) throw new IllegalStateException("Pool size must be 1..50");
        if (java.util.Set.of("api_public","api_counting","api_search","bdc_dp_owner","deploy_migrations","rebuild_job").contains(t.username()))
            throw new IllegalStateException("Configure the middleware login, not an API, owner or loading role");
        cfg.setMaximumPoolSize(size);
        cfg.setMinimumIdle(0);
        cfg.setConnectionTimeout(10000);
        cfg.setValidationTimeout(5000);
        cfg.setReadOnly(true);
        cfg.setConnectionInitSql("SET ROLE " + tier.role() + "; SET statement_timeout = '" + tier.timeoutSeconds() + "s'");
        cfg.addDataSourceProperty("connectTimeout", "5");
        cfg.addDataSourceProperty("socketTimeout", "35");
        // Do not connect while building the bean. DbIdentityCheck connects every pool at startup and
        // fails with a clearer message; tests can then run without a database.
        cfg.setInitializationFailTimeout(-1);

        switch (props.authMode()) {
            case MANAGED_IDENTITY -> {
                forbidden(t.password(), name + " password");
                forbidden(t.clientSecret(), name + " client-secret");
                url.append("&authenticationPluginClassName=").append(ENTRA_PLUGIN);
                cfg.addDataSourceProperty(PROP_CLIENT_ID, required(t.clientId(), name + " client-id"));
            }
            case SERVICE_PRINCIPAL -> {
                forbidden(t.password(), name + " password");
                url.append("&authenticationPluginClassName=").append(ENTRA_PLUGIN);
                cfg.addDataSourceProperty(PROP_CLIENT_ID, required(t.clientId(), name + " client-id"));
                cfg.addDataSourceProperty(PROP_CLIENT_SECRET, required(t.clientSecret(), name + " client-secret"));
                cfg.addDataSourceProperty(PROP_TENANT_ID, tenantId);
            }
            case PASSWORD -> {
                forbidden(t.clientSecret(), name + " client-secret");
                forbidden(t.clientId(), name + " client-id");
                cfg.setPassword(required(t.password(), name + " password"));
            }
        }

        cfg.setJdbcUrl(url.toString());
        return new HikariDataSource(cfg);
    }

    private String required(String value, String what) {
        if (!StringUtils.hasText(value)) {
            throw new IllegalStateException(what + " is required when PG_AUTH_MODE=" + modeName());
        }
        return value;
    }

    private void forbidden(String value, String what) {
        if (StringUtils.hasText(value)) {
            throw new IllegalStateException(what + " must not be set when PG_AUTH_MODE=" + modeName());
        }
    }

    private String modeName() {
        return props.authMode().name().toLowerCase(java.util.Locale.ROOT).replace('_', '-');
    }

    private String requireEnv(Environment env, String name) {
        String value = env.getProperty(name);
        if (!StringUtils.hasText(value)) {
            throw new IllegalStateException(name + " is required when PG_AUTH_MODE=" + modeName());
        }
        return value;
    }
}
