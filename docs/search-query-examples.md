# Search query examples for synthetic release 2026-12-11-SYNTH-V3

A set of ready-to-send queries for `search(filter, focus)` on the open and authenticated routes. They go from a plain total to cohorts that combine several concepts, plus the visualization charts. Each filter was compiled with the service's own filter parser and profile selector, and the three GraphQL documents were validated against the schema. For queries answered from the published rows the stored count is quoted. For the live authenticated queries the figure given is the number of matching participants in the release files, which has not been checked against a database.

## 1. The two routes and what each accepts

| | `POST /api/cb/open/query` (public) | `POST /api/cb/auth/query` (signed in, through DP-Core) |
|---|---|---|
| Body | `{"query": "...", "variables": {"filter": ..., "focus": [...]}}` | same |
| Filter | none, one term, or two terms joined by `AND`, status PRESENT only | up to 20 criteria, 3 nesting levels, `and` / `or` / `not`, `EXCLUDE` |
| Term kinds | `condition`, `event` (Condition, Procedure, DrugExposure, MeasurementObservation) | all of those, plus `measurement` (numeric), `age`, `sex`, `race`, `ethnicity` |
| Status / family | PRESENT, ONESELF only | PRESENT, ABSENT, HISTORICAL, UNKNOWN; relationship NATURAL_MOTHER, BLOOD_RELATIVE, ... |
| Focus | up to 20 concept CURIEs | the same, or the visualization selectors `condition-top-20`, `procedure-top-20`, `diabetes-labs` |
| Visualization | not available (error) | available |
| Counts | noise of -3 to +3, values under 10 are not reported | same, from the counting pool |

Rules that apply everywhere:

- A node holds exactly one of `and`, `or`, `not`, `condition`, `event`, `measurement`, `age`, `sex`, `race`, `ethnicity`.
- A concept descends through the release's `term_closure`: filtering on a parent term includes all of its descendants.
- To ask whether a participant has *any* reading of a measurement, use `event` with `sourceClass: MeasurementObservation`. Use `measurement` only with `operator`, `value` and the **exact stored unit**; `BETWEEN` also needs `upperValue`.
- `age` uses days since birth at the index date: `gteDays` is inclusive, `ltDays` exclusive. A closed range must be at least 3,650 days (10 years) wide, and an open upper end may start no later than day 32,850 (90 years).
- `EXCLUDE` means "has no PRESENT record". For an explicit negative record use `status: ABSENT` instead.
- Visualization selectors can only be combined with each other, never with a concept CURIE focus.

## 2. The GraphQL documents

Send these with the `variables` shown in section 4. A field can come back `null`: a facet is left out when there is nothing to show, and a count under 10 is `WITHHELD` or `BELOW_MIN_COUNT` and has no number.

### 2.1 Totals only (smallest)

```graphql
query SearchTotals($filter: SearchFilterInput) {
  search(filter: $filter) {
    release participant_count count_mode count_status min_count suppressed_study_count
    studies { research_study name consent_group participant_count count_status }
  }
}
```

### 2.2 Every node

Asks for every facet (`participants`, `demographics`, `conditions`, `procedures`, `drug_exposures`, `measurements`) with its nested `values` and per-study `studies`, plus `terms`, `relations` and `research_studies`. `record_count` is left out because it is only released in the exact (authorized) scope.

```graphql
query SearchAllNodes($filter: SearchFilterInput, $focus: [ID!]) {
  search(filter: $filter, focus: $focus) {
    release
    focus
    filter
    min_count
    participant_count
    count_mode
    count_status
    suppressed_study_count
    studies { research_study name consent_group participant_count count_mode count_status }
    research_studies { id name research_project_type program principal_investigator }
    summary {
      participants {
        id summarized_slot participant_count count_mode count_status bin_low bin_high bin_unit
        studies { research_study consent_group participant_count count_mode count_status }
        values { id summarized_slot participant_count count_mode count_status bin_low bin_high bin_unit }
      }
      demographics {
        id summarized_slot sex race ethnicity participant_count count_mode count_status
        studies { research_study consent_group participant_count count_mode count_status }
        values { id summarized_slot sex race ethnicity participant_count count_mode count_status }
      }
      conditions {
        id condition_concept condition_status relationship_to_participant participant_count count_mode count_status
        studies { research_study consent_group participant_count count_mode count_status }
        values { id condition_concept condition_status relationship_to_participant participant_count count_mode count_status }
      }
      procedures {
        id procedure_concept procedure_status participant_count count_mode count_status
        studies { research_study consent_group participant_count count_mode count_status }
        values { id procedure_concept procedure_status participant_count count_mode count_status }
      }
      drug_exposures {
        id drug_concept participant_count count_mode count_status
        studies { research_study consent_group participant_count count_mode count_status }
        values { id drug_concept participant_count count_mode count_status }
      }
      measurements {
        id observation_type participant_count count_mode count_status bin_low bin_high bin_unit range_low range_high
        studies { research_study consent_group participant_count count_mode count_status }
        values {
          id observation_type bin_low bin_high bin_unit participant_count count_mode count_status
          studies { research_study consent_group participant_count count_mode count_status }
        }
      }
    }
    terms
    relations { subject predicate object relation_source }
  }
}
```

### 2.3 Visualization

Used with the `focus` selectors in group 7. In `measurements.values` the first bin has no `bin_low` and the last has no `bin_high`, so both ends are open. Counts are participants, and the bins of one lab can overlap.

```graphql
query Visualizations($filter: SearchFilterInput, $focus: [ID!]) {
  search(filter: $filter, focus: $focus) {
    release participant_count count_mode count_status min_count
    studies { research_study name consent_group participant_count count_mode count_status }
    summary {
      conditions {
        id condition_concept condition_status relationship_to_participant participant_count count_mode count_status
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
          id observation_type bin_low bin_high bin_unit participant_count count_mode count_status
          studies { research_study consent_group participant_count count_mode count_status }
        }
      }
    }
    terms
  }
}
```

## 3. Concepts used in the examples

Participant numbers are counts of PRESENT records in the release files (ONESELF for conditions). Labels are the public ontology names; the `terms` node of a response carries synthetic labels for this release.

