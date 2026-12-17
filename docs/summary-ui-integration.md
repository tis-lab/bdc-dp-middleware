# PostgreSQL search
## Routes and responsibilities

| Call | HTTP route | Search role | Responsibility |
| --- | --- | --- | --- |
| Public | `POST /api/cb/open/query` | `api_public` | Read published summaries only |
| Authenticated | `POST /api/cb/auth/query` | Policy-selected `api_public` or `api_counting` | DP-Core authenticates/checks the caller; stage 2 reads published results, stages 3–4 evaluate the cohort |
| authorized | Not implemented | None added | Future DP-Core permission-object processing and study-scoped access |

Both implemented routes execute the GraphQL `search` operation.

## GraphQL example

Send this query and variables to DP-Core, which forwards the same path and body to middleware:

```graphql
query Search($filter: SearchFilterInput, $focus: [ID!]) {
    search(filter: $filter, focus: $focus) {
        release
        focus
        participant_count
        count_mode
        count_status
        min_count
        suppressed_study_count
        studies { research_study name count_status }
        summary {
            demographics {
                id summarized_slot count_status participant_count
                values { id sex race ethnicity count_status participant_count }
            }
            conditions {
                id condition_concept count_status participant_count
                values { condition_status relationship_to_participant count_status participant_count }
            }
        }
        terms
        }
}
```

Public page load: `{"filter":null,"focus":null}`. Public filters permit zero, one or two included concepts joined by AND, and require a matching published row. OR, NOT and demographic/numeric refinements are rejected on `/open`; middleware does not fall back to `api_counting`.

Authenticated refinement example, describing two concepts within the filtered population:

```json
{
  "filter": {
    "and": [
      {"condition": {"concept": "MONDO:0005148"}},
      {"age": {"gteDays": 14600, "ltDays": 27740}},
      {"race": ["WHITE", "ASIAN"]},
      {"ethnicity": ["NOT_HISPANIC_OR_LATINO"]},
      {"sex": ["FEMALE"]}
    ]
  },
  "focus": ["MONDO:0005148", "OMOP:4152194"]
}
```

## Refinement semantics

| Filter | Request | Database behavior |
| --- | --- | --- |
| Age | `age: {gteDays: 14600, ltDays: 27740}` | `hm.participant_attribute.age_at_index_days >= 14600 AND ... < 27740` |
| Race | `race: [WHITE, ASIAN]` | Any recorded element of the participant's race array matches a selected value |
| Ethnicity | `ethnicity: [NOT_HISPANIC_OR_LATINO]` | Stored scalar ethnicity matches any selected value |
| Sex | `sex: [MALE, FEMALE]` | Stored sex matches any selected value; this is not gender identity |

Age requires at least one boundary, uses nonnegative integer days, has an inclusive lower/exclusive upper bound, and rejects reversed or equal bounds. Days use 365-day years, so 50 to 60 years is `{"age": {"gteDays": 18250, "ltDays": 21900}}`.

