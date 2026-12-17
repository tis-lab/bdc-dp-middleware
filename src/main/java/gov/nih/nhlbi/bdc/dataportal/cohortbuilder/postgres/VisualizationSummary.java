package gov.nih.nhlbi.bdc.dataportal.cohortbuilder.postgres;

import gov.nih.nhlbi.bdc.dataportal.cohortbuilder.shared.ApiException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.util.*;
import static gov.nih.nhlbi.bdc.dataportal.cohortbuilder.shared.ApiException.Code.*;

/** Fixed MVP charts over the selected cohort. All counts use the existing disclosure engine. */
final class VisualizationSummary {
    static final Set<String> SELECTORS = Set.of("condition-top-20", "procedure-top-20", "diabetes-labs");
    private static final int TOP = 20;
    // Schema meanings define aliases; no unit conversion or clinical equivalence is inferred here.
    private static final Set<String> LAB_TYPES = Set.of("GLUCOSE_IN_BLOOD", "FAST_GLUC_BLD", "HEMO_A1C",
            "BP_SYSTOLIC", "BP_DIASTOLIC", "EGFR", "ALBUMIN_IN_URINE", "ALBUMIN_CREATININE");
    private final SearchSettings settings;
    private final List<Node> nodes = new ArrayList<>();
    private final Map<StudyGroup, BitSet> consentGroups = new TreeMap<>();
    private final List<BitSet> populations = new ArrayList<>();
    private final List<DemoDisclosure.Group> remainders = new ArrayList<>();
    private int populationCount;

    VisualizationSummary(SearchSettings settings) { this.settings = settings; }

    static Set<String> selectors(List<String> focus) {
        if (focus == null || focus.stream().noneMatch(SELECTORS::contains)) return Set.of();
        if (focus.size() > SELECTORS.size() || !SELECTORS.containsAll(focus))
            throw new ApiException(BAD_USER_INPUT, "Use only visualization selectors together; do not mix them with concept focus");
        return Set.copyOf(focus);
    }

    Map<String,Object> build(Connection c, SearchFilter.Compiled filter, Set<String> selectors) throws SQLException {
        // The only SQL text built at run time is the filter fragment, which SearchFilter assembles from constants
        // and '?' markers. Every other runtime value (limits, concept lists, role aliases) is a bound parameter.
        String cohort = "WITH selected AS MATERIALIZED (SELECT p.release,p.ordinal,p.research_study_id,p.consent_group "
                + "FROM hm.participant_ordinal p WHERE p.release=? AND " + filter.sql() + ")";
        List<Object> args = new ArrayList<>(); args.add(settings.release()); args.addAll(filter.parameters());
        BitSet all = new BitSet();
        query(c, cohort + " SELECT ordinal,research_study_id,consent_group FROM selected ORDER BY ordinal LIMIT ?",
                with(args, (long) settings.maxParticipants() + 1), r -> {
            int ordinal = r.getInt(1);
            if (ordinal < 0 || ordinal > 10000000) throw invalid("Synthetic ordinal exceeds supported bound");
            if (r.getString(2) == null || r.getString(3) == null || r.getString(3).isBlank())
                throw invalid("Visualization requires study and consent-group membership");
            all.set(ordinal);
            if (all.cardinality() > settings.maxParticipants()) throw invalid("Synthetic cohort exceeds configured participant limit");
            consentGroups.computeIfAbsent(new StudyGroup(r.getString(2),r.getString(3)), k -> new BitSet()).set(ordinal);
        });
        // The study/consent membership above remains authoritative for disclosure.
        // Chart queries need only the selected ordinals, not another filter evaluation.
        cohort = SelectedCohort.SQL;
        args = SelectedCohort.parameters(settings.release(), all);
        Node total = new Node("", Map.of(), all, List.of());
        // Build all fixed slices before disclosure. Selecting a chart never changes suppression.
        categorical(c, cohort, args);
        measurements(c, cohort, args);
        register(total);
        for (Node node : nodes) register(node);
        for (Node node : nodes) addRemainders(total, List.of(node));
        for (String facet : List.of("conditions","procedures"))
            addRemainders(total,nodes.stream().filter(n->n.facet.equals(facet)).toList());
        var disclosure = new DemoDisclosure(settings.release(), settings.noiseKey());
        var released = disclosure.release(populations, remainders);
        // A top-N projection also leaves an implicit remainder. Protect that remainder before releasing
        // the chart; repeat if protection changes which concepts are eligible for the ranking.
        Set<List<Node>> checked = new HashSet<>();
        for (int iteration=0; ; iteration++) {
            boolean added=false;
            for (String facet : List.of("conditions","procedures")) {
                List<Node> shown=rankedNodes(facet,released);
                if(checked.add(shown)){addRemainders(total,shown);added=true;}
            }
            if(!added)break;
            if(iteration>nodes.size()+1)throw invalid("Visualization disclosure did not converge");
            released=disclosure.release(populations,remainders);
        }
        final var counts = released;
        Map<String,Object> response = new LinkedHashMap<>();
        response.put("release",settings.release());
        response.put("min_count",SearchProfileContract.current().minCount());
        response.putAll(released.get(all));
        response.put("studies", contributions(total,released));
        Map<String,Object> facets = new LinkedHashMap<>();
        if ("REPORTED".equals(response.get("count_status"))) {
            if (selectors.contains("condition-top-20")) facets.put("conditions", ranked("conditions",released));
            if (selectors.contains("procedure-top-20")) facets.put("procedures", ranked("procedures",released));
            if (selectors.contains("diabetes-labs")) facets.put("measurements",nodes.stream()
                    .filter(n -> n.facet.equals("measurements")).filter(n -> reported(n,counts))
                    .map(n -> render(n,counts)).toList());
        }
        response.put("summary",facets);
        // focus in the model describes concepts, not UI selector names. The service enriches these terms.
        response.put("focus", List.of());
        return response;
    }