| Concept | Class | Meaning | Participants |
|---|---|---|---|
| `MONDO:0005015` | Condition | diabetes mellitus | 893 |
| `MONDO:0005044` | Condition | hypertensive disorder | 1222 |
| `MONDO:0011122` | Condition | obesity disorder | 582 |
| `HP:0001681` | Condition | Angina pectoris | 369 |
| `MONDO:0004995` | Condition | cardiovascular disorder (parent term with 40 data descendants) | 341 |
| `MONDO:0005098` | Condition | stroke disorder (the concept with family-history records) | 181 |
| `MONDO:0005267` | Condition | heart disorder | 155 |
| `ATC:A10` | DrugExposure | drugs used in diabetes (ATC) | 293 |
| `ATC:C03` | DrugExposure | diuretics (ATC) | 929 |
| `ATC:C07A` | DrugExposure | beta blocking agents (ATC) | 816 |
| `ATC:C09A` | DrugExposure | ACE inhibitors, plain (ATC) | 528 |
| `RxCUI:5764` | DrugExposure | has HISTORICAL records (30) | 24 |
| `OMOP:4336464` | Procedure |  | 280 |
| `OMOP:4184832` | Procedure |  | 457 |
| `OMOP:1242799` | Procedure |  | 484 |

The measurement concepts behind the diabetes labs chart, with their stored units:

| Concept | Meaning | Unit | Readings | Participants |
|---|---|---|---|---|
| `OMOP:4154347` | ALBUMIN_CREATININE | `mg/g` | 362 | 187 |
| `OMOP:4154347` | ALBUMIN_CREATININE | `mg/g{creat}` | 2851 | 1019 |
| `OBA:VT0002871` | ALBUMIN_IN_URINE | `mg/L` | 5128 | 1450 |
| `OMOP:4154790` | BP_DIASTOLIC | `mm[Hg]` | 4141 | 1373 |
| `OMOP:4152194` | BP_SYSTOLIC | `mm[Hg]` | 6836 | 1660 |
| `OMOP:37208635` | EGFR | `mL/min/{1.73_m2}` | 6793 | 1493 |
| `OMOP:4156660` | FAST_GLUC_BLD | `mg/dL` | 4621 | 1527 |
| `OBA:VT0000188` | GLUCOSE_IN_BLOOD | `mg/dL` | 7517 | 1470 |
| `OMOP:4184637` | HEMO_A1C | `%` | 3727 | 1468 |

Other measurement concepts with plenty of numeric values: `OBA:1001087` heart rate (`{beats}/min`), `OBA:VT0001259` weight (`kg`), `OBA:VT0001253` height (`cm`), `OBA:2045455` BMI (`kg/m2`) and `OBA:0000061` (`mg/dL`).

## 4. Query catalogue

"Matches in the files" is how many participants the filter matches in the release files, before noise and before any disclosure rule. It does not promise a count. A query answered from the published rows returns a count only when that stored row is `REPORTED` (section 6), and a live query is withheld if it fails the disclosure checks. A released count is within 3 of this number, and a match of 13 or fewer may be withheld.

### 1. Open route (/api/cb/open/query): zero, one or two terms joined by AND

**O1. Whole release, no filter**  
Route: `/api/cb/open/query` | document: 2.1 or 2.2 | served from: published rows (often withheld, see section 6) | matches in the files: **1800** of 1800

Stored count: `REPORTED`, `participant_count` is **1797**.

```json
{}
```

**O2. One condition**  
Route: `/api/cb/open/query` | document: 2.1 or 2.2 | served from: published rows (often withheld, see section 6) | matches in the files: **893** of 1800

Stored count: none. The stored row is `WITHHELD` or `BELOW_MIN_COUNT`, so `participant_count` is `null` and every study is `LISTED`.

```json
{"filter": {"condition": {"concept": "MONDO:0005015"}}}
```

**O3. One condition, hierarchy (parent term includes its descendants)**  
Route: `/api/cb/open/query` | document: 2.1 or 2.2 | served from: published rows (often withheld, see section 6) | matches in the files: **1717** of 1800

Stored count: `REPORTED`, `participant_count` is **1717**.

```json
{"filter": {"condition": {"concept": "MONDO:0004995"}}}
```

The parent term has to be a published term of the release. If the response is empty, look for it in `hm.public_summary`.

**O4. One drug**  
Route: `/api/cb/open/query` | document: 2.1 or 2.2 | served from: published rows (often withheld, see section 6) | matches in the files: **929** of 1800

Stored count: none. The stored row is `WITHHELD` or `BELOW_MIN_COUNT`, so `participant_count` is `null` and every study is `LISTED`.

```json
{"filter": {"event": {"sourceClass": "DrugExposure", "concept": "ATC:C03"}}}
```

**O5. Another single drug**  
Route: `/api/cb/open/query` | document: 2.1 or 2.2 | served from: published rows (often withheld, see section 6) | matches in the files: **528** of 1800

Stored count: none. The stored row is `WITHHELD` or `BELOW_MIN_COUNT`, so `participant_count` is `null` and every study is `LISTED`.

```json
{"filter": {"event": {"sourceClass": "DrugExposure", "concept": "ATC:C09A"}}}
```

**O6. One procedure**  
Route: `/api/cb/open/query` | document: 2.1 or 2.2 | served from: published rows (often withheld, see section 6) | matches in the files: **280** of 1800

Stored count: none. The stored row is `WITHHELD` or `BELOW_MIN_COUNT`, so `participant_count` is `null` and every study is `LISTED`.

```json
{"filter": {"event": {"sourceClass": "Procedure", "concept": "OMOP:4336464"}}}
```

**O7. One measurement concept (has any reading)**  
Route: `/api/cb/open/query` | document: 2.1 or 2.2 | served from: published rows (often withheld, see section 6) | matches in the files: **1468** of 1800

Stored count: none. The stored row is `WITHHELD` or `BELOW_MIN_COUNT`, so `participant_count` is `null` and every study is `LISTED`.

```json
{
  "filter": {"event": {"sourceClass": "MeasurementObservation", "concept": "OMOP:4184637"}}
}
```

**O8. Two terms, condition AND drug**  
Route: `/api/cb/open/query` | document: 2.1 or 2.2 | served from: published rows (often withheld, see section 6) | matches in the files: **179** of 1800

Stored count: none. The stored row is `WITHHELD` or `BELOW_MIN_COUNT`, so `participant_count` is `null` and every study is `LISTED`.

```json
{
  "filter": {
    "and": [
      {"condition": {"concept": "MONDO:0005015"}},
      {"event": {"sourceClass": "DrugExposure", "concept": "ATC:A10"}}
    ]
  }
}
```

**O9. Two terms, condition AND condition**  
Route: `/api/cb/open/query` | document: 2.1 or 2.2 | served from: published rows (often withheld, see section 6) | matches in the files: **723** of 1800

