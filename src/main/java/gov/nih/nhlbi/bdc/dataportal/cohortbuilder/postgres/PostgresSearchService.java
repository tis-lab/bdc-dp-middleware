package gov.nih.nhlbi.bdc.dataportal.cohortbuilder.postgres;

import java.sql.*;
import java.util.*;
import java.util.stream.Stream;
import javax.sql.DataSource;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.json.JsonMapper;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import gov.nih.nhlbi.bdc.dataportal.cohortbuilder.shared.ApiException;
import gov.nih.nhlbi.bdc.dataportal.cohortbuilder.summary.SummaryModels.SummaryTerm;
import static gov.nih.nhlbi.bdc.dataportal.cohortbuilder.shared.ApiException.Code.*;

/** Read-only synthetic search. Never falls back across database roles or data backends. */
@Service
@ConditionalOnProperty(prefix="app.pg",name="enabled",havingValue="true")
public class PostgresSearchService {
    private final DataSource published, counting, metadata;
    private final SearchSettings settings;
    private final SearchProfileContract profiles = SearchProfileContract.current();
    private final JsonMapper json=JsonMapper.builder().build();
    private static final List<String> CHECKS=List.of("participant_count","null_status","relationship_unmapped",
        "demography_conflict","baseline_coverage","unit_inconsistent","unit_missing","quantity_value_conflict","enum_value_invalid","public_facets","overview_row");
    public PostgresSearchService(@Qualifier("publicDataSource") DataSource published,
        @Qualifier("countingDataSource") DataSource counting,@Qualifier("metadataPublicDataSource") DataSource metadata,SearchSettings settings) {
        settings.validateEnabledSearch();
        this.published=published;this.counting=counting;this.metadata=metadata;this.settings=settings;
    }
    public Map<String,Object> search(Map<String,Object> input,List<String> requestedFocus,boolean countingRoute) {
        var visualizations = VisualizationSummary.selectors(requestedFocus);
        var selection = visualizations.isEmpty() ? profiles.select(countingRoute, input) : profiles.selectStage(countingRoute, 5);
        final boolean liveRoute = selection.live();
        var filter=SearchFilter.compile(input,settings.release());var focus=visualizations.isEmpty()?SearchFilter.focus(requestedFocus):List.<String>of();
        // Policy stage 1 stigmatizing_terms: SHOWN_NOT_FILTERABLE for the public and authenticated tiers. Such a
        // term may be listed by search but not used as a criterion or focus. Descendants reached through the
        // term closure are not expanded here; the list must name every concept to be blocked.
        for(String concept:Stream.concat(filter.concepts().stream(),focus.stream()).toList())
            if(settings.stigmatizingTerms().contains(concept))throw new ApiException(BAD_USER_INPUT,"This concept cannot be used as a filter or focus");
        if(!liveRoute&&filter.publicTerms()==null)throw new ApiException(BAD_USER_INPUT,"Open search supports only zero, one or two included terms joined by AND; use the DP-Core authenticated route for refinement");
        Map<String,Object> response=transaction(liveRoute?counting:published,liveRoute?"api_counting":"api_public",c->
                !visualizations.isEmpty()?visualize(c,filter,visualizations):liveRoute?live(c,filter,focus):published(c,filter,focus));
        // Compatibility shaping happens after disclosure, never before population comparisons.
        if (settings.syntheticOmitUnmappedSummaries()) SyntheticSummaryCompatibility.omitUnmapped(response);
        enrich(response,filter.concepts(),focus,filter.classes());
        var normalized = normalizeResponse(response);
        // Last disclosure step: invalid output is never returned, even for a small GraphQL selection.
        profiles.validate(normalized, selection);
        return normalized;
    }
    @SuppressWarnings("unchecked") private static Map<String,Object> normalizeResponse(Map<String,Object> response) { return (Map<String,Object>) normalize(response, ""); }
    private static Object normalize(Object value,String field) {
        if(value instanceof Map<?,?> map){Map<String,Object> result=new LinkedHashMap<>();map.forEach((k,v)->result.put(k.toString(),normalize(v,k.toString())));return result;}
        if(value instanceof List<?> list)return list.stream().map(v->normalize(v,field)).toList();
        if(value instanceof String s && field.equals("observation_type")) return SearchProfileContract.observationType(s);
        if(value instanceof Number n && (field.endsWith("_count")||field.equals("min_count")))return new java.math.BigDecimal(n.toString()).toBigIntegerExact();
        if(value instanceof Number n && (field.equals("bin_low")||field.equals("bin_high")))return new java.math.BigDecimal(n.toString());
        return value;
    }
    private Map<String,Object> base(List<String> focus) {
        Map<String,Object> response=new LinkedHashMap<>();
        response.put("release",settings.release());response.put("focus",focus);response.put("filter",List.of());
        response.put("min_count",profiles.minCount());response.put("terms",Map.of());response.put("relations",List.of());
        response.put("research_studies",List.of());response.put("studies",List.of());response.put("summary",Map.of());return response;
    }
    private Map<String,Object> published(Connection c,SearchFilter.Compiled filter,List<String> focus)throws SQLException {
        Map<String,Object> response=base(focus);boolean[] found={false};
        Array terms=c.createArrayOf("text",filter.publicTerms().toArray(String[]::new));
        try {
            rows(c,"SELECT total_status,total_count,listed_studies,suppressed_study_count,facets::text FROM hm.public_summary WHERE release=? AND filter_terms=?",
                List.of(settings.release(),terms),r->{
                    found[0]=true;response.put("count_mode","OBFUSCATED");response.put("count_status",r.getString(1));
                    Object n=r.getObject(2);if(n!=null)response.put("participant_count",n);
                    response.put("studies",strings(r.getArray(3)).stream().map(id->Map.of("research_study",id,"count_status","LISTED")).toList());
                    response.put("suppressed_study_count",r.getInt(4));
                    try {
                        Map<String,Object> facets=json.readValue(r.getString(5),new TypeReference<>(){});
                        validatePublic(facets,0);
                        omitWithheldUnknownEthnicity(facets);
                        // The stored age field is labeled index age while sourced from baseline age.
                        // Do not silently export that semantic mismatch. Index-age refinement uses the DDL field on /auth; published bins are not reinterpreted.
                        facets.remove("participants");response.put("summary",facets);
                    } catch(java.io.IOException e){throw invalid("Invalid published facets JSON");}
                });
        } finally {terms.free();}
        if(!found[0])throw unavailable("No published summary exists for this release/filter; no live fallback is permitted");
        return response;
    }
    /** Older synthetic publishers emitted UNKNOWN, which is not an EthnicityEnum value.
     * Omit only its already-withheld label; never recalculate counts or suppression here.
     */
    private static void omitWithheldUnknownEthnicity(Map<String,Object> facets) {
        if (!(facets.get("demographics") instanceof List<?> summaries)) return;
        for (Object summary : summaries) {
            if (!(summary instanceof Map<?,?> demographic)
                    || !"ethnicity".equals(demographic.get("summarized_slot"))
                    || !(demographic.get("values") instanceof List<?> values)) continue;
            values.removeIf(value -> value instanceof Map<?,?> entry
                    && "UNKNOWN".equals(entry.get("ethnicity"))
                    && "WITHHELD".equals(entry.get("count_status"))
                    && "OBFUSCATED".equals(entry.get("count_mode"))
                    && "ethnicity".equals(entry.get("summarized_slot"))
                    && entry.get("id") instanceof String id && !id.isBlank()
                    && entry.keySet().equals(Set.of("id", "ethnicity", "summarized_slot", "count_mode", "count_status")));
        }
    }
    private static final Set<String> PUBLIC_KEYS=Set.of("participants","demographics","conditions","procedures","drug_exposures","measurements",
        "id","summarized_slot","participant_count","count_mode","count_status","sex","race","ethnicity","bin_low","bin_high","bin_unit",
        "condition_concept","condition_status","relationship_to_participant","procedure_concept","procedure_status","drug_concept","exposure_status","observation_type","values");
    private static void validatePublic(Object value,int depth) {
        if(depth>8)throw invalid("Published facets exceed nesting limit");
        if(value instanceof Map<?,?> map) {
            for(var key:map.keySet())if(!(key instanceof String)||!PUBLIC_KEYS.contains(key))throw invalid("Unsupported field in published summary");
            if(map.containsKey("count_status")) {
                String state=String.valueOf(map.get("count_status"));
                if(!Set.of("REPORTED","BELOW_MIN_COUNT","WITHHELD").contains(state)||!"OBFUSCATED".equals(map.get("count_mode")))throw invalid("Invalid public count disclosure");
                if(state.equals("REPORTED") == (map.get("participant_count") == null))throw invalid("Published count/status mismatch");
            }
            for(Object child:map.values())validatePublic(child,depth+1);
        }else if(value instanceof List<?> list)for(Object child:list)validatePublic(child,depth+1);
    }
    private Map<String,Object> visualize(Connection c, SearchFilter.Compiled filter, Set<String> selectors) throws SQLException {
        checkRelease(c);
        return new VisualizationSummary(settings).build(c, filter, selectors);
    }
    private void checkRelease(Connection c) throws SQLException {
        Set<String> passed=new HashSet<>();
        rows(c,"SELECT check_name,passed FROM hm.release_check WHERE release=?",List.of(settings.release()),r->{
            if(!r.getBoolean(2))throw unavailable("Release has failed validation checks");passed.add(r.getString(1));});
        if(!passed.containsAll(CHECKS))throw unavailable("Release validation is incomplete");
    }
    private Map<String,Object> live(Connection c,SearchFilter.Compiled filter,List<String> focus)throws SQLException {
        checkRelease(c);
        String cohort="WITH selected AS (SELECT p.release,p.ordinal,p.research_study_id FROM hm.participant_ordinal p WHERE p.release=? AND "+filter.sql()+") ";
        List<Object> params=new ArrayList<>();params.add(settings.release());params.addAll(filter.parameters());
        BitSet all=new BitSet();Map<String,BitSet> studies=new TreeMap<>();
        rows(c,cohort+"SELECT ordinal,research_study_id FROM selected ORDER BY ordinal LIMIT "+(settings.maxParticipants()+1),params,r->{
            int ordinal=r.getInt(1); if(ordinal<0||ordinal>10000000)throw invalid("Synthetic ordinal exceeds supported bound");
            all.set(ordinal);studies.computeIfAbsent(r.getString(2),id->new BitSet()).set(ordinal);
            if(all.cardinality()>settings.maxParticipants())throw invalid("Synthetic cohort exceeds configured participant limit");
        });
        // Membership is already bounded and read in this repeatable-read transaction.
        // Reuse it instead of re-running the user's filter for every distribution.
        cohort = SelectedCohort.SQL;
        params = SelectedCohort.parameters(settings.release(), all);
        List<Cell> cells=new ArrayList<>();
        for(String slot:List.of("sex","race","ethnicity")) {
            String expression=SearchEnums.expression(slot,slot.equals("race")?"v.value":"a."+slot);
            String lateral=slot.equals("race")?" CROSS JOIN LATERAL unnest(a.race) v(value) ":" ";
            BitSet recorded=new BitSet();List<Cell> values=new ArrayList<>();
            rows(c,cohort+"SELECT "+expression+" AS value,array_agg(DISTINCT s.ordinal ORDER BY s.ordinal) members FROM selected s JOIN hm.participant_attribute a ON a.release=s.release AND a.ordinal=s.ordinal"+lateral+
                "WHERE "+expression+" IS NOT NULL GROUP BY "+expression+" ORDER BY value",params,r->{
                    String value=r.getString(1);BitSet members=members(r.getArray(2));recorded.or(members);
                    Map<String,Object> fields=new LinkedHashMap<>();fields.put("summarized_slot",slot);fields.put(slot,slot.equals("race")?List.of(value):value);
                    values.add(new Cell("demographics",id("demography",slot,value),fields,members,List.of()));
                });
            if(!values.isEmpty())cells.add(new Cell("demographics",id("demography",slot),Map.of("summarized_slot",slot),recorded,values));
        }
        // Focus is applied after suppression (below), so the disclosure decision for a cell never depends on
        // whether the caller asked for focus. max-cells therefore bounds the whole facet set, not the focused part.
        Map<String,Cell> roots=new LinkedHashMap<>();int[] facetRows={0};
        rows(c,cohort+"SELECT e.source_class,e.concept,e.status,"+SearchEnums.expression("relationship","e.relationship")+" AS relationship,array_agg(DISTINCT s.ordinal ORDER BY s.ordinal) members "
            +"FROM selected s JOIN hm.event e ON e.release=s.release AND e.ordinal=s.ordinal WHERE e.concept<>'N/A' AND e.source_class IN ('Condition','Procedure','DrugExposure','MeasurementObservation')"
            +" GROUP BY e.source_class,e.concept,e.status,"+SearchEnums.expression("relationship","e.relationship")+" ORDER BY e.source_class,e.concept,e.status,relationship LIMIT "+(settings.maxCells()+1),params,r->{
                if(++facetRows[0]>settings.maxCells())throw invalid("Synthetic facet limit exceeded; narrow the query");
                String cls=r.getString(1),concept=r.getString(2),status=r.getString(3),relationship=r.getString(4);
                String facet=switch(cls){case "Condition"->"conditions";case "Procedure"->"procedures";case "DrugExposure"->"drug_exposures";default->"measurements";};
                String field=switch(cls){case "Condition"->"condition_concept";case "Procedure"->"procedure_concept";case "DrugExposure"->"drug_concept";default->"observation_type";};
                BitSet members=members(r.getArray(5));String key=cls+"|"+concept+(cls.equals("DrugExposure")?"|"+status:"");
                Map<String,Object> rootFields = new LinkedHashMap<>();
                rootFields.put(field, concept);
                if (cls.equals("DrugExposure")) rootFields.put("exposure_status", status);
                String rootId = cls.equals("DrugExposure") ? id(cls,concept,status) : id(cls,concept);
                Cell root=roots.computeIfAbsent(key,k->new Cell(facet,rootId,rootFields,new BitSet(),new ArrayList<>()));
                root.members.or(members);
                if(cls.equals("Condition")||cls.equals("Procedure")) {
                    Map<String,Object> fields=new LinkedHashMap<>();fields.put(field,concept);fields.put(cls.equals("Condition")?"condition_status":"procedure_status",status);
                    if(cls.equals("Condition"))fields.put("relationship_to_participant",relationship);
                    root.children.add(new Cell(facet,id(cls,concept,status,relationship),fields,members,List.of()));
                }
                if(roots.size()+roots.values().stream().mapToInt(v->v.children.size()).sum()>settings.maxCells())throw invalid("Synthetic facet limit exceeded; narrow the query");
            });
        cells.addAll(roots.values());
        List<BitSet> populations=new ArrayList<>();populations.add(all);
        for(Cell cell:cells){populations.add(cell.members);cell.children.forEach(v->populations.add(v.members));}
        // Parent/part groups for complementary suppression. A demographic facet sits under the whole cohort,
        // so its implied "not recorded" part (cohort minus the values shown) is protected as well.
        List<DemoDisclosure.Group> groups=new ArrayList<>();
        for(Cell cell:cells) if(!cell.children.isEmpty()) {
            List<BitSet> parts=cell.children.stream().map(child->child.members).toList();
            groups.add(new DemoDisclosure.Group(cell.members,parts));
            if(cell.facet.equals("demographics")){
                groups.add(new DemoDisclosure.Group(all,List.of(cell.members)));
                groups.add(new DemoDisclosure.Group(all,parts));
            }
        }
        var released=new DemoDisclosure(settings.release(),settings.noiseKey()).release(populations,groups);
        Map<String,Object> response=base(focus);response.putAll(released.get(all));
        response.put("studies",studies.entrySet().stream().filter(e->e.getValue().cardinality()>=profiles.minCount())
            .map(e->Map.of("research_study",e.getKey(),"count_status","LISTED")).toList());
        response.put("suppressed_study_count",studies.values().stream().filter(v->v.cardinality()<profiles.minCount()).count());
        Map<String,List<Map<String,Object>>> facets=new LinkedHashMap<>();
        if("REPORTED".equals(response.get("count_status")))for(Cell cell:cells)if(cell.inFocus(focus))facets.computeIfAbsent(cell.facet,k->new ArrayList<>()).add(cell.render(released));
        response.put("summary",facets);return response;
    }
    @SuppressWarnings("unchecked") private void enrich(Map<String,Object> response,Set<String> filterConcepts,List<String> focus,Map<String,String> expectedClasses) {
        Set<String> concepts=new TreeSet<>(filterConcepts);concepts.addAll(focus);collectConcepts(response.get("summary"),concepts);
        transaction(metadata,"api_public",c->{
            String[] status={null};rows(c,"SELECT status FROM catalog.release WHERE release=?",List.of(settings.release()),r->status[0]=r.getString(1));
            if(status[0]==null)throw unavailable("Configured release is missing from metadata");
            requireServable(status[0]);
            // Synthetic mode deliberately does not represent loading metadata as a governed active release.
            Map<String,SummaryTerm> terms=new TreeMap<>();
            for(String curie:concepts)terms.put(curie,new SummaryTerm(curie,null,null,List.of()));
            if(!concepts.isEmpty()) {
                Array values=c.createArrayOf("text",concepts.toArray(String[]::new));
                try{rows(c,"SELECT curie,label,ontology,bdchm_class FROM catalog.term WHERE release=? AND curie=ANY(?)",List.of(settings.release(),values),r->{
                    String expected=expectedClasses.get(r.getString(1));if(expected!=null&&!expected.equals(r.getString(4)))throw new ApiException(BAD_USER_INPUT,"Concept class does not match the catalog");
                    terms.put(r.getString(1),new SummaryTerm(r.getString(1),r.getString(2),r.getString(3),List.of()));});}finally{values.free();}
            }
            response.put("terms",terms);
            List<Map<String,Object>> listed=(List<Map<String,Object>>)response.get("studies");
            List<Map<String,Object>> descriptions=new ArrayList<>();
            if(!listed.isEmpty()) {
                Array ids=c.createArrayOf("text",listed.stream().map(s->s.get("research_study")).toArray());
                try{rows(c,"SELECT research_study_id,title FROM catalog.study WHERE release=? AND research_study_id=ANY(?) ORDER BY research_study_id",List.of(settings.release(),ids),r->{
                    Map<String,Object> study=new LinkedHashMap<>();study.put("id",r.getString(1));if(r.getString(2)!=null)study.put("name",r.getString(2));study.put("principal_investigator",List.of());descriptions.add(study);
                });}finally{ids.free();}
            }
            // catalog.study supplies a title, not all mandatory BDCHM ResearchStudy fields.
            // Preserve labels on listed studies; omit incomplete ResearchStudy objects.
            Map<String,Object> names = new HashMap<>();
            descriptions.forEach(d -> { if(d.containsKey("name")) names.put(d.get("id").toString(),d.get("name")); });
            response.put("studies", listed.stream().map(s -> {
                var entry = new LinkedHashMap<String,Object>(s);
                if(names.containsKey(s.get("research_study"))) entry.put("name",names.get(s.get("research_study")));
                return entry;
            }).toList());
            response.remove("research_studies");return null;
        });
    }
    /** Policy: public and authenticated users query the active release only; a retired release serves nobody here. */
    static void requireServable(String releaseStatus) {
        if("retired".equals(releaseStatus))throw unavailable("Configured release is retired; only the active release can be queried");
    }
    private static void collectConcepts(Object v,Set<String> into) {
        if(v instanceof Map<?,?> m){for(String field:List.of("condition_concept","procedure_concept","drug_concept","observation_type"))if(m.get(field) instanceof String s)into.add(s);m.values().forEach(child->collectConcepts(child,into));}
        else if(v instanceof List<?> l)l.forEach(child->collectConcepts(child,into));
    }
    private static List<String> strings(Array a)throws SQLException {try{return Arrays.asList((String[])a.getArray());}finally{a.free();}}
    private static BitSet members(Array a)throws SQLException {
        BitSet result=new BitSet();try{for(Object v:(Object[])a.getArray()){int n=((Number)v).intValue();if(n<0||n>10000000)throw invalid("Invalid ordinal");result.set(n);}}finally{a.free();}return result;
    }
    private static String id(String... parts){return "urn:bdc:summary:"+UUID.nameUUIDFromBytes(String.join("|",Arrays.stream(parts).map(s->s==null?"":s).toList()).getBytes(java.nio.charset.StandardCharsets.UTF_8));}
    private record Cell(String facet,String id,Map<String,Object> fields,BitSet members,List<Cell> children) {
        /** Demographic cells always show; event cells show when no focus is given or their concept is focused. */
        boolean inFocus(List<String> focus){
            if(focus.isEmpty()||facet.equals("demographics"))return true;
            for(String field:List.of("condition_concept","procedure_concept","drug_concept","observation_type"))
                if(fields.get(field) instanceof String concept&&focus.contains(concept))return true;
            return false;
        }
        Map<String,Object> render(Map<BitSet,Map<String,Object>> released){Map<String,Object> result=new LinkedHashMap<>(fields);result.values().removeIf(Objects::isNull);result.put("id",id);result.putAll(released.get(members));
            if(!children.isEmpty())result.put("values",children.stream().map(c->c.render(released)).toList());return result;}
    }
    @FunctionalInterface private interface Row {void accept(ResultSet row)throws SQLException;}
    @FunctionalInterface private interface Work<T>{T run(Connection c)throws SQLException;}
    private void rows(Connection c,String sql,List<Object> args,Row consumer)throws SQLException {
        try(PreparedStatement q=c.prepareStatement(sql)){q.setQueryTimeout(30);for(int i=0;i<args.size();i++)q.setObject(i+1,args.get(i));
            try(ResultSet r=q.executeQuery()){while(r.next())consumer.accept(r);}}
    }
    private <T>T transaction(DataSource ds,String role,Work<T> work) {
        try(Connection c=ds.getConnection()) {
            c.setReadOnly(true);c.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);c.setAutoCommit(false);
            try {
                try(Statement s=c.createStatement()){s.execute(setRoleSql(role));s.execute(statementTimeoutSql(role));}
                T result=work.run(c);c.commit();return result;
            }catch(SQLException|RuntimeException e){try{c.rollback();}catch(SQLException rollback){e.addSuppressed(rollback);}throw e;}
        }catch(SQLException e){throw new ApiException("57014".equals(e.getSQLState())?UPSTREAM_TIMEOUT:UPSTREAM_UNAVAILABLE,"PostgreSQL search failed; check connectivity, grants and release readiness");}
    }
    /** Only the two fixed roles exist; each statement is a literal, so no value is ever formatted into SQL. */
    private static String setRoleSql(String role) {
        return switch(role){case "api_public"->"SET LOCAL ROLE api_public";case "api_counting"->"SET LOCAL ROLE api_counting";
            default->throw new IllegalArgumentException("Unknown database role");};
    }
    private static String statementTimeoutSql(String role) {
        return switch(role){case "api_public"->"SET LOCAL statement_timeout = '2s'";case "api_counting"->"SET LOCAL statement_timeout = '30s'";
            default->throw new IllegalArgumentException("Unknown database role");};
    }
    private static ApiException invalid(String s){return new ApiException(UPSTREAM_INVALID_RESPONSE,s);}
    private static ApiException unavailable(String s){return new ApiException(UPSTREAM_UNAVAILABLE,s);}
}
