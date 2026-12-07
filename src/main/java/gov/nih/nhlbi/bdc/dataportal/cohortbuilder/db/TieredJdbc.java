package gov.nih.nhlbi.bdc.dataportal.cohortbuilder.db;

import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * The single place where an access tier becomes a database connection. Resolve the tier once per
 * request from the authenticated user (defaulting to PUBLIC) and pass it here explicitly.
 */
@Component
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(prefix="app.pg", name="enabled", havingValue="true")
public class TieredJdbc {

    private final Map<AccessTier, JdbcTemplate> byTier = new EnumMap<>(AccessTier.class);

    public TieredJdbc(@Qualifier("publicJdbc") JdbcTemplate publicJdbc,
                      @Qualifier("countingJdbc") JdbcTemplate countingJdbc) {
        byTier.put(AccessTier.PUBLIC, publicJdbc);
        byTier.put(AccessTier.COUNTING, countingJdbc);
    }

    public JdbcTemplate forTier(AccessTier tier) {
        return byTier.get(Objects.requireNonNull(tier, "tier"));
    }
}
