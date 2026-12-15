package gov.nih.nhlbi.bdc.dataportal.cohortbuilder.postgres;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import gov.nih.nhlbi.bdc.dataportal.cohortbuilder.shared.ApiException;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The GraphQL entry point: it picks the route from the trusted context and never reaches a disabled search. */
class PostgresSearchControllerTest {
    static final Map<String, Object> FILTER = Map.of("condition", Map.of("concept", "HP:0000822"));
    static final List<String> FOCUS = List.of("HP:0000822");

    @SuppressWarnings("unchecked")
    private final ObjectProvider<PostgresSearchService> provider = mock(ObjectProvider.class);
    private final PostgresSearchService service = mock(PostgresSearchService.class);
    private final PostgresSearchController controller = new PostgresSearchController(provider);

    @Test
    void aDisabledSearchAnswersUnavailableInsteadOfFailingWithANullPointer() {
        when(provider.getIfAvailable()).thenReturn(null);

        assertThatThrownBy(() -> controller.search(FILTER, FOCUS, false))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo(ApiException.Code.UPSTREAM_UNAVAILABLE))
                .hasMessage("PostgreSQL search is disabled");
    }

    @Test
    void anAuthenticatedRouteMarkIsPassedThroughAsTheCountingRoute() {
        var answer = Map.<String, Object>of("count_status", "REPORTED");
        when(provider.getIfAvailable()).thenReturn(service);
        when(service.search(FILTER, FOCUS, true)).thenReturn(answer);

        assertThat(controller.search(FILTER, FOCUS, true)).isSameAs(answer);
        verify(service).search(FILTER, FOCUS, true);
    }

    @Test
    void aMissingRouteMarkMeansTheOpenRouteNeverTheCountingRoute() {
        var answer = Map.<String, Object>of("count_status", "REPORTED");
        when(provider.getIfAvailable()).thenReturn(service);
        when(service.search(FILTER, null, false)).thenReturn(answer);

        assertThat(controller.search(FILTER, null, null)).isSameAs(answer);
        verify(service).search(FILTER, null, false);
    }

    @Test
    void anExplicitFalseMarkIsTheOpenRoute() {
        when(provider.getIfAvailable()).thenReturn(service);
        when(service.search(null, null, false)).thenReturn(Map.of());

        assertThat(controller.search(null, null, Boolean.FALSE)).isEmpty();
        verify(service).search(null, null, false);
    }
}
