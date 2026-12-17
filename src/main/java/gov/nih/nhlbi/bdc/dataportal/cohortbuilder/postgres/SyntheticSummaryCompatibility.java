package gov.nih.nhlbi.bdc.dataportal.cohortbuilder.postgres;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Temporary synthetic-data compatibility: omit an incompatible summary, never invent a clinical label. */
final class SyntheticSummaryCompatibility {
    private static final Logger LOG = LoggerFactory.getLogger(SyntheticSummaryCompatibility.class);
    private static final Set<String> FACETS = Set.of("demographics", "conditions", "procedures", "drug_exposures", "measurements");
    private static final Map<String, Set<String>> ENUMS = Map.of(
            "sex", SearchProfileContract.schemaEnum("SexEnum"),
            "race", SearchProfileContract.schemaEnum("RaceEnum"),
            "ethnicity", SearchProfileContract.schemaEnum("EthnicityEnum"),
            "procedure_status", SearchProfileContract.schemaEnum("StatusEnum"),
            "relationship_to_participant", SearchProfileContract.schemaEnum("FamilyRelationshipEnum"));

    private SyntheticSummaryCompatibility() {}

    static void omitUnmapped(Map<String, Object> response) {
        if (!(response.get("summary") instanceof Map<?, ?> summary)) return;
        Map<String, Object> kept = new LinkedHashMap<>();
        summary.forEach((facet, value) -> {
            String name = facet.toString();
            if (FACETS.contains(name) && value instanceof List<?> entries) {
                List<?> compatible = entries.stream().filter(entry -> !unmapped(entry)).toList();
                if (compatible.size() != entries.size()) {
                    // Do not log participant counts, category values or omitted population sizes.
                    LOG.warn("Synthetic compatibility omitted incompatible {} summaries; output is incomplete", name);
                }
                kept.put(name, compatible);
            } else kept.put(name, value);
        });
        response.put("summary", kept);
    }

    private static boolean unmapped(Object node) {
        if (node instanceof Map<?, ?> fields) {
            for (var field : fields.entrySet()) {
                String key = field.getKey().toString();
                Object value = field.getValue();
                if (key.equals("observation_type") && value instanceof String code
                        && !SearchProfileContract.hasObservationMapping(code)) return true;
                Set<String> allowed = ENUMS.get(key);
                if (allowed != null && value instanceof String label && !allowed.contains(label)) return true;
                if (key.equals("race") && value instanceof List<?> labels
                        && labels.stream().anyMatch(label -> label instanceof String s && !allowed.contains(s))) return true;
                if (unmapped(value)) return true;
            }
        } else if (node instanceof List<?> values) {
            return values.stream().anyMatch(SyntheticSummaryCompatibility::unmapped);
        }
        return false;
    }
}
