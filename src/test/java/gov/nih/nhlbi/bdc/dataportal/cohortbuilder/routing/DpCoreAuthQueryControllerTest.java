package gov.nih.nhlbi.bdc.dataportal.cohortbuilder.routing;
import org.junit.jupiter.api.Test;
import org.springframework.graphql.ExecutionGraphQlService;
import static org.assertj.core.api.Assertions.*;
class DpCoreAuthQueryControllerTest {
    @Test void rejectsInvalidQueriesBeforeExecution() {
        ExecutionGraphQlService graph = request -> { throw new AssertionError("GraphQL must not execute"); };
        var controller = new DpCoreAuthQueryController(graph, true);
        for (String query : new String[]{null, " ", "x".repeat(20001)}) {
            var result = controller.execute(new DpCoreAuthQueryController.QueryBody(query, null, null)).block();
            assertThat(result.getStatusCode().value()).isEqualTo(400);
            assertThat(result.getHeaders().getCacheControl()).isEqualTo("no-store");
        }
    }

    @Test void answersUnavailableAndNeverExecutesWhileTheRouteIsNotEnabled() {
        ExecutionGraphQlService graph = request -> { throw new AssertionError("GraphQL must not execute"); };
        var controller = new DpCoreAuthQueryController(graph, false);
        for (String query : new String[]{"{ health { status } }", null, " "}) {
            var result = controller.execute(new DpCoreAuthQueryController.QueryBody(query, null, null)).block();
            assertThat(result.getStatusCode().value()).isEqualTo(503);
            assertThat(result.getHeaders().getCacheControl()).isEqualTo("no-store");
            assertThat(result.getBody()).containsKey("errors").doesNotContainKey("data");
            assertThat(result.getBody().get("errors").toString()).contains("AUTH_NOT_CONFIGURED");
        }
    }
}
