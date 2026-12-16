# MVP visualization summaries

This document describes the decisions behind this feature, what it deliberately does not do, and what must be true of the data.

The existing `search(filter, focus)` query returns fixed visualization slices for the cohort selected by `filter`. Send visualization requests to `/api/cb/auth/query`. Public requests are refused before querying PostgreSQL.

## Request

Use these reserved values in the existing `focus: [ID!]` argument:

| Value | Slice |
|---|---|
| `condition-top-20` | Up to 20 releasable PRESENT, ONESELF condition concepts |
| `procedure-top-20` | Up to 20 releasable PRESENT procedure concepts |
| `diabetes-labs` | Numeric distributions for the fixed MVP measurement list |

Selectors may be combined. Do not mix them with concept CURIE focus values in one request. Existing CURIE focus requests retain their earlier behavior. No `stage` argument is added: the server selects authenticated stage 5, `api_counting`, and the policy's existing `BreakdownSummaryResponse`. The model's response `focus` remains a concept list (empty for these chart selectors); request selectors are not inserted into the term dictionary as fake clinical concepts.

```graphql
query Visualizations($filter: SearchFilterInput, $focus: [ID!]) {
  search(filter: $filter, focus: $focus) {
    release
    participant_count
    count_mode
    count_status
    min_count
    studies { research_study name consent_group participant_count count_mode count_status }
    summary {
      conditions {
        id condition_concept condition_status relationship_to_participant
        participant_count count_mode count_status
        studies { research_study consent_group participant_count count_mode count_status }
      }
      procedures {
        id procedure_concept procedure_status participant_count count_mode count_status
        studies { research_study consent_group participant_count count_mode count_status }
      }
      measurements {
        id observation_type bin_unit participant_count count_mode count_status
        studies { research_study consent_group participant_count count_mode count_status }
        values {
          id observation_type bin_low bin_high bin_unit
          participant_count count_mode count_status
          studies { research_study consent_group participant_count count_mode count_status }
        }
      }
    }
    terms
  }
}
```

Example variables (data availability is release-dependent):

```json
{
  "filter": {"condition": {"concept": "MONDO:0005148"}},
  "focus": ["condition-top-20", "procedure-top-20", "diabetes-labs"]
}
```

For the unfiltered cohort, use `"filter": null` with the same selectors. This still selects authenticated visualization, not the published public overview. All existing cohort filters can be used. `focus` changes which slices are returned, not cohort membership.

## Counts and chart interpretation

All counts are **distinct participants**, not event counts. The policy restricts `record_count` to exact scope; authenticated Breakdown forbids it. No record counts are returned. A participant contributes at most once to a concept count, even with duplicated condition/procedure events. Conditions require PRESENT and ONESELF (including existing mapped aliases); a family-history or ABSENT event does not become the participant's positive diagnosis.

Rankings use released obfuscated counts descending, with a stable concept-field tie-break. Suppressed concepts do not occupy or expose a hidden rank. Consequently, “top 20” means up to 20 releasable concepts, not an exact ranking of hidden populations. Counts for conditions overlap: a participant may have several conditions.

## Numeric distributions

The fixed list is selected from the packaged schema observation mappings:

| Category | Schema observation types |
|---|---|
| Blood glucose | GLUCOSE_IN_BLOOD, FAST_GLUC_BLD |
| A1c | HEMO_A1C |
| Blood pressure | BP_SYSTOLIC, BP_DIASTOLIC |
| eGFR | EGFR |
| Albuminuria | ALBUMIN_IN_URINE, ALBUMIN_CREATININE |

Both schema enum names and their mapped concept CURIEs are recognized. This is an explicit MVP allowlist, not a KG query. Albumin in blood is not substituted for albuminuria. No concepts or enum aliases are invented, and no unit conversion occurs. Separate source concepts and units stay separate.
