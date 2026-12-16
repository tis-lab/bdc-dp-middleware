package gov.nih.nhlbi.bdc.dataportal.cohortbuilder.db;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.env.MockEnvironment;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Configuration mistakes must fail at start-up with a message that names the setting, and must never
 * leave a half-configured pool behind. Messages are asserted because operators act on them.
 */
class PgDataSourceFactoryConfigurationTest {
    static PgProperties.Tier tier(String username, String clientId, String clientSecret, String password, Integer size) {
        return new PgProperties.Tier(username, clientId, clientSecret, password, size);
    }

    static PgProperties password(String host, int port, String database, String ssl, String rootCert, PgProperties.Tier t) {
        return new PgProperties(PgProperties.AuthMode.PASSWORD, host, port, database, "bdc_dp_metadata", ssl, rootCert,
                Map.of("public", t, "counting", t));
    }

    static final PgProperties.Tier GOOD = tier("middleware", null, null, "secret", 2);

    static void failsToStart(PgProperties props, MockEnvironment env, String message) {
        assertThatThrownBy(() -> new PgDataSourceFactory(props, env).build(AccessTier.PUBLIC))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining(message);
    }

    // ---- what must be present ---------------------------------------------------------------------

    @Test
    void anUnsetAuthModeIsRefusedWithTheAcceptedValues() {
        var props = new PgProperties(null, "db", 5432, "bdc_dp_hm_index", "bdc_dp_metadata", "disable", null, Map.of());

        assertThatThrownBy(() -> new PgDataSourceFactory(props, new MockEnvironment()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("PG_AUTH_MODE must be set to managed-identity, service-principal or password");
    }

    @Test
    void aMissingTierBlockIsNamed() {
        var props = new PgProperties(PgProperties.AuthMode.PASSWORD, "db", 5432, "bdc_dp_hm_index", "bdc_dp_metadata", "disable", null,
                Map.of("public", GOOD));

        assertThatThrownBy(() -> new PgDataSourceFactory(props, new MockEnvironment()))
                .isInstanceOf(IllegalStateException.class).hasMessage("Missing configuration block app.pg.tiers.counting");
    }

    @Test
    void noTierBlocksAtAllIsAlsoNamed() {
        var props = new PgProperties(PgProperties.AuthMode.PASSWORD, "db", 5432, "bdc_dp_hm_index", "bdc_dp_metadata", "disable", null, null);

        assertThatThrownBy(() -> new PgDataSourceFactory(props, new MockEnvironment()))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("app.pg.tiers.public");
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', value = {
            "no host              |  | 5432 | bdc_dp_hm_index | disable | PG_HOST is required when PG_AUTH_MODE=password",
            "no database          | db | 5432 |  | disable | PG_DATABASE is required when PG_AUTH_MODE=password",
            "no ssl mode          | db | 5432 | bdc_dp_hm_index |  | Invalid PG_SSL_MODE",
            "an unknown ssl mode  | db | 5432 | bdc_dp_hm_index | prefer | Invalid PG_SSL_MODE",
            "port zero            | db | 0 | bdc_dp_hm_index | disable | PG_PORT must be 1..65535",
            "port too large       | db | 65536 | bdc_dp_hm_index | disable | PG_PORT must be 1..65535",
            "a host with a path   | db/evil | 5432 | bdc_dp_hm_index | disable | Invalid PG_HOST",
            "a database with ?    | db | 5432 | bdc_dp_hm_index?x=1 | disable | Invalid PG_DATABASE"})
    void invalidConnectionSettingsAreRefusedByName(String reason, String host, int port, String database, String ssl, String message) {
        // An unset variable reaches the factory as an empty string, never as null.
        failsToStart(password(trimmed(host), port, trimmed(database), trimmed(ssl), null, GOOD), new MockEnvironment(), message);
    }

    private static String trimmed(String value) {
        return value == null ? "" : value.trim();
    }

    @Test
    void aLoginWithNoNameIsRefused() {
        failsToStart(password("db", 5432, "bdc_dp_hm_index", "disable", null, tier(null, null, null, "secret", 2)),
                new MockEnvironment(), "pg-public username is required");
    }

    @Test
    void aPoolSizeOfZeroOrBelowIsRefused() {
        failsToStart(password("db", 5432, "bdc_dp_hm_index", "disable", null, tier("middleware", null, null, "secret", 0)),
                new MockEnvironment(), "Pool size must be 1..50");
    }

    @Test
    void theDefaultPoolSizeIsSmallAndBounded() {
        var props = password("db", 5432, "bdc_dp_hm_index", "disable", null, tier("middleware", null, null, "secret", null));

        try (var pool = new PgDataSourceFactory(props, new MockEnvironment()).build(AccessTier.PUBLIC)) {
            assertThat(pool.getMaximumPoolSize()).isEqualTo(5);
        }
    }

    // ---- password mode ------------------------------------------------------------------------------

    @Test
    void passwordModeNeedsAPassword() {
        failsToStart(password("db", 5432, "bdc_dp_hm_index", "disable", null, tier("middleware", null, null, null, 2)),
                new MockEnvironment(), "pg-public password is required when PG_AUTH_MODE=password");
    }

    @Test
    void passwordModeRefusesLeftoverEntraSettings() {
        // A client secret or client id left in the Secret would silently mix two authentication schemes.
        failsToStart(password("db", 5432, "bdc_dp_hm_index", "disable", null, tier("middleware", null, "client-secret", "secret", 2)),
                new MockEnvironment(), "pg-public client-secret must not be set when PG_AUTH_MODE=password");
        failsToStart(password("db", 5432, "bdc_dp_hm_index", "disable", null, tier("middleware", "client-id", null, "secret", 2)),
                new MockEnvironment(), "pg-public client-id must not be set when PG_AUTH_MODE=password");
    }

    @Test
    void aRootCertificatePathIsUrlEncodedIntoTheConnectionUrl() {
        var props = password("db.example.org", 5432, "bdc_dp_hm_index", "verify-full", "/certs/azure ca.pem", GOOD);

        try (var pool = new PgDataSourceFactory(props, new MockEnvironment()).build(AccessTier.PUBLIC)) {
            assertThat(pool.getJdbcUrl()).contains("sslmode=verify-full", "sslrootcert=%2Fcerts%2Fazure+ca.pem")
                    .doesNotContain("secret");
        }
    }

    @Test
    void noRootCertificateAddsNoSslrootcertParameter() {
        try (var pool = new PgDataSourceFactory(password("db", 5432, "bdc_dp_hm_index", "require", null, GOOD), new MockEnvironment())
                .build(AccessTier.PUBLIC)) {
            assertThat(pool.getJdbcUrl()).contains("sslmode=require").doesNotContain("sslrootcert");
        }
    }

    @Test
    void theMetadataPoolIsAPublicRolePoolOnTheMetadataDatabase() {
        try (var pool = new PgDataSourceFactory(password("db", 5432, "bdc_dp_hm_index", "disable", null, GOOD), new MockEnvironment()).metadata()) {
            assertThat(pool.getPoolName()).isEqualTo("pg-metadata-public");
            assertThat(pool.getJdbcUrl()).contains("/bdc_dp_metadata?");
            assertThat(pool.getConnectionInitSql()).contains("SET ROLE api_public");
        }
    }

    // ---- Entra modes ----------------------------------------------------------------------------------

    static PgProperties entra(PgProperties.AuthMode mode, PgProperties.Tier t) {
        return new PgProperties(mode, "db.example.org", 5432, "bdc_dp_hm_index", "bdc_dp_metadata", "verify-full", null,
                Map.of("public", t, "counting", t));
    }

    @Test
    void servicePrincipalModeNeedsATenant() {
        failsToStart(entra(PgProperties.AuthMode.SERVICE_PRINCIPAL, tier("middleware", "id", "secret", null, 2)),
                new MockEnvironment(), "AZURE_TENANT_ID is required when PG_AUTH_MODE=service-principal");
    }

    @Test
    void servicePrincipalModeNeedsAClientIdAndSecretAndRefusesAPassword() {
        var env = new MockEnvironment().withProperty("AZURE_TENANT_ID", "tenant");

        failsToStart(entra(PgProperties.AuthMode.SERVICE_PRINCIPAL, tier("middleware", null, "secret", null, 2)), env,
                "pg-public client-id is required when PG_AUTH_MODE=service-principal");
        failsToStart(entra(PgProperties.AuthMode.SERVICE_PRINCIPAL, tier("middleware", "id", null, null, 2)), env,
                "pg-public client-secret is required when PG_AUTH_MODE=service-principal");
        failsToStart(entra(PgProperties.AuthMode.SERVICE_PRINCIPAL, tier("middleware", "id", "secret", "pw", 2)), env,
                "pg-public password must not be set when PG_AUTH_MODE=service-principal");
    }

    @Test
    void managedIdentityModeNeedsATenantAndATokenFile() {
        var t = tier("middleware", "id", null, null, 2);

        failsToStart(entra(PgProperties.AuthMode.MANAGED_IDENTITY, t), new MockEnvironment(),
                "AZURE_TENANT_ID is required when PG_AUTH_MODE=managed-identity");
        failsToStart(entra(PgProperties.AuthMode.MANAGED_IDENTITY, t), new MockEnvironment().withProperty("AZURE_TENANT_ID", "tenant"),
                "AZURE_FEDERATED_TOKEN_FILE is required when PG_AUTH_MODE=managed-identity");
    }

    @Test
    void managedIdentityModeRefusesSecretsAndNeedsAClientId(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws Exception {
        var token = java.nio.file.Files.writeString(dir.resolve("token"), "synthetic-placeholder");
        var env = new MockEnvironment().withProperty("AZURE_TENANT_ID", "tenant").withProperty("AZURE_FEDERATED_TOKEN_FILE", token.toString());

        failsToStart(entra(PgProperties.AuthMode.MANAGED_IDENTITY, tier("middleware", "id", null, "pw", 2)), env,
                "pg-public password must not be set when PG_AUTH_MODE=managed-identity");
        failsToStart(entra(PgProperties.AuthMode.MANAGED_IDENTITY, tier("middleware", "id", "secret", null, 2)), env,
                "pg-public client-secret must not be set when PG_AUTH_MODE=managed-identity");
        failsToStart(entra(PgProperties.AuthMode.MANAGED_IDENTITY, tier("middleware", null, null, null, 2)), env,
                "pg-public client-id is required when PG_AUTH_MODE=managed-identity");
    }
}
