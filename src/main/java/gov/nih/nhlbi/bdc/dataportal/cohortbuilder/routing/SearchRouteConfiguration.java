package gov.nih.nhlbi.bdc.dataportal.cohortbuilder.routing;
import java.util.Arrays;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.*;
/** Match the configured frontend allowlist on the DP-Core auth transport. */
@Configuration
public class SearchRouteConfiguration implements WebMvcConfigurer {
    private final String[] origins;
    public SearchRouteConfiguration(@Value("${spring.graphql.cors.allowed-origins:}") String origins) {
        this.origins=Arrays.stream(origins.split(",")).map(String::trim).filter(s->!s.isEmpty()).toArray(String[]::new);
    }
    @Override public void addCorsMappings(CorsRegistry registry) {
        if(origins.length>0)registry.addMapping("/api/cb/auth/query").allowedOrigins(origins)
            .allowedMethods("POST").allowedHeaders("Content-Type").exposedHeaders("X-Data-Mode").maxAge(3600);
    }
}