Stored count: none. The stored row is `WITHHELD` or `BELOW_MIN_COUNT`, so `participant_count` is `null` and every study is `LISTED`.

```json
{
  "filter": {
    "and": [{"condition": {"concept": "MONDO:0005015"}}, {"condition": {"concept": "MONDO:0005044"}}]
  }
}
```

**O10. Two terms, condition AND procedure**  
Route: `/api/cb/open/query` | document: 2.1 or 2.2 | served from: published rows (often withheld, see section 6) | matches in the files: **344** of 1800

Stored count: none. The stored row is `WITHHELD` or `BELOW_MIN_COUNT`, so `participant_count` is `null` and every study is `LISTED`.

```json
{
  "filter": {
    "and": [
      {"condition": {"concept": "MONDO:0005044"}},
      {"event": {"sourceClass": "Procedure", "concept": "OMOP:1242799"}}
    ]
  }
}
```

**O11. Two terms, condition AND measurement availability**  
Route: `/api/cb/open/query` | document: 2.1 or 2.2 | served from: published rows (often withheld, see section 6) | matches in the files: **802** of 1800

Stored count: none. The stored row is `WITHHELD` or `BELOW_MIN_COUNT`, so `participant_count` is `null` and every study is `LISTED`.

```json
{
  "filter": {
    "and": [
      {"condition": {"concept": "MONDO:0005015"}},
      {"event": {"sourceClass": "MeasurementObservation", "concept": "OMOP:4184637"}}
    ]
  }
}
```

**O12. One term with a focus on it**  
Route: `/api/cb/open/query` | document: 2.1 or 2.2 | served from: published rows (often withheld, see section 6) | matches in the files: **958** of 1800

Stored count: none. The stored row is `WITHHELD` or `BELOW_MIN_COUNT`, so `participant_count` is `null` and every study is `LISTED`.

```json
{
  "filter": {"event": {"sourceClass": "MeasurementObservation", "concept": "OBA:0000061"}},
  "focus": ["OBA:0000061"]
}
```

**O13. One condition, focus on the condition and one drug**  
Route: `/api/cb/open/query` | document: 2.1 or 2.2 | served from: published rows (often withheld, see section 6) | matches in the files: **893** of 1800

Stored count: none. The stored row is `WITHHELD` or `BELOW_MIN_COUNT`, so `participant_count` is `null` and every study is `LISTED`.

```json
{
  "filter": {"condition": {"concept": "MONDO:0005015"}},
  "focus": ["MONDO:0005015", "ATC:A10"]
}
```

**O14. No filter, focus on several concepts (up to 20)**  
Route: `/api/cb/open/query` | document: 2.1 or 2.2 | served from: published rows (often withheld, see section 6) | matches in the files: **1800** of 1800

Stored count: `REPORTED`, `participant_count` is **1797**.

```json
{"focus": ["MONDO:0005015", "MONDO:0005044", "ATC:C03", "OMOP:4336464", "OMOP:4184637"]}
```

### 2. Authenticated route (/api/cb/auth/query): demographics and age

**A1. Sex**  
Route: `/api/cb/auth/query` | document: 2.1 or 2.2 | served from: live counting | matches in the files: **1110** of 1800

```json
{"filter": {"sex": ["FEMALE"]}}
```

**A2. Sex, both values**  
Route: `/api/cb/auth/query` | document: 2.1 or 2.2 | served from: live counting | matches in the files: **1792** of 1800

```json
{"filter": {"sex": ["FEMALE", "MALE"]}}
```

**A3. Race, one value**  
Route: `/api/cb/auth/query` | document: 2.1 or 2.2 | served from: live counting | matches in the files: **569** of 1800

```json
{"filter": {"race": ["BLACK_OR_AFRICAN_AMERICAN"]}}
```

**A4. Race, any of several (a participant matches any recorded race)**  
Route: `/api/cb/auth/query` | document: 2.1 or 2.2 | served from: live counting | matches in the files: **1132** of 1800

```json
{"filter": {"race": ["WHITE", "ASIAN"]}}
```

A participant with several recorded races matches if any one of them is selected, so the groups can overlap.

**A5. Ethnicity**  
Route: `/api/cb/auth/query` | document: 2.1 or 2.2 | served from: live counting | matches in the files: **682** of 1800

```json
{"filter": {"ethnicity": ["HISPANIC_OR_LATINO"]}}
```

**A6. Age 50 up to 70 (gteDays inclusive, ltDays exclusive, at least 10 years wide)**  
Route: `/api/cb/auth/query` | document: 2.1 or 2.2 | served from: live counting | matches in the files: **874** of 1800

```json
{"filter": {"age": {"gteDays": 18250, "ltDays": 25550}}}
```

**A7. Age 65 and over (open upper end, must start by day 32,850)**  
Route: `/api/cb/auth/query` | document: 2.1 or 2.2 | served from: live counting | matches in the files: **622** of 1800

```json
{"filter": {"age": {"gteDays": 23725}}}
```

**A8. Age under 40 (open lower end)**  
Route: `/api/cb/auth/query` | document: 2.1 or 2.2 | served from: live counting | matches in the files: **193** of 1800

```json
{"filter": {"age": {"ltDays": 14600}}}
```

**A9. Sex AND race AND ethnicity AND age**  
Route: `/api/cb/auth/query` | document: 2.1 or 2.2 | served from: live counting | matches in the files: **335** of 1800

```json
{
  "filter": {
    "and": [
      {"sex": ["FEMALE"]},
      {"race": ["WHITE"]},
      {"ethnicity": ["NOT_HISPANIC_OR_LATINO"]},
      {"age": {"gteDays": 18250, "ltDays": 29200}}
    ]
  }
}
```

### 3. Authenticated route: conditions, drugs, procedures (status, relationship, hierarchy)

**B1. Condition PRESENT (default)**  
Route: `/api/cb/auth/query` | document: 2.1 or 2.2 | served from: published rows (often withheld, see section 6) | matches in the files: **893** of 1800

Stored count: none. The stored row is `WITHHELD` or `BELOW_MIN_COUNT`, so `participant_count` is `null` and every study is `LISTED`.

```json
{"filter": {"condition": {"concept": "MONDO:0005015"}}}
```

With a single included term this is a stage 2 request, so even on the authenticated route it reads the published rows, like an open query.

**B2. Condition explicitly ABSENT**  
Route: `/api/cb/auth/query` | document: 2.1 or 2.2 | served from: live counting | matches in the files: **1538** of 1800

