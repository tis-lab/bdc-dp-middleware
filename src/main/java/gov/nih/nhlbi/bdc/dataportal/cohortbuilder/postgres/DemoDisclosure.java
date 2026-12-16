package gov.nih.nhlbi.bdc.dataportal.cohortbuilder.postgres;
import java.nio.charset.StandardCharsets;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Synthetic demonstration only: no cross-request/account policy certification. */
public final class DemoDisclosure {
    private final SearchProfileContract policy = SearchProfileContract.current();
    private final byte[] key;
    private final String release;
    public DemoDisclosure(String release,String key){this.release=release;this.key=key.getBytes(StandardCharsets.UTF_8);}
    /** A parent population and the parts shown under it; the remainder rule is applied per group. */
    public record Group(BitSet parent, List<BitSet> parts) {}

    public Map<BitSet,Map<String,Object>> release(Collection<BitSet> input) { return release(input, List.of()); }

    public Map<BitSet,Map<String,Object>> release(Collection<BitSet> input, Collection<Group> groups) {
        var sets=input.stream().distinct().sorted(Comparator.<BitSet>comparingInt(BitSet::cardinality).reversed().thenComparing(this::fingerprint)).toList();
        Map<BitSet,Map<String,Object>> result=new HashMap<>(); List<BitSet> reported=new ArrayList<>();
        for(BitSet members:sets) {
            String status=members.cardinality()<policy.minCount()?"BELOW_MIN_COUNT":"REPORTED";
            if(status.equals("REPORTED"))for(BitSet previous:reported) {
                if(smallDifference(members,previous)){status="WITHHELD";break;}
            }
            Map<String,Object> count=new LinkedHashMap<>();count.put("count_mode","OBFUSCATED");count.put("count_status",status);
            if(status.equals("REPORTED")) {
                int noise=Math.floorMod(java.nio.ByteBuffer.wrap(digest(members)).getInt(),policy.noiseMax()-policy.noiseMin()+1)+policy.noiseMin();
                count.put("participant_count",Math.max(policy.minCount(),members.cardinality()+noise));reported.add(members);
            }
            result.put(members,Map.copyOf(count));
        }
        suppressRemainders(result,groups);
        return result;
    }

    /**
     * Complementary suppression (policy counting.suppression: REMAINDER, SMALLEST_FIRST). For a reported
     * parent, the participants in no shown part (hidden small parts, the implied "not recorded" part and
     * parts withheld earlier) can be derived by subtraction. That remainder must be empty or at least
     * min_count; otherwise the smallest shown part is withheld and the remainder recomputed. When no part
     * is shown the remainder is the parent itself, already at least min_count, so the parent never needs
     * withholding (policy fallback WITHHOLD_PARENT is unreachable under this rule).
     */
    private void suppressRemainders(Map<BitSet,Map<String,Object>> result,Collection<Group> groups) {
        boolean changed;int guard=0;
        do {
            changed=false;
            for(Group group:groups) {
                if(!reported(result,group.parent()))continue;
                List<BitSet> shown=group.parts().stream().distinct().filter(part->reported(result,part))
                        .sorted(Comparator.<BitSet>comparingInt(BitSet::cardinality).thenComparing(this::fingerprint))
                        .collect(java.util.stream.Collectors.toCollection(ArrayList::new));
                while(!shown.isEmpty()) {
                    BitSet covered=new BitSet();shown.forEach(covered::or);
                    BitSet remainder=(BitSet)group.parent().clone();remainder.andNot(covered);
                    int size=remainder.cardinality();
                    if(size==0||size>=policy.minCount())break;
                    BitSet victim=shown.removeFirst();
                    Map<String,Object> withheld=new LinkedHashMap<>();
                    withheld.put("count_mode","OBFUSCATED");withheld.put("count_status","WITHHELD");
                    result.put(victim,Map.copyOf(withheld));changed=true;
                }
            }
        } while(changed&&++guard<100);
    }
    private static boolean reported(Map<BitSet,Map<String,Object>> result,BitSet members) {
        var entry=result.get(members);return entry!=null&&"REPORTED".equals(entry.get("count_status"));
    }
    private boolean smallDifference(BitSet a,BitSet b) {
        // schema/app/policy.yaml: count participants in either set, but not both.
        // A small one-sided difference alone is not the policy's overlap condition.
        BitSet difference=(BitSet)a.clone();
        difference.xor(b);
        return difference.cardinality()>0 && difference.cardinality()<policy.minCount();
    }
    private byte[] digest(BitSet members) {
        try {Mac mac=Mac.getInstance("HmacSHA256");mac.init(new SecretKeySpec(key,"HmacSHA256"));
            mac.update(release.getBytes(StandardCharsets.UTF_8));mac.update((byte)0);return mac.doFinal(members.toByteArray());
        } catch(java.security.GeneralSecurityException e){throw new IllegalStateException("HMAC unavailable",e);}
    }
    private String fingerprint(BitSet members){return HexFormat.of().formatHex(digest(members));}
}
