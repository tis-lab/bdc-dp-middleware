package gov.nih.nhlbi.bdc.dataportal.cohortbuilder.postgres;
import java.util.*;
import org.springframework.stereotype.Controller;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.graphql.data.method.annotation.*;
import gov.nih.nhlbi.bdc.dataportal.cohortbuilder.shared.ApiException;

@Controller
@EnableConfigurationProperties(SearchSettings.class)
public class PostgresSearchController {
    private final ObjectProvider<PostgresSearchService> services;
    public PostgresSearchController(ObjectProvider<PostgresSearchService> services){this.services=services;}
    @QueryMapping
    public Map<String,Object> search(@Argument("filter") Map<String,Object> filter,@Argument("focus") List<String> focus,
        @ContextValue(name="dpCoreAuthenticatedRoute",required=false) Boolean countingRoute) {
        var service=services.getIfAvailable();
        if(service==null)throw new ApiException(ApiException.Code.UPSTREAM_UNAVAILABLE,"PostgreSQL search is disabled");
        return service.search(filter,focus,Boolean.TRUE.equals(countingRoute));
    }
}
