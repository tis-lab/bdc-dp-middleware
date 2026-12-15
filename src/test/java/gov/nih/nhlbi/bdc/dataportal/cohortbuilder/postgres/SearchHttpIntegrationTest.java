package gov.nih.nhlbi.bdc.dataportal.cohortbuilder.postgres;
import java.net.*;
import java.net.http.*;
import java.util.*;
import com.fasterxml.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.SpringApplication;
import gov.nih.nhlbi.bdc.dataportal.cohortbuilder.BdcDpCohortBuilderApplication;
import static org.assertj.core.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="PG_SEARCH_INTEGRATION",matches="true")
class SearchHttpIntegrationTest {
    @Test void routeDeterminesRoleAndClientCannotSpoofIt()throws Exception {
        var app=SpringApplication.run(BdcDpCohortBuilderApplication.class,
            "--server.port=0","--app.pg.enabled=true","--app.pg.auth-mode=password","--app.pg.host=127.0.0.1",
            "--app.pg.port="+System.getenv().getOrDefault("PG_TEST_PORT","55439"),"--app.pg.database=bdc_dp_hm_index",
            "--app.pg.metadata-database=bdc_dp_metadata","--app.pg.ssl-mode=disable",
            "--app.pg.tiers.public.username=middleware","--app.pg.tiers.public.password=fixture",
            "--app.pg.tiers.counting.username=middleware","--app.pg.tiers.counting.password=fixture",
            "--app.search.release=demo-test","--app.search.auth-route-enabled=true",
            "--app.search.noise-key=synthetic-integration-test-key-32-characters",
            "--spring.graphql.http.path=/api/cb/open/query","--harmonized.enabled=false","--search.enabled=false");
        try(app;var http=HttpClient.newHttpClient()) {
            String base="http://127.0.0.1:"+app.getEnvironment().getProperty("local.server.port");var json=JsonMapper.builder().build();
            String query="{ search(filter:{sex:MALE}) { release participant_count count_mode count_status studies { research_study participant_count count_status } summary { demographics { summarized_slot participant_count count_status values { sex participant_count count_status } } } } }";
            String body=json.writeValueAsString(Map.of("query",query,"extensions",Map.of("dpCoreAuthenticatedRoute",true)));
            var open=http.send(HttpRequest.newBuilder(URI.create(base+"/api/cb/open/query")).header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(body)).build(),HttpResponse.BodyHandlers.ofString());
            assertThat(json.readTree(open.body()).has("errors")).as(open.body()).isTrue();
            var auth=http.send(HttpRequest.newBuilder(URI.create(base+"/api/cb/auth/query")).header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(body)).build(),HttpResponse.BodyHandlers.ofString());
            assertThat(auth.statusCode()).isEqualTo(200);assertThat(auth.headers().firstValue("X-Data-Mode")).contains("synthetic-demo");
            var parsed=json.readTree(auth.body());assertThat(parsed.has("errors")).as(auth.body()).isFalse();
            assertThat(parsed.at("/data/search/count_mode").asText()).isEqualTo("OBFUSCATED");
            assertThat(parsed.at("/data/search/studies/0/count_status").asText()).isEqualTo("LISTED");
            assertThat(parsed.at("/data/search/studies/0/participant_count").isNull()).isTrue();
            String refined=json.writeValueAsString(Map.of("query", "query Refine($f: SearchFilterInput!) { search(filter:$f) { count_status summary { demographics { summarized_slot values { race ethnicity sex } } } } }",
                "operationName","Refine","variables",Map.of("f",Map.of("and",List.of(
                    Map.of("race",List.of("WHITE","ASIAN")),Map.of("ethnicity",List.of("HISPANIC_OR_LATINO")),
                    Map.of("sex",List.of("MALE")),Map.of("age",Map.of("gteDays",0,"ltDays",28000)))))));
            var refinedResult=http.send(HttpRequest.newBuilder(URI.create(base+"/api/cb/auth/query")).header("Content-Type","application/json")
                .POST(HttpRequest.BodyPublishers.ofString(refined)).build(),HttpResponse.BodyHandlers.ofString());
            assertThat(json.readTree(refinedResult.body()).has("errors")).as(refinedResult.body()).isFalse();
            var admin=http.send(HttpRequest.newBuilder(URI.create(base+"/api/cb/admin/query")).header("Content-Type","application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(),HttpResponse.BodyHandlers.ofString());
            assertThat(admin.statusCode()).isEqualTo(404);
            for (String path : List.of("/api/cb/open/query", "/api/cb/auth/query")) {
                var forbidden=http.send(HttpRequest.newBuilder(URI.create(base+path)).header("Content-Type","application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(Map.of("query","{ search { records } }")))).build(),
                    HttpResponse.BodyHandlers.ofString());
                assertThat(json.readTree(forbidden.body()).has("errors")).isTrue();
                assertThat(json.readTree(forbidden.body()).has("data")).isFalse();
            }
            // During NIH UI migration, static summary and database search coexist in one schema.
            String combined=json.writeValueAsString(Map.of("query",
                "{ summary { release studies { participant_count } } search { release participant_count research_studies { id } } }"));
            var combinedResult=http.send(HttpRequest.newBuilder(URI.create(base+"/api/cb/open/query"))
                .header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(combined)).build(),
                HttpResponse.BodyHandlers.ofString());
            var both=json.readTree(combinedResult.body());
            assertThat(both.has("errors")).as(combinedResult.body()).isFalse();
            assertThat(both.at("/data/summary/release").asText()).isEqualTo("example-release");
            assertThat(both.at("/data/search/release").asText()).isEqualTo("demo-test");
            assertThat(both.at("/data/search/participant_count").asInt()).isEqualTo(37);
            assertThat(both.at("/data/search/research_studies").isNull()).isTrue();
            // Invalid stored counts must fail even if the client asks only for release.
            String invalidPublished=json.writeValueAsString(Map.of("query",
                "{ search(filter:{and:[{condition:{concept:\"HP:0000822\"}},{condition:{concept:\"MONDO:0005015\"}}]}) { release } }"));
            var invalidResult=http.send(HttpRequest.newBuilder(URI.create(base+"/api/cb/open/query")).header("Content-Type","application/json")
                .POST(HttpRequest.BodyPublishers.ofString(invalidPublished)).build(),HttpResponse.BodyHandlers.ofString());
            var rejected=json.readTree(invalidResult.body());
            assertThat(rejected.at("/errors/0/extensions/code").asText()).isEqualTo("UPSTREAM_INVALID_RESPONSE");
            assertThat(rejected.at("/data/search").isNull()).isTrue();
            String stageRequest=json.writeValueAsString(Map.of("query","{ search(stage:3) { release } }"));
            var stageResult=http.send(HttpRequest.newBuilder(URI.create(base+"/api/cb/auth/query"))
                .header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(stageRequest)).build(),HttpResponse.BodyHandlers.ofString());
            assertThat(json.readTree(stageResult.body()).has("errors")).isTrue();
            assertThat(json.readTree(stageResult.body()).has("data")).isFalse();
            String overview=json.writeValueAsString(Map.of("query","{ search { participant_count count_status terms summary { demographics { count_status values { sex } } } } }"));
            var result=http.send(HttpRequest.newBuilder(URI.create(base+"/api/cb/open/query")).header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(overview)).build(),HttpResponse.BodyHandlers.ofString());
            assertThat(json.readTree(result.body()).has("errors")).as(result.body()).isFalse();
            assertThat(json.readTree(result.body()).at("/data/search/participant_count").asInt()).isEqualTo(37);
        }
    }
}
