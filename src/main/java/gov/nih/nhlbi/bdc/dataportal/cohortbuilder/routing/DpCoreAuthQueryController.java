package gov.nih.nhlbi.bdc.dataportal.cohortbuilder.routing;

import java.util.*;
import org.springframework.graphql.ExecutionGraphQlService;
import org.springframework.graphql.support.DefaultExecutionGraphQlRequest;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Mono;

/** DP-Core authenticates upstream. Deployment must restrict this route to that trusted caller. */
@RestController
public class DpCoreAuthQueryController {
    private final ExecutionGraphQlService graphQl;
    public DpCoreAuthQueryController(ExecutionGraphQlService graphQl) { this.graphQl = graphQl; }
    public record QueryBody(String query, String operationName, Map<String,Object> variables) {}

    @PostMapping(path="/api/cb/auth/query", consumes=MediaType.APPLICATION_JSON_VALUE, produces=MediaType.APPLICATION_JSON_VALUE)
    public Mono<ResponseEntity<Map<String,Object>>> execute(@RequestBody QueryBody body) {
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
