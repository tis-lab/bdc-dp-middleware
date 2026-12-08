package gov.nih.nhlbi.bdc.dataportal.cohortbuilder.db;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.mock.env.MockEnvironment;
import static org.assertj.core.api.Assertions.*;

class PgRolePoolTest {
    private PgProperties props(String host, String ssl, String user, String password, Integer size) {
        var tier=new PgProperties.Tier(user,null,null,password,size);
        return new PgProperties(PgProperties.AuthMode.PASSWORD,host,5432,"bdc_dp_hm_index","bdc_dp_metadata",ssl,null,
                Map.of("public",tier,"counting",tier));
    }
    @ParameterizedTest @EnumSource(AccessTier.class)
    void connectsWithLoginAndInitializesOnlyFixedRole(AccessTier tier) {
        var factory=new PgDataSourceFactory(props("db.example.org","verify-full","middleware","secret",5),new MockEnvironment());
        try(var ds=factory.build(tier)) {
            assertThat(ds.getUsername()).isEqualTo("middleware");
            assertThat(ds.getConnectionInitSql()).isEqualTo("SET ROLE " + tier.role() + "; SET statement_timeout = '" + tier.timeoutSeconds() + "s'");
            assertThat(ds.isReadOnly()).isTrue();
            assertThat(ds.getMinimumIdle()).isZero();
            assertThat(ds.getJdbcUrl()).doesNotContain("secret");
            assertThat(ds.getMaximumPoolSize()).isEqualTo(5);
        }
    }
    @Test void rejectsRoleLoginsAndElevatedLoadingAccounts() {
        for(String user: new String[]{"api_public","api_counting","api_search","bdc_dp_owner","deploy_migrations","rebuild_job"}) {
            var factory=new PgDataSourceFactory(props("db.example.org","verify-full",user,"secret",5),new MockEnvironment());
            assertThatThrownBy(()->factory.build(AccessTier.PUBLIC)).isInstanceOf(IllegalStateException.class).hasMessageContaining("middleware login");
        }
    }
    @Test void rejectsUrlParameterInjection() {
        var factory=new PgDataSourceFactory(props("host?options=bad","verify-full","middleware","secret",5),new MockEnvironment());
        assertThatThrownBy(()->factory.build(AccessTier.PUBLIC)).isInstanceOf(IllegalStateException.class).hasMessageContaining("PG_HOST");
    }
    @Test void rejectsUnboundedPool() {
        var factory=new PgDataSourceFactory(props("localhost","disable","middleware","secret",100),new MockEnvironment());
        assertThatThrownBy(()->factory.build(AccessTier.PUBLIC)).isInstanceOf(IllegalStateException.class).hasMessageContaining("Pool size");
    }
    @Test void servicePrincipalUsesDriverPropertiesAndRequiresVerifiedTls() {
        var tier=new PgProperties.Tier("middleware","client","private-secret",null,2);
        var env=new MockEnvironment().withProperty("AZURE_TENANT_ID","tenant");
        var config=new PgProperties(PgProperties.AuthMode.SERVICE_PRINCIPAL,"db.example.org",5432,"bdc_dp_hm_index","bdc_dp_metadata","verify-full",null,Map.of("public",tier,"counting",tier));
        try(var ds=new PgDataSourceFactory(config,env).build(AccessTier.PUBLIC)) {
            assertThat(ds.getJdbcUrl()).contains("authenticationPluginClassName=").doesNotContain("private-secret");
            assertThat(ds.getDataSourceProperties().getProperty("azure.clientSecret")).isEqualTo("private-secret");
            assertThat(ds.getDataSourceProperties().getProperty("azure.tenantId")).isEqualTo("tenant");
        }
        var unsafe=new PgProperties(PgProperties.AuthMode.SERVICE_PRINCIPAL,"db.example.org",5432,"bdc_dp_hm_index","bdc_dp_metadata","disable",null,Map.of("public",tier,"counting",tier));
        assertThatThrownBy(()->new PgDataSourceFactory(unsafe,env).build(AccessTier.PUBLIC)).hasMessageContaining("verify-full");
    }
    @Test void workloadIdentityRequiresReadableProjectedToken(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir)throws Exception {
        var token=dir.resolve("token");java.nio.file.Files.writeString(token,"synthetic-placeholder");
        var tier=new PgProperties.Tier("middleware","client",null,null,2);
        var config=new PgProperties(PgProperties.AuthMode.MANAGED_IDENTITY,"db.example.org",5432,"bdc_dp_hm_index","bdc_dp_metadata","verify-full",null,Map.of("public",tier,"counting",tier));
        var env=new MockEnvironment().withProperty("AZURE_TENANT_ID","tenant").withProperty("AZURE_FEDERATED_TOKEN_FILE",token.toString());
        try(var ds=new PgDataSourceFactory(config,env).build(AccessTier.COUNTING)) {
            assertThat(ds.getDataSourceProperties().getProperty("azure.clientId")).isEqualTo("client");
            assertThat(ds.getPassword()).isNull();
        }
        java.nio.file.Files.delete(token);
        assertThatThrownBy(()->new PgDataSourceFactory(config,env)).hasMessageContaining("not readable");
    }
    @Test void secretsAreMaskedInConfigurationDescription() {
        var tier=new PgProperties.Tier("middleware","client","private-client-secret","private-password",5);
        assertThat(tier.toString()).doesNotContain("private-client-secret","private-password");
    }
}
