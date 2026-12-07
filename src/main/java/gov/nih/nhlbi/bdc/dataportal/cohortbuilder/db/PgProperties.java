package gov.nih.nhlbi.bdc.dataportal.cohortbuilder.db;

import java.util.Map;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Postgres connection settings, bound from app.pg.*.
 * Secrets (passwords, client secrets) never come from application.yml: passwords come from
 * sensitive.properties and client secrets from the service principal Secret (see README.md).
 */
@ConfigurationProperties("app.pg")
public record PgProperties(
        AuthMode authMode,
        String host,
        int port,
        String database,
        String metadataDatabase,
        String sslMode,
        String sslRootCert,
        Map<String, Tier> tiers) {

    public enum AuthMode {
        /** Azure workload identity: federated service account token exchanged for an Entra token. */
        MANAGED_IDENTITY,
        /** Azure app registration with a client secret, exchanged for an Entra token. */
        SERVICE_PRINCIPAL,
        /** Plain Postgres username and password. For non-Azure platforms. */
        PASSWORD
    }

    public record Tier(String username, String clientId, String clientSecret, String password, Integer maxPoolSize) {
        @Override
        public String toString() {
            return "Tier[username=" + username
                    + ", clientId=" + clientId
                    + ", clientSecret=" + mask(clientSecret)
                    + ", password=" + mask(password)
                    + ", maxPoolSize=" + maxPoolSize + "]";
        }

        private static String mask(String value) {
            return value == null ? "null" : "****";
        }
    }

    public Tier tier(AccessTier tier) {
        return tiers == null ? null : tiers.get(tier.key());
    }
}