```json
{"filter": {"condition": {"concept": "MONDO:0005015", "status": "ABSENT"}}}
```

**B3. Condition HISTORICAL (history of, not current)**  
Route: `/api/cb/auth/query` | document: 2.1 or 2.2 | served from: live counting | matches in the files: **101** of 1800

```json
{"filter": {"condition": {"concept": "HP:0001681", "status": "HISTORICAL"}}}
```

**B4. Condition UNKNOWN**  
Route: `/api/cb/auth/query` | document: 2.1 or 2.2 | served from: live counting | matches in the files: **367** of 1800

```json
{"filter": {"condition": {"concept": "MONDO:0005044", "status": "UNKNOWN"}}}
```

**B5. Family history: condition in the participant's mother**  
Route: `/api/cb/auth/query` | document: 2.1 or 2.2 | served from: live counting | matches in the files: **35** of 1800

```json
{"filter": {"condition": {"concept": "MONDO:0005098", "relationship": "NATURAL_MOTHER"}}}
```

Only `MONDO:0005098` has family-history records in this release. Other concepts match nobody.

**B6. Family history: any blood relative**  
Route: `/api/cb/auth/query` | document: 2.1 or 2.2 | served from: live counting | matches in the files: **82** of 1800

```json
{"filter": {"condition": {"concept": "MONDO:0005098", "relationship": "BLOOD_RELATIVE"}}}
```

Only `MONDO:0005098` has family-history records in this release. Other concepts match nobody.

**B7. Condition hierarchy: parent term plus all descendants**  
Route: `/api/cb/auth/query` | document: 2.1 or 2.2 | served from: published rows (often withheld, see section 6) | matches in the files: **1717** of 1800

Stored count: `REPORTED`, `participant_count` is **1717**.

```json
{"filter": {"condition": {"concept": "MONDO:0004995"}}}
```

With a single included term this is a stage 2 request, so even on the authenticated route it reads the published rows, like an open query.

**B8. Drug PRESENT**  
Route: `/api/cb/auth/query` | document: 2.1 or 2.2 | served from: published rows (often withheld, see section 6) | matches in the files: **816** of 1800

Stored count: none. The stored row is `WITHHELD` or `BELOW_MIN_COUNT`, so `participant_count` is `null` and every study is `LISTED`.

```json
{"filter": {"event": {"sourceClass": "DrugExposure", "concept": "ATC:C07A"}}}
```

With a single included term this is a stage 2 request, so even on the authenticated route it reads the published rows, like an open query.

**B9. Drug HISTORICAL**  
Route: `/api/cb/auth/query` | document: 2.1 or 2.2 | served from: live counting | matches in the files: **30** of 1800

```json
{
  "filter": {
    "event": {"sourceClass": "DrugExposure", "concept": "RxCUI:5764", "status": "HISTORICAL"}
  }
}
```

**B10. Procedure PRESENT**  
Route: `/api/cb/auth/query` | document: 2.1 or 2.2 | served from: published rows (often withheld, see section 6) | matches in the files: **457** of 1800

Stored count: none. The stored row is `WITHHELD` or `BELOW_MIN_COUNT`, so `participant_count` is `null` and every study is `LISTED`.

```json
{"filter": {"event": {"sourceClass": "Procedure", "concept": "OMOP:4184832"}}}
```

With a single included term this is a stage 2 request, so even on the authenticated route it reads the published rows, like an open query.

**B11. Procedure ABSENT**  
Route: `/api/cb/auth/query` | document: 2.1 or 2.2 | served from: live counting | matches in the files: **1198** of 1800

```json
{
  "filter": {"event": {"sourceClass": "Procedure", "concept": "OMOP:4184832", "status": "ABSENT"}}
}
```

**B12. EXCLUDE: participants with NO present record of the condition**  
Route: `/api/cb/auth/query` | document: 2.1 or 2.2 | served from: live counting | matches in the files: **907** of 1800

```json
{"filter": {"condition": {"concept": "MONDO:0005015", "selection": "EXCLUDE"}}}
```

**B13. EXCLUDE a drug**  
Route: `/api/cb/auth/query` | document: 2.1 or 2.2 | served from: live counting | matches in the files: **871** of 1800

```json
{
  "filter": {"event": {"sourceClass": "DrugExposure", "concept": "ATC:C03", "selection": "EXCLUDE"}}
}
```

### 4. Authenticated route: measurements

**C1. Measurement available (any reading)**  
Route: `/api/cb/auth/query` | document: 2.1 or 2.2 | served from: published rows (often withheld, see section 6) | matches in the files: **1660** of 1800

Stored count: none. The stored row is `WITHHELD` or `BELOW_MIN_COUNT`, so `participant_count` is `null` and every study is `LISTED`.

```json
{
  "filter": {"event": {"sourceClass": "MeasurementObservation", "concept": "OMOP:4152194"}}
}
```

With a single included term this is a stage 2 request, so even on the authenticated route it reads the published rows, like an open query.

**C2. Systolic BP at or above 130 mm[Hg]**  
Route: `/api/cb/auth/query` | document: 2.1 or 2.2 | served from: live counting | matches in the files: **1266** of 1800

```json
{
  "filter": {
    "measurement": {"concept": "OMOP:4152194", "operator": "GTE", "value": 130, "unit": "mm[Hg]"}
  }
}
```

**C3. Diastolic BP above 90 mm[Hg]**  
Route: `/api/cb/auth/query` | document: 2.1 or 2.2 | served from: live counting | matches in the files: **157** of 1800

```json
{
  "filter": {
    "measurement": {"concept": "OMOP:4154790", "operator": "GT", "value": 90, "unit": "mm[Hg]"}
  }
}
```

**C4. HbA1c at or above 6.5 %**  
Route: `/api/cb/auth/query` | document: 2.1 or 2.2 | served from: live counting | matches in the files: **800** of 1800

```json
{
  "filter": {"measurement": {"concept": "OMOP:4184637", "operator": "GTE", "value": 6.5, "unit": "%"}}
}
```

**C5. HbA1c between 5.7 and 6.4 % (BETWEEN needs upperValue)**  
Route: `/api/cb/auth/query` | document: 2.1 or 2.2 | served from: live counting | matches in the files: **619** of 1800

```json
{
  "filter": {
    "measurement": {
      "concept": "OMOP:4184637",
      "operator": "BETWEEN",
      "value": 5.7,
      "unit": "%",
      "upperValue": 6.4
    }
  }
}
```

