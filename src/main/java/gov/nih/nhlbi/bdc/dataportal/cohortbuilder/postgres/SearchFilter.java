package gov.nih.nhlbi.bdc.dataportal.cohortbuilder.postgres;

import java.math.BigDecimal;
import java.util.*;
import gov.nih.nhlbi.bdc.dataportal.cohortbuilder.shared.ApiException;
import static gov.nih.nhlbi.bdc.dataportal.cohortbuilder.shared.ApiException.Code.BAD_USER_INPUT;

/** Bounded, parameterized predicates. Exclusion is Boolean absence of matching PRESENT evidence. */
public final class SearchFilter {
    private SearchFilter() {}
    public record Compiled(String sql, List<Object> parameters, List<String> publicTerms, Set<String> concepts, Map<String,String> classes) {}
    private static final Set<String> CLASSES=Set.of("Condition","Procedure","DrugExposure","MeasurementObservation");
    /** The release is a bind parameter so the closure lookup does not depend on the outer row and is computed once. */
    public static Compiled compile(Map<String,Object> input, String release) {
        var state=new State(Objects.requireNonNull(release,"release"));
        String sql=input==null?"TRUE":state.node(input,0);
        List<String> terms=state.publicCompatible && state.concepts.size()<=2 ? state.concepts.stream().sorted().toList():null;
        return new Compiled(sql,List.copyOf(state.parameters),terms,Set.copyOf(state.concepts),Map.copyOf(state.classes));
    }
    public static List<String> focus(List<String> values) {
        if(values==null)return List.of();
        if(values.size()>20)throw bad("At most 20 focus concepts");
        return values.stream().map(SearchFilter::curie).distinct().sorted().toList();
    }
    public static String curie(Object v) {
        if(!(v instanceof String s) || s.length()>200 || !s.matches("[A-Za-z][A-Za-z0-9._-]*:[^\\s|*?]+"))throw bad("Expected a concept CURIE");
        return s;
    }
    private static ApiException bad(String message){return new ApiException(BAD_USER_INPUT,message);}
    @SuppressWarnings("unchecked") private static Map<String,Object> object(Object v) {
        if(!(v instanceof Map<?,?> m))throw bad("Expected a filter object");
        return (Map<String,Object>)m;
    }
    private static void keys(Map<String,Object> m,String... allowed) {
        if(!Set.of(allowed).containsAll(m.keySet()))throw bad("Unsupported filter field");
    }
    private static String text(Map<String,Object> m,String k,String fallback) {
        Object v=m.get(k); if(v==null)return fallback;
        if(!(v instanceof String s)||s.isBlank())throw bad("Invalid "+k); return s;
    }
    private static BigDecimal decimal(Object v) {
        try { if(v==null)throw new NumberFormatException(); BigDecimal n=new BigDecimal(v.toString());
            if(n.precision()>20||Math.abs(n.scale())>8)throw new NumberFormatException(); return n;
        } catch(NumberFormatException e){throw bad("Invalid numeric boundary");}
    }
    private static Integer ageDays(Object value) {
        if (value == null) return null;
        try {
            int days = decimal(value).intValueExact();
            if (days < 0) throw bad("Age days cannot be negative");
            return days;
        } catch (ArithmeticException e) { throw bad("Age requires whole days within the integer range"); }
    }
    private static final class State {
        final List<Object> parameters=new ArrayList<>(); final Set<String> concepts=new TreeSet<>();
        final Map<String,String> classes=new HashMap<>();
        int nodes,leaves; boolean publicCompatible=true;
        final String release;
        State(String release){this.release=release;}
        String node(Map<String,Object> m,int depth) {
            if(depth>3 || ++nodes>100)throw bad("Filter exceeds three nesting levels or 100 nodes");
            keys(m,"and","or","not","condition","event","measurement","age","sex","race","ethnicity");
            var fields=m.entrySet().stream().filter(e->e.getValue()!=null).toList();
            if(fields.size()!=1)throw bad("Exactly one non-null field is required per filter node");
            String key=fields.getFirst().getKey(); Object value=fields.getFirst().getValue();
            if(key.equals("and")||key.equals("or")) {
                if(key.equals("or"))publicCompatible=false;
                if(!(value instanceof List<?> list)||list.isEmpty())throw bad("Boolean groups must be nonempty");
                return "("+String.join(key.equals("and")?" AND ":" OR ",list.stream().map(v->node(object(v),depth+1)).toList())+")";
            }
            if(key.equals("not")){publicCompatible=false;return "NOT ("+node(object(value),depth+1)+")";}
            if(++leaves>20)throw bad("At most 20 criteria are supported");
            if (Set.of("sex", "race", "ethnicity").contains(key)) {
                publicCompatible = false;
                if (!(value instanceof List<?> values) || values.isEmpty() || values.size() > 8)
                    throw bad("Categorical filters require one to eight values");
                var selected = new LinkedHashSet<String>();
                for (Object item : values) {
                    if (!(item instanceof String text) || !SearchEnums.values(key).contains(text))
                        throw bad("Invalid " + key + " value");
                    selected.add(text);
                }
                parameters.addAll(selected);
                String slots = String.join(",", Collections.nCopies(selected.size(), "?"));
                String match = SearchEnums.expression(key, "a." + key) + " IN (" + slots + ")";
                if (key.equals("race")) {
                    match = "EXISTS (SELECT 1 FROM unnest(a.race) AS race_value(value) WHERE "
                        + SearchEnums.expression("race", "race_value.value") + " IN (" + slots + "))";
                }
                return "EXISTS (SELECT 1 FROM hm.participant_attribute a WHERE a.release=p.release AND a.ordinal=p.ordinal AND " + match + ")";
            }
            var leaf=object(value);
            if (key.equals("age")) {
                publicCompatible = false;
                keys(leaf, "gteDays", "ltDays");
                if (leaf.get("gteDays") == null && leaf.get("ltDays") == null) throw bad("Age requires a day boundary");
                Integer lower = ageDays(leaf.get("gteDays"));
                Integer upper = ageDays(leaf.get("ltDays"));
                if (lower != null && upper != null && lower >= upper) throw bad("Invalid age range");
                // Policy numeric_ranges: MIN_ONE_BIN. A range is free-form but at least one age bin wide; an open
                // end may start no later than the open-ended bin. Width comes from the policy's age facet bins.
                var bins = SearchProfileContract.current().ageBins();
                boolean tooNarrow = lower != null && upper != null ? upper - lower < bins.widthDays()
                        : upper != null ? upper < bins.widthDays() : lower > bins.openEndedFromDays();
                if (tooNarrow) throw bad("Age ranges must span at least one " + bins.widthDays() / 365 + "-year bin ("
                        + bins.widthDays() + " days); an open-ended range may start no later than day " + bins.openEndedFromDays());
                String predicate = "a.age_at_index_days IS NOT NULL";
                if (lower != null) { predicate += " AND a.age_at_index_days>=?"; parameters.add(lower); }
                if (upper != null) { predicate += " AND a.age_at_index_days<?"; parameters.add(upper); }
                return "EXISTS (SELECT 1 FROM hm.participant_attribute a WHERE a.release=p.release AND a.ordinal=p.ordinal AND " + predicate + ")";
            }
            String cls=key.equals("condition")?"Condition":key.equals("measurement")?"MeasurementObservation":text(leaf,"sourceClass",null);
            if(!CLASSES.contains(cls==null?"":cls))throw bad("Unsupported event class");
            keys(leaf,"sourceClass","concept","selection","status","relationship","operator","value","upperValue","unit");
            String concept=curie(leaf.get("concept"));concepts.add(concept);
            String previous=classes.putIfAbsent(concept,cls);if(previous!=null&&!previous.equals(cls))throw bad("One concept cannot be used with conflicting classes");
            String selection=text(leaf,"selection","INCLUDE");
            if(!Set.of("INCLUDE","EXCLUDE").contains(selection))throw bad("Invalid selection");
            boolean exclude=selection.equals("EXCLUDE");if(exclude)publicCompatible=false;
            String status=text(leaf,"status","PRESENT");
            if(!Set.of("PRESENT","ABSENT","HISTORICAL","UNKNOWN").contains(status))throw bad("Invalid event status");
            if(exclude && !status.equals("PRESENT"))throw bad("EXCLUDE negates PRESENT evidence; use status ABSENT for an explicit negative record");
            if(!status.equals("PRESENT"))publicCompatible=false;
            String rel=text(leaf,"relationship","ONESELF");
            if(!rel.equals("ONESELF"))publicCompatible=false;
            if(!cls.equals("Condition") && leaf.get("relationship")!=null)throw bad("Relationship applies only to conditions");
            if(cls.equals("Procedure")&&status.equals("HISTORICAL"))throw bad("Procedure has no HISTORICAL status");
            if(cls.equals("MeasurementObservation")&&leaf.get("status")!=null)throw bad("Measurement status is unsupported");
            // The closure subquery names no outer column (release is a parameter), so PostgreSQL evaluates it once as a
            // hashed set. Correlating it to p.release made it run once per event row (245,000 times on one release).
            parameters.add(cls);parameters.add(concept);parameters.add(release);parameters.add(concept);
            String predicate="e.source_class=? AND (e.concept=? OR e.concept IN (SELECT tc.descendant FROM hm.term_closure tc WHERE tc.release=? AND tc.ancestor=?))";
            if(!cls.equals("MeasurementObservation")){parameters.add(status);predicate+=" AND e.status=?";}
            if(cls.equals("Condition")) {
                if(!SearchEnums.relationships().contains(rel))throw bad("Invalid condition relationship");
                parameters.add(rel);predicate+=" AND "+SearchEnums.expression("relationship","e.relationship")+"=?";
            }
            boolean numeric=leaf.get("operator")!=null||leaf.get("value")!=null||leaf.get("unit")!=null||leaf.get("upperValue")!=null;
            if(numeric) {
                if(!cls.equals("MeasurementObservation"))throw bad("Numeric predicates apply only to measurements");
                publicCompatible=false;
                String op=text(leaf,"operator",null),unit=text(leaf,"unit",null);
                if(op==null||unit==null||unit.length()>100)throw bad("Numeric operator, value and exact unit are required");
                BigDecimal v=decimal(leaf.get("value"));
                parameters.add(unit);predicate+=" AND e.unit=? AND (e.value_operator IS NULL OR e.value_operator IN ('EQUAL_TO','OMOP:4172703'))";
                if(op.equals("BETWEEN")) {
                    BigDecimal high=decimal(leaf.get("upperValue"));if(high.compareTo(v)<0)throw bad("Invalid measurement range");
                    parameters.add(v);parameters.add(high);predicate+=" AND e.value_numeric BETWEEN ? AND ?";
                } else {
                    if(leaf.get("upperValue")!=null)throw bad("upperValue requires BETWEEN");
                    String sqlOp=switch(op){case "EQ"->"=";case "GT"->">";case "GTE"->">=";case "LT"->"<";case "LTE"->"<=";default->throw bad("Invalid measurement operator");};
                    parameters.add(v);predicate+=" AND e.value_numeric"+sqlOp+"?";
                }
            } else if(key.equals("measurement")) throw bad("Measurement refinement requires operator, value and unit; use event for availability");
            return (exclude?"NOT ":"")+"EXISTS (SELECT 1 FROM hm.event e WHERE e.release=p.release AND e.ordinal=p.ordinal AND "+predicate+")";
        }
    }
}