    private void categorical(Connection c, String cohort, List<Object> args) throws SQLException {
        int[] count={0};
        String[] oneself = SearchEnums.storedValues("relationship","ONESELF");
        query(c,cohort + " SELECT e.source_class,e.concept,array_agg(DISTINCT s.ordinal ORDER BY s.ordinal) "
                + "FROM selected s JOIN hm.event e ON e.release=s.release AND e.ordinal=s.ordinal "
                + "WHERE e.concept<>'N/A' AND e.status='PRESENT' AND "
                + "(e.source_class='Procedure' OR (e.source_class='Condition' AND e.relationship=ANY(?))) "
                + "GROUP BY e.source_class,e.concept ORDER BY e.source_class,e.concept LIMIT ?",
                with(args, oneself, (long) settings.maxCells() + 1),r -> {
            if(++count[0]>settings.maxCells())throw invalid("Visualization cell limit exceeded");
            String cls=r.getString(1),concept=r.getString(2);
            if (settings.stigmatizingTerms().contains(concept)) return;
            String facet=cls.equals("Condition")?"conditions":"procedures";
            Map<String,Object> fields=new LinkedHashMap<>();
            fields.put(cls.equals("Condition")?"condition_concept":"procedure_concept",concept);
            fields.put(cls.equals("Condition")?"condition_status":"procedure_status","PRESENT");
            if(cls.equals("Condition"))fields.put("relationship_to_participant","ONESELF");
            nodes.add(new Node(facet,fields,members(r.getArray(3)),List.of()));
            if(nodes.size()>settings.maxCells())throw invalid("Visualization cell limit exceeded");
        });
    }

