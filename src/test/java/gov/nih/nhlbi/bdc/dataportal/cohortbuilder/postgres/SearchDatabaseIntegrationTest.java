package gov.nih.nhlbi.bdc.dataportal.cohortbuilder.postgres;
import java.util.*;
import java.sql.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.mock.env.MockEnvironment;
import com.zaxxer.hikari.HikariDataSource;
import gov.nih.nhlbi.bdc.dataportal.cohortbuilder.db.*;
import static org.assertj.core.api.Assertions.*;

/** Only against the disposable compose.search-test.yaml fixture; never a deployed database. */
@EnabledIfEnvironmentVariable(named="PG_SEARCH_INTEGRATION",matches="true")
class SearchDatabaseIntegrationTest {
    static HikariDataSource pub,count,meta;static PostgresSearchService service;
    static String key="synthetic-integration-test-key-32-characters";
    @BeforeAll static void setup(){
        var t=new PgProperties.Tier("middleware",null,null,"fixture",2);
        var p=new PgProperties(PgProperties.AuthMode.PASSWORD,"127.0.0.1",Integer.parseInt(System.getenv().getOrDefault("PG_TEST_PORT","55439")),
            "bdc_dp_hm_index","bdc_dp_metadata","disable",null,Map.of("public",t,"counting",t));
        var f=new PgDataSourceFactory(p,new MockEnvironment());pub=f.build(AccessTier.PUBLIC);count=f.build(AccessTier.COUNTING);meta=f.metadata();
        service=new PostgresSearchService(pub,count,meta,new SearchSettings("demo-test",key,1000,1000));
    }
    @AfterAll static void close(){pub.close();count.close();meta.close();}
    static Map<String,Object> h(){return SearchFilterTest.condition("HP:0000822");}
    static Map<String,Object> d(){return SearchFilterTest.condition("MONDO:0005015");}
    int count(Map<String,Object> filter)throws Exception {
        var compiled=SearchFilter.compile(filter);
        try(var c=count.getConnection();var s=c.prepareStatement("SELECT count(*) FROM hm.participant_ordinal p WHERE p.release=? AND "+compiled.sql())) {
            s.setString(1,"demo-test");for(int i=0;i<compiled.parameters().size();i++)s.setObject(i+2,compiled.parameters().get(i));
            try(var r=s.executeQuery()){r.next();return r.getInt(1);}
        }
    }
    @Test void allNineScenariosMatchExpectedPopulations()throws Exception {
        assertThat(count(h())).isEqualTo(20);
        assertThat(count(Map.of("and",List.of(h(),d())))).isEqualTo(10);
        assertThat(count(Map.of("or",List.of(h(),d())))).isEqualTo(30);
        assertThat(count(Map.of("event",Map.of("sourceClass","Procedure","concept","SNOMED:232717009","selection","EXCLUDE")))).isEqualTo(30);
        assertThat(count(Map.of("not",Map.of("and",List.of(h(),d()))))).isEqualTo(30);
        assertThat(count(Map.of("not",Map.of("or",List.of(h(),d()))))).isEqualTo(10);
        assertThat(count(Map.of("measurement",Map.of("concept","OMOP:4152194","operator","GTE","value",130,"unit","mmHg")))).isEqualTo(26);
        assertThat(count(Map.of("age",Map.of("gteDays",14600,"ltDays",27740)))).isEqualTo(36);
        assertThat(count(Map.of("sex",List.of("MALE")))).isEqualTo(20);
    }
    @Test void closureIncludesDescendantsWithoutCrossReleaseOrClassLeakage() throws Exception {
        var parent=SearchFilterTest.condition("TEST:condition-parent");
        assertThat(count(parent)).isEqualTo(20);
        assertThat(count(Map.of("not",parent))).isEqualTo(20);
        assertThat(count(Map.of("and",List.of(parent,d())))).isEqualTo(10);
        assertThat(count(Map.of("or",List.of(parent,d())))).isEqualTo(30);
        assertThat(count(Map.of("measurement",Map.of("concept","TEST:measurement-parent","operator","GTE","value",130,"unit","mmHg")))).isEqualTo(26);
        assertThat(count(Map.of("event",Map.of("sourceClass","Procedure","concept","TEST:procedure-parent")))).isEqualTo(10);
    }
    @Test void authenticatedStageTwoUsesPublishedRowsAndIncompleteMetadataIsNotInvented() {
        var response=service.search(h(),null,true);
        assertThat(response).isEqualTo(service.search(h(),null,false));
        assertThat(response.get("participant_count")).isEqualTo(java.math.BigInteger.valueOf(17));
        assertThat(response).doesNotContainKey("research_studies");
        assertThat(response.get("studies").toString()).contains("name=study:one");
    }
    @Test void exclusionMeansNoPresentRecordIncludingMissingAndNonPresentEvidence()throws Exception {
        var filter=SearchFilter.compile(Map.of("not",h()));
        try(var c=count.getConnection();var q=c.prepareStatement("SELECT p.ordinal FROM hm.participant_ordinal p WHERE p.release=? AND "+filter.sql()+" ORDER BY p.ordinal")) {
            q.setString(1,"demo-test");for(int i=0;i<filter.parameters().size();i++)q.setObject(i+2,filter.parameters().get(i));
            var ordinals=new ArrayList<Integer>();try(var rows=q.executeQuery()){while(rows.next())ordinals.add(rows.getInt(1));}
            assertThat(ordinals).contains(31,32,33,40).doesNotContain(1).hasSize(20);
        }
    }
    @Test void noUnitConversionOrMissingAgeInference()throws Exception {
        assertThat(count(Map.of("measurement",Map.of("concept","OMOP:4152194","operator","GTE","value",130,"unit","kPa")))).isZero();
        assertThat(count(Map.of("age",Map.of("gteDays",100,"ltDays",102)))).isEqualTo(2);
        assertThat(count(Map.of("age",Map.of("gteDays",27375,"ltDays",27376)))).isEqualTo(36);
    }
    @Test void publishedReaderAndLiveReaderRespectProfileShapeAndGates() {
        var overview=service.search(null,null,false);assertThat(service.search(null,null,true)).isEqualTo(overview);assertThat(((Number)overview.get("participant_count")).intValue()).isEqualTo(37);
        assertThat(overview.get("count_status")).isEqualTo("REPORTED");assertThat(overview.get("studies").toString()).doesNotContain("participant_count");
        assertThatThrownBy(()->service.search(Map.of("or",List.of(h(),d())),null,false)).hasMessageContaining("Open search");
        assertThatThrownBy(()->service.search(SearchFilterTest.condition("HP:999999"),null,false)).hasMessageContaining("No published");
        var live=service.search(Map.of("or",List.of(h(),d())),null,true);
        assertThat(live.get("count_mode")).isEqualTo("OBFUSCATED");assertThat(live.get("summary").toString()).contains("demographics","conditions","measurements");
        assertThat(live.toString()).doesNotContain("participant_id","source_record_id","ordinal=","record_count");
        assertThat(live).isEqualTo(service.search(Map.of("or",List.of(h(),d())),null,true));
        assertThatThrownBy(()->new PostgresSearchService(pub,count,meta,new SearchSettings("demo-test","",100,100))).hasMessageContaining("noise key");
    }
    @Test void categoricalRefinementsHandleArraysCodesNullsAndCombinations() throws Exception {
        assertThat(count(Map.of("race",List.of("WHITE")))).isEqualTo(20);
        assertThat(count(Map.of("race",List.of("WHITE","ASIAN")))).isEqualTo(30);
        assertThat(count(Map.of("race",List.of("UNKNOWN")))).isEqualTo(9);
        assertThat(count(Map.of("ethnicity",List.of("HISPANIC_OR_LATINO")))).isEqualTo(20);
        assertThat(count(Map.of("ethnicity",List.of("NOT_HISPANIC_OR_LATINO")))).isEqualTo(19);
        assertThat(count(Map.of("and",List.of(Map.of("race",List.of("WHITE")),
            Map.of("ethnicity",List.of("HISPANIC_OR_LATINO")),Map.of("sex",List.of("MALE")),
            Map.of("age",Map.of("gteDays",27375,"ltDays",27376)))))).isEqualTo(7);
        assertThat(count(Map.of("age",Map.of("gteDays",0)))).isEqualTo(39);
        assertThat(count(Map.of("age",Map.of("ltDays",1)))).isEqualTo(1);
    }
    @Test void leastPrivilegeAndPoolReuse()throws Exception {
        for(int i=0;i<3;i++)try(var c=pub.getConnection();var s=c.createStatement()) {
            try(var r=s.executeQuery("SELECT session_user,current_user")){r.next();assertThat(r.getString(1)).isEqualTo("middleware");assertThat(r.getString(2)).isEqualTo("api_public");}
            assertThatThrownBy(()->s.executeQuery("SELECT ordinal FROM hm.participant_ordinal")).isInstanceOf(SQLException.class);
        }
        try(var c=count.getConnection();var s=c.createStatement()) {
            assertThatThrownBy(()->s.executeQuery("SELECT participant_id FROM hm.participant_ordinal")).isInstanceOf(SQLException.class);
            assertThatThrownBy(()->s.execute("DELETE FROM hm.event")).isInstanceOf(SQLException.class);
        }
    }
}
