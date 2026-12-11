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
    public Map<BitSet,Map<String,Object>> release(Collection<BitSet> input) {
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
        return result;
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