    private void measurements(Connection c, String cohort, List<Object> args) throws SQLException {
        List<String> concepts=new ArrayList<>();
        SearchProfileContract.resource("observation-types.json").fields().forEachRemaining(entry -> {
            if(LAB_TYPES.contains(entry.getValue().asText()) && !settings.stigmatizingTerms().contains(entry.getKey())) concepts.add(entry.getKey());
        });
        Collections.sort(concepts);
        // Distribution rule (meeting decision): the quartile cuts come from every usable reading of the cohort,
        // not one value per participant. The released count of a bin is the number of participants with at least
        // one reading in it. A participant with readings in several bins is counted in each of them, and several
        // readings in one bin count once, so the bins can add up to more than the participants. Only readings
        // that are exact (no operator, or EQUAL_TO), finite, numeric and carrying a unit can place a participant.
        String sql=cohort + ", readings AS (SELECT e.ordinal,e.concept,e.unit,e.value_numeric "
                + "FROM selected s JOIN hm.event e ON e.release=s.release AND e.ordinal=s.ordinal "
                + "WHERE e.source_class='MeasurementObservation' AND e.concept=ANY(?) "
                + "AND e.value_numeric IS NOT NULL AND e.value_numeric::text NOT IN ('NaN','Infinity','-Infinity') "
                + "AND e.unit IS NOT NULL AND btrim(e.unit)<>'' "
                + "AND (e.value_operator IS NULL OR e.value_operator IN ('EQUAL_TO','OMOP:4172703'))) "
                + "SELECT ordinal,concept,unit,value_numeric FROM readings ORDER BY concept,unit,value_numeric,ordinal LIMIT ?";
        List<Object> params=with(args, concepts.toArray(String[]::new), (long) settings.maxParticipants() * 32 + 1);
        Map<MeasureKey,List<Value>> measurements=new TreeMap<>();int[] rowCount={0};
        query(c,sql,params,r -> {
            if(++rowCount[0]>(long)settings.maxParticipants()*32)throw invalid("Visualization measurement limit exceeded");
            measurements.computeIfAbsent(new MeasureKey(r.getString(2),r.getString(3)),k->new ArrayList<>())
                    .add(new Value(r.getInt(1),r.getBigDecimal(4)));
        });
        for(var entry:measurements.entrySet()) {
            List<Value> values=entry.getValue();values.sort(Comparator.comparing(Value::number));
            BitSet members=new BitSet();values.forEach(v->members.set(v.ordinal));
            Map<String,Object> fields=Map.of("observation_type",entry.getKey().concept,"bin_unit",entry.getKey().unit);
            List<BigDecimal> cuts=cuts(values.stream().map(Value::number).toList());
            List<Node> bins=new ArrayList<>();
            for(int i=0;i<=cuts.size();i++) {
                BigDecimal low=i==0?null:cuts.get(i-1),high=i==cuts.size()?null:cuts.get(i);
                Map<String,Object> bin=new LinkedHashMap<>(fields);
                if(low!=null)bin.put("bin_low",low);if(high!=null)bin.put("bin_high",high);
                BitSet part=new BitSet();for(Value v:values)
                    if((low==null||v.number.compareTo(low)>=0)&&(high==null||v.number.compareTo(high)<0))part.set(v.ordinal);
                if(!part.isEmpty())bins.add(new Node("measurements",bin,part,List.of()));
            }
            nodes.add(new Node("measurements",fields,members,bins));
        }
    }

    /**
     * Linear percentile interpolation over every reading (one entry per reading, so a participant with several
     * readings weighs in several times). Ties stay together; open tails avoid publishing sample extrema.
     */
    static List<BigDecimal> cuts(List<BigDecimal> sorted) {
        if(sorted.isEmpty())return List.of();
        TreeSet<BigDecimal> cuts=new TreeSet<>();
        for(int quartile=1;quartile<=3;quartile++) {
            BigDecimal index=BigDecimal.valueOf(sorted.size()-1L).multiply(BigDecimal.valueOf(quartile)).divide(BigDecimal.valueOf(4));
            int lower=index.intValue();BigDecimal fraction=index.subtract(BigDecimal.valueOf(lower));
            BigDecimal cut=sorted.get(lower).add(sorted.get(Math.min(lower+1,sorted.size()-1)).subtract(sorted.get(lower)).multiply(fraction));
            if(cut.compareTo(sorted.getFirst())>0 && cut.compareTo(sorted.getLast())<0)cuts.add(cut.stripTrailingZeros());
        }
        return List.copyOf(cuts);
    }

