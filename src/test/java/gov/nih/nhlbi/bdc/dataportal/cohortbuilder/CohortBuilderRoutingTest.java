package gov.nih.nhlbi.bdc.dataportal.cohortbuilder;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Objects;

import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.web.context.WebServerApplicationContext;
import com.fasterxml.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;

class CohortBuilderRoutingTest {
    /** The default deployment must keep the NIH behaviour: no header or cookie opens the DP-Core route. */
    @Test
    void keepsTheDpCoreRouteClosedUnlessExplicitlyEnabled() throws Exception {
        try (var app = SpringApplication.run(BdcDpCohortBuilderApplication.class,
                "--app.pg.enabled=false", "--server.port=0", "--harmonized.enabled=false", "--search.enabled=false");
             var client = HttpClient.newHttpClient()) {
            String base = "http://127.0.0.1:"
                    + Objects.requireNonNull(((WebServerApplicationContext) app).getWebServer()).getPort();
            var mapper = JsonMapper.builder().build();
            for (boolean withCredentials : new boolean[]{false, true}) {
                var request = HttpRequest.newBuilder(URI.create(base + "/api/cb/auth/query"))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString("{\"query\":\"{ health { status } }\"}"));
                if (withCredentials) {
                    request.header("Authorization", "Bearer test-only-unverified-token")
                            .header("X-Authenticated-User", "test-user")
                            .header("Cookie", "session=test-only-session");
                }
                var closed = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
                assertThat(closed.statusCode()).isEqualTo(503);
                assertThat(closed.headers().firstValue("Cache-Control").orElseThrow()).isEqualTo("no-store");
                var error = mapper.readTree(closed.body());
                assertThat(error.at("/errors/0/extensions/code").asText()).isEqualTo("AUTH_NOT_CONFIGURED");
                assertThat(error.has("data")).isFalse();
            }
            var open = client.send(HttpRequest.newBuilder(URI.create(base + "/api/cb/open/query"))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString("{\"query\":\"{ health { status } }\"}"))
                    .build(), HttpResponse.BodyHandlers.ofString());
            assertThat(open.statusCode()).isEqualTo(200);
        }
    }

    @Test
    void servesPublicAndDpCoreQueriesAndKeepsProbePathsUnchanged() throws Exception {
        try (var app = SpringApplication.run(BdcDpCohortBuilderApplication.class,
                "--app.pg.enabled=false", "--app.search.auth-route-enabled=true", "--server.port=0",
                "--harmonized.enabled=false", "--search.enabled=false", "--spring.graphql.graphiql.enabled=true");
             var client = HttpClient.newHttpClient()) {
            String base = "http://127.0.0.1:"
                    + Objects.requireNonNull(((WebServerApplicationContext) app).getWebServer()).getPort();
            var mapper = JsonMapper.builder().build();
            var response = client.send(HttpRequest.newBuilder(URI.create(base + "/api/cb/open/query"))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString("{\"query\":\"{ health { status } }\"}"))
                    .build(), HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(200);
            var result = mapper.readTree(response.body());
            assertThat(result.has("errors")).isFalse();
            assertThat(result.at("/data/health/status").asText()).isEqualTo("UP");

            for (String path : new String[]{"/graphql", "/query", "/cb/graphql", "/cb/query", "/cb/open/query", "/cb/auth/query"}) {
                var old = client.send(HttpRequest.newBuilder(URI.create(base + path))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString("{\"query\":\"{ health { status } }\"}"))
                        .build(), HttpResponse.BodyHandlers.ofString());
                assertThat(old.statusCode()).as(path).isEqualTo(404);
            }
            // DP-Core authenticates upstream; this transport does not require RAS objects or token parsing.
            for (boolean withCredentials : new boolean[]{false, true}) {
                var request = HttpRequest.newBuilder(URI.create(base + "/api/cb/auth/query"))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString("{\"query\":\"{ health { status } }\"}"));
                if (withCredentials) {
                    request.header("Authorization", "Bearer test-only-unverified-token")
                            .header("X-Authenticated-User", "test-user")
                            .header("Cookie", "session=test-only-session");
                }
                var unavailable = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
                assertThat(unavailable.statusCode()).isEqualTo(200);
                assertThat(unavailable.headers().firstValue("Cache-Control").orElseThrow()).isEqualTo("no-store");
                var error = mapper.readTree(unavailable.body());
                assertThat(error.has("errors")).isFalse();
                assertThat(error.has("data")).isTrue();
            }
            for (String path : new String[]{"/actuator/health/liveness", "/actuator/health/readiness"}) {
                var probe = client.send(HttpRequest.newBuilder(URI.create(base + path)).GET().build(),
                        HttpResponse.BodyHandlers.ofString());
                assertThat(probe.statusCode()).as(path).isEqualTo(200);
                assertThat(mapper.readTree(probe.body()).path("status").asText()).isEqualTo("UP");
            }
            var console = client.send(HttpRequest.newBuilder(URI.create(base + "/cb/graphiql"))
                    .GET().build(), HttpResponse.BodyHandlers.ofString());
            assertThat(console.statusCode()).isEqualTo(307);
            URI consoleLocation = URI.create(base).resolve(console.headers().firstValue("Location").orElseThrow());
            assertThat(consoleLocation.getPath()).isEqualTo("/cb/graphiql");
            assertThat(consoleLocation.getQuery()).contains("path=/api/cb/open/query");
            console = client.send(HttpRequest.newBuilder(consoleLocation).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(console.statusCode()).isEqualTo(200);
            assertThat(console.body()).contains("GraphiQL");
        }
    }
}