**C6. Fasting glucose below 100 mg/dL**  
Route: `/api/cb/auth/query` | document: 2.1 or 2.2 | served from: live counting | matches in the files: **935** of 1800

```json
{
  "filter": {
    "measurement": {"concept": "OMOP:4156660", "operator": "LT", "value": 100, "unit": "mg/dL"}
  }
}
```

**C7. Blood glucose at or below 126 mg/dL**  
Route: `/api/cb/auth/query` | document: 2.1 or 2.2 | served from: live counting | matches in the files: **1243** of 1800

```json
{
  "filter": {
    "measurement": {"concept": "OBA:VT0000188", "operator": "LTE", "value": 126, "unit": "mg/dL"}
  }
}
```

**C8. eGFR below 60 mL/min/{1.73_m2}**  
Route: `/api/cb/auth/query` | document: 2.1 or 2.2 | served from: live counting | matches in the files: **582** of 1800

```json
{
  "filter": {
    "measurement": {"concept": "OMOP:37208635", "operator": "LT", "value": 60, "unit": "mL/min/{1.73_m2}"}
  }
}
```

**C9. Albumin/creatinine ratio above 30 mg/g{creat}**  
Route: `/api/cb/auth/query` | document: 2.1 or 2.2 | served from: live counting | matches in the files: **696** of 1800

```json
{
  "filter": {
    "measurement": {"concept": "OMOP:4154347", "operator": "GT", "value": 30, "unit": "mg/g{creat}"}
  }
}
```

**C10. Urine albumin above 30 mg/L**  
Route: `/api/cb/auth/query` | document: 2.1 or 2.2 | served from: live counting | matches in the files: **907** of 1800

```json
{
  "filter": {
    "measurement": {"concept": "OBA:VT0002871", "operator": "GT", "value": 30, "unit": "mg/L"}
  }
}
```

**C11. Weight at or above 100 kg**  
Route: `/api/cb/auth/query` | document: 2.1 or 2.2 | served from: live counting | matches in the files: **1310** of 1800

```json
{
  "filter": {
    "measurement": {"concept": "OBA:VT0001259", "operator": "GTE", "value": 100, "unit": "kg"}
  }
}
```

**C12. BMI at or above 30 kg/m2**  
Route: `/api/cb/auth/query` | document: 2.1 or 2.2 | served from: live counting | matches in the files: **909** of 1800

```json
{
  "filter": {
    "measurement": {"concept": "OBA:2045455", "operator": "GTE", "value": 30, "unit": "kg/m2"}
  }
}
```

**C13. Heart rate between 60 and 100 {beats}/min**  
Route: `/api/cb/auth/query` | document: 2.1 or 2.2 | served from: live counting | matches in the files: **1423** of 1800

```json
{
  "filter": {
    "measurement": {
      "concept": "OBA:1001087",
      "operator": "BETWEEN",
      "value": 60,
      "unit": "{beats}/min",
      "upperValue": 100
    }
  }
}
```

### 5. Authenticated route: boolean groups (AND, OR, NOT, nesting)

**D1. AND of three terms**  
Route: `/api/cb/auth/query` | document: 2.1 or 2.2 | served from: live counting | matches in the files: **335** of 1800

```json
{
  "filter": {
    "and": [
      {"condition": {"concept": "MONDO:0005015"}},
      {"condition": {"concept": "MONDO:0005044"}},
      {"event": {"sourceClass": "DrugExposure", "concept": "ATC:C09A"}}
    ]
  }
}
```

**D2. OR of two conditions**  
Route: `/api/cb/auth/query` | document: 2.1 or 2.2 | served from: live counting | matches in the files: **1392** of 1800

```json
{
  "filter": {
    "or": [{"condition": {"concept": "MONDO:0005015"}}, {"condition": {"concept": "MONDO:0005044"}}]
  }
}
```

**D3. NOT a condition**  
Route: `/api/cb/auth/query` | document: 2.1 or 2.2 | served from: live counting | matches in the files: **907** of 1800

```json
{"filter": {"not": {"condition": {"concept": "MONDO:0005015"}}}}
```

**D4. Condition AND NOT drug**  
Route: `/api/cb/auth/query` | document: 2.1 or 2.2 | served from: live counting | matches in the files: **714** of 1800

```json
{
  "filter": {
    "and": [
      {"condition": {"concept": "MONDO:0005015"}},
      {"not": {"event": {"sourceClass": "DrugExposure", "concept": "ATC:A10"}}}
    ]
  }
}
```

**D5. (A OR B) AND C, two levels**  
Route: `/api/cb/auth/query` | document: 2.1 or 2.2 | served from: live counting | matches in the files: **870** of 1800

```json
{
  "filter": {
    "and": [
      {
        "or": [{"condition": {"concept": "MONDO:0005015"}}, {"condition": {"concept": "MONDO:0011122"}}]
      },
      {"condition": {"concept": "MONDO:0005044"}}
    ]
  }
}
```

**D6. Three levels: AND( OR(AND(..), ..), NOT(..) )**  
Route: `/api/cb/auth/query` | document: 2.1 or 2.2 | served from: live counting | matches in the files: **715** of 1800

```json
{
  "filter": {
    "and": [
      {
        "or": [
          {
            "and": [{"condition": {"concept": "MONDO:0005015"}}, {"condition": {"concept": "MONDO:0005044"}}]
          },
          {"condition": {"concept": "HP:0001681"}}
        ]
      },
      {"not": {"event": {"sourceClass": "Procedure", "concept": "OMOP:1242799"}}}
    ]
  }
}
```

### 6. Authenticated route: complex cohorts mixing every node type

**E1. Diabetes with HbA1c at or above 6.5 and a diabetes drug**  
Route: `/api/cb/auth/query` | document: 2.1 or 2.2 | served from: live counting | matches in the files: **123** of 1800

```json
{
  "filter": {
    "and": [
      {"condition": {"concept": "MONDO:0005015"}},
      {"measurement": {"concept": "OMOP:4184637", "operator": "GTE", "value": 6.5, "unit": "%"}},
      {"event": {"sourceClass": "DrugExposure", "concept": "ATC:A10"}}
    ]
  }
}
```

**E2. Older women with hypertension and high systolic BP**  
Route: `/api/cb/auth/query` | document: 2.1 or 2.2 | served from: live counting | matches in the files: **220** of 1800

```json
{
  "filter": {
    "and": [
      {"sex": ["FEMALE"]},
      {"age": {"gteDays": 21900, "ltDays": 32850}},
      {"condition": {"concept": "MONDO:0005044"}},
      {
        "measurement": {"concept": "OMOP:4152194", "operator": "GTE", "value": 140, "unit": "mm[Hg]"}
      }
    ]
  }
}
```

