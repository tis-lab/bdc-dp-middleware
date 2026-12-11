package gov.nih.nhlbi.bdc.dataportal.cohortbuilder.postgres;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion.VersionFlag;
import gov.nih.nhlbi.bdc.dataportal.cohortbuilder.shared.ApiException;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import static gov.nih.nhlbi.bdc.dataportal.cohortbuilder.shared.ApiException.Code.*;

/** Selects the policy contract before querying; validates the shaped response before release. */
public final class SearchProfileContract {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final SearchProfileContract DEFAULT = new SearchProfileContract(resource("policy.json"));
    private final JsonNode policy;
    private final JsonSchema totals;

    public record Selection(String tier, int stage, String pool, String profile) {
        public boolean live() { return pool.equals("api_counting"); }
    }

    public static SearchProfileContract current() { return DEFAULT; }

    SearchProfileContract(JsonNode policy) {
        this.policy = policy.deepCopy();
        totals = JsonSchemaFactory.getInstance(VersionFlag.V202012)
                .getSchema(resource("TotalsSummaryResponse.json"));
        if (minCount() < 1 || noiseMin() > 0 || noiseMax() < 0 || noiseMax() - (long) noiseMin() > 1000)
            throw new IllegalStateException("Unsupported disclosure count settings");
        JsonNode noise = policy.path("counting").path("noise");
        if (!noise.path("distribution").asText().equals("UNIFORM_INTEGER")
                || !noise.path("seed_function").asText().equals("HMAC_SHA256")
                || !noise.path("seed_inputs").equals(JSON.valueToTree(List.of("RELEASE", "MATCHED_PARTICIPANTS"))))
            throw new IllegalStateException("Unsupported disclosure noise algorithm");
    }

    static JsonNode resource(String name) {
        try (var in = SearchProfileContract.class.getResourceAsStream("/search-contract/" + name)) {
            if (in == null) throw new IllegalStateException("Missing search contract " + name);
            return JSON.readTree(in);
        } catch (IOException e) { throw new IllegalStateException("Cannot read search contract " + name, e); }
    }

    private static final JsonNode OBSERVATIONS = resource("observation-types.json");

    static String observationType(String concept) {
        // Use the model's enum meanings; an unknown concept cannot be relabelled safely.
        String value = OBSERVATIONS.path(concept).asText(null);
        if (value == null) throw invalid();
        return value;
    }

    public int minCount() { return requiredInt(policy.path("counting"), "min_count"); }
    public int noiseMin() { return requiredInt(policy.path("counting").path("noise"), "min"); }
    public int noiseMax() { return requiredInt(policy.path("counting").path("noise"), "max"); }
    private static int requiredInt(JsonNode node, String field) {
        if (!node.path(field).isIntegralNumber() || !node.path(field).canConvertToInt())
            throw new IllegalStateException("Missing or invalid policy field " + field);
        return node.path(field).intValue();
    }

    /** The trusted route supplies the tier; the filter determines the supported policy stage. */
    public Selection select(boolean authenticated, Map<String,Object> filter) {
        return selectStage(authenticated, inferredStage(filter));
    }

    // Policy lookup is internal. Clients cannot request a stage, role or profile.
    Selection selectStage(boolean authenticated, int stage) {
        String tier = authenticated ? "authenticated" : "public";
        JsonNode selected = null;
        for (JsonNode t : policy.path("tiers")) if (t.path("name").asText().equals(tier))
            for (JsonNode s : t.path("stages")) if (s.path("number").asInt(-1) == stage) selected = s;
        if (selected == null || !selected.path("available").asBoolean())
            throw bad("Search stage is unavailable for this access tier");
        // Stage 5 needs a separate visualization contract and per-consent-group computation.
        // Do not serve Totals while claiming to implement Breakdown or authorized exact scope.
        if (stage < 2 || stage > 4 || !selected.path("profile").asText().equals("TotalsSummaryResponse"))
            throw bad("This search implementation supports only Totals stages 2, 3 and 4");
        String pool = selected.path("pool").asText();
        if (!pool.equals("api_public") && !(authenticated && pool.equals("api_counting")))
            throw bad("Unsupported database pool for search stage");
        return new Selection(tier, stage, pool, selected.path("profile").asText());
    }

    private static int inferredStage(Object value) {
        if (!(value instanceof Map<?,?> map)) return 2;
        int stage = 2;
        for (var entry : map.entrySet()) {
            if (entry.getValue() == null) continue;
            String key = entry.getKey().toString();
            if (List.of("age", "sex", "race", "ethnicity", "measurement", "operator", "upperValue", "unit").contains(key)) return 4;
            if (List.of("and", "or", "not").contains(key)) stage = Math.max(stage, 3);
            if (key.equals("selection") && entry.getValue().equals("EXCLUDE")) stage = Math.max(stage, 3);
            if ((key.equals("status") && !entry.getValue().equals("PRESENT"))
                    || (key.equals("relationship") && !entry.getValue().equals("ONESELF"))) stage = 4;
            if (entry.getValue() instanceof List<?> values) {
                for (Object child : values) stage = Math.max(stage, inferredStage(child));
            } else stage = Math.max(stage, inferredStage(entry.getValue()));
        }
        return stage;
    }

    /** Validate the entire internal response, not the client's partial GraphQL selection. */
    public void validate(Map<String,Object> response, Selection selection) {
        if (!selection.profile().equals("TotalsSummaryResponse")) throw invalid();
        JsonNode document = JSON.valueToTree(response);
        if (!totals.validate(document).isEmpty()
                || !document.path("min_count").bigIntegerValue().equals(java.math.BigInteger.valueOf(minCount()))) throw invalid();
        // The generated profile enforces structure, not the policy's numeric threshold.
        checkReportedCounts(document);
    }

    private void checkReportedCounts(JsonNode node) {
        if (node.isObject() && node.path("count_status").asText().equals("REPORTED")
                && node.path("participant_count").decimalValue().compareTo(java.math.BigDecimal.valueOf(minCount())) < 0)
            throw invalid();
        if (node.isContainerNode()) for (JsonNode child : node) checkReportedCounts(child);
    }
    private static ApiException invalid() {
        // Never put rejected values, participant data, or validator diagnostics in the API error.
        return new ApiException(UPSTREAM_INVALID_RESPONSE, "Search response failed its disclosure Summary Profile");
    }
    private static ApiException bad(String message) { return new ApiException(BAD_USER_INPUT, message); }
}