    private void register(Node node) {
        addPopulation(node.members);
        for(var group:consentGroups.entrySet()) {
            BitSet part=(BitSet)node.members.clone();part.and(group.getValue());
            if(!part.isEmpty()){node.parts.put(group.getKey(),part);addPopulation(part);}
        }
        remainders.add(new DemoDisclosure.Group(node.members,new ArrayList<>(node.parts.values())));
        for(Node child:node.children)register(child);
        if(!node.children.isEmpty())addRemainders(node,node.children);
    }
    private void addPopulation(BitSet members) {
        if(++populationCount>settings.maxCells())throw invalid("Visualization cell limit exceeded; narrow the cohort");
        populations.add(members);
    }
    private void addRemainders(Node parent,List<Node> children) {
        remainders.add(new DemoDisclosure.Group(parent.members,children.stream().map(n->n.members).toList()));
        for(var part:parent.parts.entrySet())remainders.add(new DemoDisclosure.Group(part.getValue(),children.stream()
                .map(n->n.parts.get(part.getKey())).filter(Objects::nonNull).toList()));
    }
    private List<Map<String,Object>> ranked(String facet,Map<BitSet,Map<String,Object>> released) {
        return rankedNodes(facet,released).stream().map(n->render(n,released)).toList();
    }
    private List<Node> rankedNodes(String facet,Map<BitSet,Map<String,Object>> released) {
        // Rank only releasable, noisy counts. Neither ordering nor membership exposes a hidden exact count.
        return nodes.stream().filter(n->n.facet.equals(facet)).filter(n->reported(n,released))
                .sorted(Comparator.<Node>comparingLong(n->((Number)released.get(n.members).get("participant_count")).longValue())
                        .reversed().thenComparing(n->new TreeMap<>(n.fields).toString()))
                .limit(TOP).toList();
    }
    private static boolean reported(Node n,Map<BitSet,Map<String,Object>> released) {
        return "REPORTED".equals(released.get(n.members).get("count_status"));
    }
    private Map<String,Object> render(Node node,Map<BitSet,Map<String,Object>> released) {
        Map<String,Object> result=new LinkedHashMap<>(node.fields);
        result.put("id","urn:bdc:summary:"+UUID.nameUUIDFromBytes((settings.release()+"|visualization|"+node.facet+"|"+new TreeMap<>(node.fields)).getBytes(StandardCharsets.UTF_8)));
        result.putAll(released.get(node.members));result.put("studies",contributions(node,released));
        if(!node.children.isEmpty()) {
            // Bin geometry is data-derived. Do not publish the geometry of protected bins.
            if(node.children.stream().allMatch(n->reported(n,released)))result.put("values",node.children.stream().map(n->render(n,released)).toList());
        }
        return result;
    }
    private List<Map<String,Object>> contributions(Node node,Map<BitSet,Map<String,Object>> released) {
        return node.parts.entrySet().stream().map(e->{
            Map<String,Object> result=new LinkedHashMap<>();result.put("research_study",e.getKey().study);
            result.put("consent_group",e.getKey().consent);result.putAll(released.get(e.getValue()));return result;
        }).toList();
    }
    private record StudyGroup(String study,String consent) implements Comparable<StudyGroup> {
        public int compareTo(StudyGroup b){int c=study.compareTo(b.study);return c==0?consent.compareTo(b.consent):c;}
    }
    private record MeasureKey(String concept,String unit) implements Comparable<MeasureKey> {
        public int compareTo(MeasureKey b){int c=concept.compareTo(b.concept);return c==0?unit.compareTo(b.unit):c;}
    }
    private record Value(int ordinal,BigDecimal number) {}
    private static final class Node {
        final String facet;final Map<String,Object> fields;final BitSet members;final List<Node> children;
        final Map<StudyGroup,BitSet> parts=new TreeMap<>();
        Node(String facet,Map<String,Object> fields,BitSet members,List<Node> children){this.facet=facet;this.fields=fields;this.members=members;this.children=children;}
    }
    private static BitSet members(Array array)throws SQLException {
        try{BitSet result=new BitSet();for(Object v:(Object[])array.getArray())result.set(((Number)v).intValue());return result;}finally{array.free();}
    }
    /** The shared parameters followed by the extra ones, in the order their markers appear in the SQL. */
    private static List<Object> with(List<Object> base, Object... extra) {
        List<Object> all = new ArrayList<>(base);
        all.addAll(Arrays.asList(extra));
        return all;
    }
    private interface Row {void accept(ResultSet r)throws SQLException;}
    private static void query(Connection c,String sql,List<Object> args,Row row)throws SQLException {
        try(PreparedStatement q=c.prepareStatement(sql)){q.setQueryTimeout(30);for(int i=0;i<args.size();i++)q.setObject(i+1,args.get(i));
            try(ResultSet r=q.executeQuery()){while(r.next())row.accept(r);}}
    }
    private static ApiException invalid(String message){return new ApiException(UPSTREAM_INVALID_RESPONSE,message);}
}
