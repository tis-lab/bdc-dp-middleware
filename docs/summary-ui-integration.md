# PostgreSQL search
## Routes and responsibilities

| Call | HTTP route | Search role | Responsibility |
| --- | --- | --- | --- |
| Public | `POST /api/cb/open/query` | `api_public` | Read published summaries only |
| Authenticated | `POST /api/cb/auth/query` | `api_counting` | DP-Core authenticates/checks the caller before forwarding; middleware evaluates the search |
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
        studies { research_study count_status }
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
        research_studies { id name }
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

Age requires at least one boundary, uses nonnegative integer days, has an inclusive lower/exclusive upper bound, and rejects reversed or equal bounds. 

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

`WITHHELD`: show “Count withheld to protect confidentiality.” Do not display zero, infer a count, or retry via another tier to fill the missing number.

`BELOW_MIN_COUNT`: show “Below reporting threshold (possibly zero).”

`REPORTED`: show participant_count as an obfuscated figure. Missing facets are unavailable, not zero. Keep any returned study names and term labels visible.
