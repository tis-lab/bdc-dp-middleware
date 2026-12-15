package gov.nih.nhlbi.bdc.dataportal.cohortbuilder.routing;
import java.io.IOException;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
@Component
public class SyntheticSearchHeaders extends OncePerRequestFilter {
    @Override protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,FilterChain chain)throws ServletException,IOException {
        if(request.getRequestURI().equals("/api/cb/auth/query")||request.getRequestURI().equals("/api/cb/open/query")) {
            response.setHeader("Cache-Control","no-store");
            response.setHeader("X-Data-Mode","synthetic-demo");
        }
        chain.doFilter(request,response);
    }
}