**E3. Diabetes with kidney signal: eGFR below 60 OR albumin/creatinine above 30**  
Route: `/api/cb/auth/query` | document: 2.1 or 2.2 | served from: live counting | matches in the files: **587** of 1800

```json
{
  "filter": {
    "and": [
      {"condition": {"concept": "MONDO:0005015"}},
      {
        "or": [
          {
            "measurement": {"concept": "OMOP:37208635", "operator": "LT", "value": 60, "unit": "mL/min/{1.73_m2}"}
          },
          {
            "measurement": {"concept": "OMOP:4154347", "operator": "GT", "value": 30, "unit": "mg/g{creat}"}
          }
        ]
      }
    ]
  }
}
```

**E4. Cardiovascular risk: hypertension AND obesity, no beta-blocker, aged 40 to 70**  
Route: `/api/cb/auth/query` | document: 2.1 or 2.2 | served from: live counting | matches in the files: **100** of 1800

```json
{
  "filter": {
    "and": [
      {"condition": {"concept": "MONDO:0005044"}},
      {"condition": {"concept": "MONDO:0011122"}},
      {"not": {"event": {"sourceClass": "DrugExposure", "concept": "ATC:C07A"}}},
      {"age": {"gteDays": 14600, "ltDays": 25550}}
    ]
  }
}
```

**E5. Family history in a mother, and the participant has no present diabetes**  
Route: `/api/cb/auth/query` | document: 2.1 or 2.2 | served from: live counting | matches in the files: **21** of 1800

```json
{
  "filter": {
    "and": [
      {"condition": {"concept": "MONDO:0005098", "relationship": "NATURAL_MOTHER"}},
      {"condition": {"concept": "MONDO:0005015", "selection": "EXCLUDE"}}
    ]
  }
}
```

Only `MONDO:0005098` has family-history records in this release. Other concepts match nobody.

**E6. Black participants with diabetes and BMI at or above 30, aged 50 or over**  
Route: `/api/cb/auth/query` | document: 2.1 or 2.2 | served from: live counting | matches in the files: **111** of 1800

```json
{
  "filter": {
    "and": [
      {"race": ["BLACK_OR_AFRICAN_AMERICAN"]},
      {"condition": {"concept": "MONDO:0005015"}},
      {
        "measurement": {"concept": "OBA:2045455", "operator": "GTE", "value": 30, "unit": "kg/m2"}
      },
      {"age": {"gteDays": 18250}}
    ]
  }
}
```

**E7. Either of two procedures, with hypertension**  
Route: `/api/cb/auth/query` | document: 2.1 or 2.2 | served from: live counting | matches in the files: **472** of 1800

```json
{
  "filter": {
    "and": [
      {
        "or": [
          {"event": {"sourceClass": "Procedure", "concept": "OMOP:4336464"}},
          {"event": {"sourceClass": "Procedure", "concept": "OMOP:4184832"}}
        ]
      },
      {"condition": {"concept": "MONDO:0005044"}}
    ]
  }
}
```

**E8. Hierarchy plus demographics: any descendant of the parent condition, male, Hispanic**  
Route: `/api/cb/auth/query` | document: 2.1 or 2.2 | served from: live counting | matches in the files: **292** of 1800

```json
{
  "filter": {
    "and": [
      {"condition": {"concept": "MONDO:0004995"}},
      {"sex": ["MALE"]},
      {"ethnicity": ["HISPANIC_OR_LATINO"]}
    ]
  }
}
```

### 7. Authenticated route: visualization (focus selectors, no CURIE mixed in)

**V1. Top 20 conditions, whole release**  
Route: `/api/cb/auth/query` | document: 2.3 (visualization) | served from: live counting | matches in the files: **1800** of 1800

```json
{"focus": ["condition-top-20"]}
```

**V2. Top procedures, whole release**  
Route: `/api/cb/auth/query` | document: 2.3 (visualization) | served from: live counting | matches in the files: **1800** of 1800

```json
{"focus": ["procedure-top-20"]}
```

**V3. Diabetes labs distributions, whole release**  
Route: `/api/cb/auth/query` | document: 2.3 (visualization) | served from: live counting | matches in the files: **1800** of 1800

```json
{"focus": ["diabetes-labs"]}
```

**V4. All three charts for a diabetes cohort**  
Route: `/api/cb/auth/query` | document: 2.3 (visualization) | served from: live counting | matches in the files: **893** of 1800

```json
{
  "filter": {"condition": {"concept": "MONDO:0005015"}},
  "focus": ["condition-top-20", "procedure-top-20", "diabetes-labs"]
}
```

**V5. Diabetes labs for women aged 50 to 80 with hypertension**  
Route: `/api/cb/auth/query` | document: 2.3 (visualization) | served from: live counting | matches in the files: **491** of 1800

```json
{
  "filter": {
    "and": [
      {"sex": ["FEMALE"]},
      {"age": {"gteDays": 18250, "ltDays": 29200}},
      {"condition": {"concept": "MONDO:0005044"}}
    ]
  },
  "focus": ["diabetes-labs"]
}
```

**V6. Top conditions for a cohort chosen by a measurement**  
Route: `/api/cb/auth/query` | document: 2.3 (visualization) | served from: live counting | matches in the files: **800** of 1800

```json
{
  "filter": {"measurement": {"concept": "OMOP:4184637", "operator": "GTE", "value": 6.5, "unit": "%"}},
  "focus": ["condition-top-20"]
}
```


### Expected shape of the diabetes labs chart (whole release, queries V1 to V4)

Cuts are linear interpolation over all usable readings (numeric, finite, with a unit, operator empty or `EQUAL_TO`). A participant is counted once in each bin that holds one of their readings. Values for a smaller cohort will differ.