Age ranges are free-form but must be at least one policy age bin wide (`policy/disclosure-policy.yaml`, age facet `width_years`, currently 10 years; 3650 days). A narrower range is rejected with `BAD_USER_INPUT` and a message starting "Age ranges must span at least one 10-year bin". An open-ended range follows two more rules: an upper bound alone must be at least 3650 days, and a lower bound alone may not exceed 32850 days (age 90, where the policy's open-ended bin starts). So 90+ is accepted and 95+ is not. UI must check this before sending. There is no enforced maximum for an upper bound beyond the integer limit; offering ages up to 90, with "90+" sent as `gteDays: 32850` alone, matches the policy bins. Measurement ranges have no minimum width yet.

Categories are ORed within one list. Combine different filters in an explicit `and` or `or` group. Empty lists and unknown values are rejected. Race arrays do not multiply participant counts. Stored enum names and their pinned OMOP meanings are normalized for comparison without updating database values. Null values do not match; UNKNOWN matches only a recorded UNKNOWN value where that enum permits it.

Allowed values:

- Sex: `MALE`, `FEMALE`, `UNKNOWN`.
- Ethnicity: `HISPANIC_OR_LATINO`, `NOT_HISPANIC_OR_LATINO`.
- Race: `AMERICAN_INDIAN_OR_ALASKA_NATIVE`, `ASIAN`, `BLACK_OR_AFRICAN_AMERICAN`, `MIDDLE_EASTERN_OR_NORTH_AFRICAN`, `NATIVE_HAWAIIAN_OR_OTHER_PACIFIC_ISLANDER`, `UNKNOWN`, `WHITE`, `MORE_THAN_ONE_RACE`.

GraphQL coerces a single enum value into a one-item list, but UI clients should send arrays consistently. Each category list permits one to eight entries. Every filter node has exactly one non-null field; maximum 20 leaves and three nested group levels.

## Inclusion, exclusion and measurements

```json
{"filter":{"not":{"and":[
  {"condition":{"concept":"MONDO:0005148"}},
  {"condition":{"concept":"MONDO:0005252"}}
]}}}
```

This means NOT(Type 2 Diabetes AND Heart Failure): someone with only Type 2 Diabetes or only Heart Failure remains. `not: {or: [...]}` means neither Type 2 Diabetes nor Heart Failure. A single EXCLUDE means no matching PRESENT record, not an explicit ABSENT record. Inclusion defaults to PRESENT and ONESELF. HISTORICAL and ABSENT require explicit supported status selection.

```json
{"filter":{"measurement":{"concept":"OMOP:4152194","operator":"GTE","value":130,"unit":"mmHg"}}}
```

Measurement concept, unit and value must match the same event. Operators are EQ, GT, GTE, LT, LTE and BETWEEN (`upperValue` required for BETWEEN). No unit conversion is inferred. Censored/uncertain measurements are not treated as exact values.

### Rendering suppressed results

`WITHHELD`: show “Count withheld to protect confidentiality.” Do not display zero, infer a count, or retry via another tier to fill the missing number. A count can be `WITHHELD` because a neighbouring count was small: if the people not shown could be worked out by subtraction and fewer than `min_count` remain, the smallest shown part is withheld too (complementary suppression). Expect this on small cohorts, in demographic facets and in the status rows of a condition or procedure.

`BELOW_MIN_COUNT`: show “Below reporting threshold (possibly zero).”

`REPORTED`: show participant_count as an obfuscated figure. Missing facets are unavailable, not zero. Keep any returned study names and term labels visible.

## Stage selection and response validation

Middleware infers stage 2 for an overview or a single inclusion, stage 3 for Boolean groups or exclusions, and stage 4 for demographic/numeric refinement. The trusted route supplies the access tier, and the selected policy entry supplies the role and profile.

| Stage | Public | Authenticated | Profile |
| --- | --- | --- | --- |
| 2: overview / discovery | Published `api_public` | Published `api_public` | TotalsSummaryResponse |
| 3: cohort construction | Published supported AND combinations | Live `api_counting` | TotalsSummaryResponse |
| 4: refinement | Unavailable | Live `api_counting` | TotalsSummaryResponse |
| 5: visualization | Unavailable | Not implemented; request rejected | Future BreakdownSummaryResponse |

A plain single inclusion uses stage 2's published result, including on `/auth`. Boolean groups and refinements use their inferred stages. Do not add artificial criteria or a stage parameter to force a different role. A future workflow that cannot be distinguished by the existing request needs an agreed API contract.

The complete internal result is validated against the generated Totals profile before GraphQL selects fields. Invalid output returns `UPSTREAM_INVALID_RESPONSE` and a null search result, without exposing validation values. This is different from a valid `WITHHELD` or `BELOW_MIN_COUNT` result. An invalid published row must be repaired through the publisher; middleware will not bypass the public role.

Study titles now appear in `studies { research_study name count_status }`. `research_studies` is omitted internally (null if requested in GraphQL), because `catalog.study` lacks mandatory fields for complete BDCHM ResearchStudy objects. No missing investigator/program/project-type information is invented.

`focus` only selects which condition, procedure, drug and measurement summaries are returned. It does not change any count or whether a count is withheld: a cell has the same `count_status` and `participant_count` with or without `focus`. Demographic summaries are always returned. A concept configured as stigmatizing (`PG_STIGMATIZING_TERMS`, empty by default) cannot be used as a filter criterion or in `focus`, and the request is rejected with `BAD_USER_INPUT`.

A retired release is not served: the search fails as unavailable until the configured release is an active one.

Measurement `observation_type` follows the schema enum, for example `BP_SYSTOLIC`, not the OMOP meaning `OMOP:4152194`. Filters and focus continue to use CURIEs. Only unambiguous schema meanings are converted. Unknown or ambiguous meanings require model/data alignment before that response can be released. Drug summaries include required `exposure_status` and are grouped by concept and status.

## Authenticated MVP visualizations

Use the existing `search` query with reserved focus selectors `condition-top-20`, `procedure-top-20`, and/or `diabetes-labs` on `/api/cb/auth/query`.
The filter still defines the cohort. Do not add a stage parameter or mix these selectors with concept CURIE focus in the same request. Public visualization requests are rejected.

See [Visualization summaries](visualization-summary.md) for the full GraphQL query, variables, consent-group fields, ranking, which readings count and quartile behavior.
Counts are policy-protected distinct participants, never event counts. Render missing or protected distributions as unavailable, not zero; repeated measurements and mixed units must not be combined on the client.
### Temporary synthetic compatibility mode

For isolated synthetic UI testing, deployments can set `PG_SYNTHETIC_OMIT_UNMAPPED_SUMMARIES=true`. The default is false. This is not a
profile-validation bypass. It omits summary items that contain an unmapped measurement observation type or unsupported sex, race, ethnicity, procedure status or family-relationship enum label. Allowed labels come from the packaged schema. It does not invent observation mappings or change the clinical meaning of an unknown code.