package gov.nih.nhlbi.bdc.dataportal.cohortbuilder.routing;

import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.graphql.ExecutionGraphQlService;
import org.springframework.graphql.support.DefaultExecutionGraphQlRequest;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Mono;

/**
 * DP-Core authenticates upstream; this route verifies nothing itself and selects the counting pool. It is
 * therefore closed unless {@code app.search.auth-route-enabled} (PG_AUTH_ROUTE_ENABLED) is true, so that a
 * default deployment keeps the NIH behaviour of answering 503 AUTH_NOT_CONFIGURED. Enable it only where the
 * route or gateway restricts this path to the trusted DP-Core caller.
 */
@RestController
public class DpCoreAuthQueryController {
    private final ExecutionGraphQlService graphQl;
    private final boolean enabled;
    public DpCoreAuthQueryController(ExecutionGraphQlService graphQl,
            @Value("${app.search.auth-route-enabled:false}") boolean enabled) {
        this.graphQl = graphQl;
        this.enabled = enabled;
    }
    public record QueryBody(String query, String operationName, Map<String,Object> variables) {}

    @PostMapping(path="/api/cb/auth/query", consumes=MediaType.APPLICATION_JSON_VALUE, produces=MediaType.APPLICATION_JSON_VALUE)
    public Mono<ResponseEntity<Map<String,Object>>> execute(@RequestBody QueryBody body) {
        if (!enabled) {
            return Mono.just(ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).header("Cache-Control", "no-store")
                .body(Map.of("errors", List.of(Map.of(
                    "message", "Authenticated GraphQL is unavailable until DP-Core identity verification is configured.",
                    "extensions", Map.of("code", "AUTH_NOT_CONFIGURED"))))));
        }
        if (body.query() == null || body.query().isBlank() || body.query().length() > 20000) {
            return Mono.just(ResponseEntity.badRequest().header("Cache-Control", "no-store")
                .body(Map.of("errors", List.of(Map.of("message", "Invalid GraphQL request")))));
        }
        var request = new DefaultExecutionGraphQlRequest(body.query(), body.operationName(), body.variables(),
            Map.of(), UUID.randomUUID().toString(), Locale.ROOT);
        // Only this server-side route selects counting. Client extensions cannot choose a role.
        request.configureExecutionInput((input, builder) -> builder
            .graphQLContext(ctx -> ctx.put("dpCoreAuthenticatedRoute", true)).build());
        return graphQl.execute(request).map(response -> ResponseEntity.ok().header("Cache-Control", "no-store")
            .header("X-Data-Mode", "synthetic-demo").body(response.toMap()));
    }
}