| Concept | Unit | Readings | Participants | Cut 1 | Cut 2 | Cut 3 |
|---|---|---|---|---|---|---|
| `OMOP:4154347` ALBUMIN_CREATININE | `mg/g` | 362 | 187 | 1.42 | 66.75 | 276.52 |
| `OMOP:4154347` ALBUMIN_CREATININE | `mg/g{creat}` | 2851 | 1019 | 5.00 | 20.00 | 66.40 |
| `OBA:VT0002871` ALBUMIN_IN_URINE | `mg/L` | 5128 | 1450 | 1.00 | 13.50 | 70.13 |
| `OMOP:4154790` BP_DIASTOLIC | `mm[Hg]` | 4141 | 1373 | 72.00 | 77.00 | 83.00 |
| `OMOP:4152194` BP_SYSTOLIC | `mm[Hg]` | 6836 | 1660 | 119.47 | 130.00 | 142.00 |
| `OMOP:37208635` EGFR | `mL/min/{1.73_m2}` | 6793 | 1493 | 65.10 | 79.73 | 93.94 |
| `OMOP:4156660` FAST_GLUC_BLD | `mg/dL` | 4621 | 1527 | 84.93 | 104.20 | 125.20 |
| `OBA:VT0000188` GLUCOSE_IN_BLOOD | `mg/dL` | 7517 | 1470 | 78.44 | 100.20 | 123.20 |
| `OMOP:4184637` HEMO_A1C | `%` | 3727 | 1468 | 5.39 | 6.13 | 7.10 |

If most readings repeat one value, all the cuts tie and the lab comes back as one open bin. `ALBUMIN_CREATININE` is stored in two units, so it gives two separate charts.

## 5. Requests the API rejects

The exact `message` of the GraphQL error, which has the code `BAD_USER_INPUT`.

| What was sent | Route | Message |
|---|---|---|
| `or` in the filter | open | Open search supports only zero, one or two included terms joined by AND; use the DP-Core authenticated route for refinement |
| three terms joined by `and` | open | (same message) |
| `EXCLUDE` on a term | open | (same message) |
| `age`, `sex`, `race` or `ethnicity` filter | open | Search stage is unavailable for this access tier |
| numeric `measurement` filter | open | Search stage is unavailable for this access tier |
| visualization focus (`condition-top-20`, ...) | open | Search stage is unavailable for this access tier |
| age range shorter than 10 years, or open range starting after day 32,850 | auth | Age ranges must span at least one 10-year bin (3650 days); an open-ended range may start no later than day 32850 |
| `measurement` with only a concept | auth | Measurement refinement requires operator, value and unit; use event for availability |
| `BETWEEN` without `upperValue` | auth | Invalid numeric boundary |
| two fields in one node, e.g. `sex` and `race` | auth | Exactly one non-null field is required per filter node |
| `EXCLUDE` together with `status: ABSENT` | auth | EXCLUDE negates PRESENT evidence; use status ABSENT for an explicit negative record |
| visualization selector mixed with a concept in `focus` | auth | Use only visualization selectors together; do not mix them with concept focus |
| procedure with `status: HISTORICAL` | auth | Procedure has no HISTORICAL status |
| `status` on a measurement | auth | Measurement status is unsupported |
| a concept that is not a CURIE | both | Expected a concept CURIE |
| an empty `and` list | auth | Boolean groups must be nonempty |
| a concept the policy lists as stigmatizing | both | This concept cannot be used as a filter or focus |

An unknown enum value such as `race: [PURPLE]` is rejected by GraphQL before it reaches the service.

## 6. Why a query can come back without a count

A response with `count_status: WITHHELD`, `participant_count: null`, every study `LISTED` without a number and empty facets is a valid answer. It is what a published row gives when that row was withheld.

- The open route, and any authenticated query with a single included term (stage 2), read one precomputed row of `hm.public_summary` for that exact term list. Nothing is counted live and there is no fallback.
- The loader builds those rows greedily, largest population first. A population is released only if, combined with every population released before it, no group of fewer than 10 participants could be worked out by subtraction. With about 270 overlapping terms in 1,800 participants, most rows fail that test and are stored as `WITHHELD`. On this release the table holds 37,129 rows: 47 `REPORTED`, 12,921 `WITHHELD` and 24,161 `BELOW_MIN_COUNT` (read from the database).
- A term can therefore have many participants and still return no count. The data and the query are fine; the row was withheld.
- Queries with `age`, `sex`, `race`, `ethnicity`, `or`, `not`, `EXCLUDE`, a status other than PRESENT, a numeric `measurement`, three or more terms or a visualization focus are counted live on the authenticated route and checked per request.

The 47 rows that carry a count are listed in section 6.1. To list them again, run this as a role that can read `hm.public_summary`:

```sql
SELECT filter_terms, total_status, total_count FROM hm.public_summary
 WHERE release = '2026-12-11-SYNTH-V3' AND total_status = 'REPORTED'
 ORDER BY total_count DESC, filter_terms;

SELECT total_status, count(*) FROM hm.public_summary
 WHERE release = '2026-12-11-SYNTH-V3' GROUP BY 1;
```

A term list that is not in the first result never returns a count. Making more rows reportable takes a change to the policy or to the data, not to the service.

### 6.1 Open-route queries that return a count (read from the database)

These are all 47 `REPORTED` rows of `hm.public_summary` for release 2026-12-11-SYNTH-V3, with the `participant_count` the API returns. Send one or two terms joined by `and`, status PRESENT. Use `condition` for a condition and `event` with the class shown for anything else. A one-term row is that concept alone and a two-term row is `{"and": [term1, term2]}`. Row 3 below, for instance, is `{"filter": {"event": {"sourceClass": "MeasurementObservation", "concept": "OMOP:4282779"}}}`.

| # | Terms (class) | `participant_count` |
|---|---|---|
| 1 | no filter | 1797 |
| 2 | `MONDO:0004995` (Condition) | 1717 |
| 3 | `OMOP:4282779` (MeasurementObservation) | 1702 |
| 4 | `MONDO:0004995` (Condition) + `OMOP:4282779` (MeasurementObservation) | 1629 |
| 5 | `OBA:VT0001259` (MeasurementObservation) + `OMOP:4282779` (MeasurementObservation) | 1564 |
| 6 | `MONDO:0004995` (Condition) + `OBA:VT0001259` (MeasurementObservation) | 1552 |
| 7 | `MONDO:0004995` (Condition) + `OBA:VT0001253` (MeasurementObservation) | 1533 |
| 8 | `MONDO:0005044` (Condition) + `OMOP:4282779` (MeasurementObservation) | 1196 |
| 9 | `ATC:C10AA` (DrugExposure) + `OMOP:4273023` (MeasurementObservation) | 372 |
| 10 | `OBA:2051975` (MeasurementObservation) + `OMOP:4282779` (MeasurementObservation) | 298 |
| 11 | `OBA:VT0001253` (MeasurementObservation) + `OMOP:37208698` (MeasurementObservation) | 223 |
| 12 | `MONDO:0005044` (Condition) + `OBA:VT0010513` (MeasurementObservation) | 220 |
| 13 | `OBA:VT0002871` (MeasurementObservation) + `OMOP:37208698` (MeasurementObservation) | 160 |
| 14 | `MONDO:0005294` (Condition) + `OMOP:4273023` (MeasurementObservation) | 128 |
| 15 | `OBA:1000032` (MeasurementObservation) + `VANDF:HS500` (DrugExposure) | 128 |
| 16 | `OBA:1001085` (MeasurementObservation) + `VANDF:HS500` (DrugExposure) | 128 |
| 17 | `OBA:1001087` (MeasurementObservation) + `VANDF:HS500` (DrugExposure) | 128 |
| 18 | `OBA:2041536` (MeasurementObservation) + `VANDF:HS500` (DrugExposure) | 128 |
| 19 | `OBA:2045455` (MeasurementObservation) + `VANDF:HS500` (DrugExposure) | 128 |
| 20 | `OBA:2051975` (MeasurementObservation) + `VANDF:HS500` (DrugExposure) | 128 |
| 21 | `OBA:2060174` (MeasurementObservation) + `VANDF:HS500` (DrugExposure) | 128 |
| 22 | `OBA:VT0000180` (MeasurementObservation) + `VANDF:HS500` (DrugExposure) | 128 |
| 23 | `OBA:VT0001253` (MeasurementObservation) + `VANDF:HS500` (DrugExposure) | 128 |
| 24 | `OBA:VT0001259` (MeasurementObservation) + `VANDF:HS500` (DrugExposure) | 128 |
| 25 | `OBA:VT0010540` (MeasurementObservation) + `VANDF:HS500` (DrugExposure) | 128 |
| 26 | `OMOP:35609491` (MeasurementObservation) + `VANDF:HS500` (DrugExposure) | 128 |
| 27 | `OMOP:36303297` (MeasurementObservation) + `VANDF:HS500` (DrugExposure) | 128 |
| 28 | `OMOP:37393605` (MeasurementObservation) + `VANDF:HS500` (DrugExposure) | 128 |
| 29 | `OMOP:4087501` (MeasurementObservation) + `VANDF:HS500` (DrugExposure) | 128 |
| 30 | `OMOP:4138462` (MeasurementObservation) + `VANDF:HS500` (DrugExposure) | 128 |
| 31 | `OMOP:4154347` (MeasurementObservation) + `VANDF:HS500` (DrugExposure) | 128 |
| 32 | `OMOP:4156660` (MeasurementObservation) + `VANDF:HS500` (DrugExposure) | 128 |
| 33 | `OMOP:4166120` (MeasurementObservation) + `VANDF:HS500` (DrugExposure) | 128 |
| 34 | `OMOP:4282779` (MeasurementObservation) + `VANDF:HS500` (DrugExposure) | 128 |
| 35 | `OMOP:42872742` (MeasurementObservation) + `VANDF:HS500` (DrugExposure) | 128 |
| 36 | `VANDF:HS500` (DrugExposure) | 128 |
| 37 | `MONDO:0004995` (Condition) + `VANDF:HS500` (DrugExposure) | 118 |
| 38 | `MONDO:0005044` (Condition) + `VANDF:HS500` (DrugExposure) | 85 |
| 39 | `MONDO:0002679` (Condition) + `OMOP:4282779` (MeasurementObservation) | 80 |
| 40 | `MONDO:0005044` (Condition) + `OBA:2051979` (MeasurementObservation) | 60 |
| 41 | `MONDO:0011057` (Condition) + `VANDF:HS500` (DrugExposure) | 58 |
| 42 | `ATC:C10AA` (DrugExposure) + `MONDO:0005294` (Condition) | 47 |
| 43 | `HP:0004420` (Condition) + `MONDO:0005044` (Condition) | 41 |
| 44 | `MONDO:0002679` (Condition) + `MONDO:0005044` (Condition) | 40 |
| 45 | `MONDO:0005044` (Condition) + `RxCUI:203344` (DrugExposure) | 27 |
| 46 | `HP:0002625` (Condition) + `MONDO:0005399` (Condition) | 17 |
| 47 | `ATC:A10` (DrugExposure) + `RxCUI:203344` (DrugExposure) | 10 |

These counts were also computed from the release files with the service's rules (PRESENT, ONESELF for conditions, closure expansion). 47 of 47 rows agree within the noise of 3, so the database holds the same data as the files.

## 7. Data limits to keep in mind when testing

- **Race and ethnicity codes.** 87 participants have race `OMOP:45877986` and 43 have ethnicity `OMOP:45877986`. The service maps `OMOP:8552` to `UNKNOWN`, so `race: [UNKNOWN]` matches nobody and a response can show the raw code. This is a mapping problem in the data, not a query problem.
- **Missing demography.** 8 participants have no sex and 162 have no ethnicity, so they match no `sex` or `ethnicity` filter.
- **Family history** exists for two concepts only: `MONDO:0005098` and `MONDO:0005267`, and the second is too small to report.
- **No drug hierarchy.** The closure has no ATC parents above the data, so a drug class term matches only its own records. Conditions do have a hierarchy: `MONDO:0004995` expands to 40 descendants.
- **Unmapped measurement concepts.** 13 concepts are missing from `observation-types.json`, and any response that includes one fails the profile check: `OMOP:37311566`, `OMOP:4166120`, `OBA:2045303`, `OMOP:4041720`, `OMOP:4189511`, `OBA:2100050`, `OMOP:4041722`, `OBA:VT0000199`, `OMOP:3006315`, `OMOP:3013115`, `OMOP:37208699`, `OMOP:40761106`, `OMOP:43020498`. Avoid them in filters and focus.
- **Closure and ages.** The hierarchy examples use the release's `term_closure` and the age examples use its age-at-index values. If the database holds ages or a closure from another load, the counts will differ.

## 8. How the numbers were produced, and what is unchecked

The figures come from reading the harmonized record files of the six studies and applying each filter with the service's own rules: closure expansion, default status PRESENT and relationship ONESELF, exact unit and operator handling, `gte` inclusive and `lt` exclusive. Each filter was then compiled by the real `SearchFilter` and `SearchProfileContract`, and the three documents were validated by graphql-java against the schema.

Checked against the database: the answers served from published rows (the open route, and authenticated queries with one term), read from `hm.public_summary`.

Not checked: the live authenticated queries (age, sex, race, ethnicity, `or`, `not`, numeric measurements, three or more terms, visualization). Their counts, noise and any withheld result are unconfirmed. Run a few and compare with "matches in the files"; a gap above 3 points to a data or closure mismatch rather than noise.
