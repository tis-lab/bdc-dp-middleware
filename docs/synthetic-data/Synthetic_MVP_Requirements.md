# Synthetic data requirements for Data Portal MVP

Updated December 8, 2026. Includes explicit condition-relationship fixtures and current-versus-planned age behavior.

## Scope and purpose
Generate six additional synthetic studies with 300 distinct participants each: 1,800 new participants. Use distinct participant/person IDs across these studies and the existing release unless a separately documented duplicate-person test is intentional. Preserve the existing datasets. These are functional demonstration fixtures, not epidemiological prevalence estimates.

This checklist uses the middleware dev catalogs (catalog release hv-1d45e28), policy/disclosure-policy.yaml (version 2, draft), and schema/db/hm_index.sql and metadata.sql.

## 1. Required delivery
- Six named ResearchStudy objects; 300 valid Participant objects per study; consistent Person, Demography, Visit and other supporting references required by the pinned BDCHM schema.
- Condition, Procedure and MeasurementObservation records.
- Complete sex, race, ethnicity and curated baseline-age coverage for the principal demonstration population. Missing/unknown/conflicting values belong in documented test fixtures.
- Valid participant, study, visit and consent-group relationships. No dangling references, duplicate IDs or orphan events.
- A pinned schema version, catalog version, vocabulary versions, release ID, generator version and random seed.
- A concept coverage file, study/variable mapping file, ontology closure source and expected-results test manifest.
- Synthetic consent-group definitions and explicit test eligibility decisions supplied/approved by the responsible curator. Do not infer eligibility from the existence of a participant or invent real access permissions.

## 2. Concept and measurement coverage
Recommended generation target across the six studies: at least 25 distinct condition concepts, 25 distinct procedure concepts and eight numeric measurement concepts. These are recommended test targets, not existing schema constraints. More than 20 conditions/procedures allows actual ranking/truncation testing. Populate the common demonstration concepts in every study; distribute less-common concepts across studies to test availability differences.

### Strict MVP clinical concepts
| Concept | Required representation |
|---|---|
| Hypertension | HP:0000822 is present in the UI catalog. Populate directly or supply a verified mapping used by the loader/query; do not assume another hypertension code automatically matches it. |
| Diabetes mellitus | MONDO:0005015 is present in the UI catalog. Provide adequate directly matching participants and/or verified descendant coverage. Include type-specific diabetes concepts selected from the catalog. |
| Coronary artery bypass graft | Required Procedure for the exclusion example. Confirm the exact catalog procedure code from its source mapping before generation; do not substitute a coronary disease Condition. |
| Systolic blood pressure | OMOP:4152194, numeric values in mmHg. Must be actually present. |
| Diastolic blood pressure | OMOP:4154790, numeric values in mmHg. |
| Glucose | OMOP:4156660, numeric values in mg/dL; verify the source definition before describing it as fasting glucose. |
| HbA1c | OMOP:4184637, numeric values in %. |

These four measurement IDs exist as observation entries in the inspected catalog. Catalog labels are not populated for all OMOP entries; preserve source provenance and obtain authoritative labels rather than deriving clinical meaning from the number.

Also preserve coverage of existing demonstration conditions MONDO:0005148 and MONDO:0005252, subject to the selected vocabulary version. Do not treat them as aliases of every diabetes or hypertension code.

### Additional measurements recommended
Weight (OMOP:3025315, kg), height (OMOP:3036277, cm), BMI (OMOP:3038553, kg/m2), and one additional catalog-approved laboratory measurement bring the target to eight. Retain other existing measurement concepts if useful. Confirm exact units and mappings against the schema/catalog; no implicit unit conversion.

For each core measurement:
- Aim for at least 240 participants per study with usable numeric observations.
- Include values below, exactly at and above the demonstrated threshold, including SBP 129, 130 and 131.
- Include a broad distribution, decimals, repeated observations and tied values.
- Provide at least 30 participants per study with one below-threshold and another above-threshold SBP observation to test ANY semantics and participant deduplication.
- Include a documented group without a measurement to distinguish “not measured” from a numeric zero.
- Include at least 30 usable values within each principal demonstration cohort for quartile testing. Agree the observation-selection rule and quartile algorithm before asserting expected quartiles.
- Put malformed units, nonnumeric values and invalid records in separate negative-test files; do not silently load invalid data into the main corpus.

## 3. UI catalog alignment
The inspected catalogs contain 305 integrated-variable entries: 74 condition, 7 procedure, 116 observation and 108 drugexposure entries. Entries are not necessarily unique clinical concepts. Drug exposure is outside this MVP.

The attached catalog_coverage_inventory.csv records the actual entries, exact concept IDs and integrated variable IDs. TO_SELECT means generation has not yet been agreed; it does not mean records are already available.

For each selected concept, record: vocabulary version, authoritative label, BDCHM class, integrated-variable ID, synthetic source-variable ID, unit/operator where relevant, studies containing records, expected distinct-participant counts, and whether matching is direct or through closure.

The seven current Procedure entries are OMOP:1242799, OMOP:4044550, OMOP:4178405, OMOP:4184832, OMOP:4223020, OMOP:4336464 and OMOP:45772840. Their catalog concept labels are blank. Confirm the CABG mapping from the source definitions. To test a top-20 procedure chart with more than 20 entries, curate additional procedure concepts and arrange their catalog/term mappings separately.

Do not reuse ARIC/FHS/WHI or other real source-study IDs as the identities of the new synthetic studies. Preserve the catalog's source provenance and add explicit synthetic mappings.

Do not promise data for every Monarch autocomplete result. Provide an agreed MVP selection list and release-specific availability information; broader vocabulary results may legitimately have no data.

## 4. Deliberate cohort overlap
Use the following reference distribution in at least one 300-person study, with similar adequately sized but varied populations in the others:

| Group | Participants |
|---|---:|
| Hypertension and diabetes | 60 |
| Hypertension only | 60 |
| Diabetes only | 40 |
| Neither | 140 |
| Total | 300 |

Expected unsuppressed internal reference counts:
- INCLUDE hypertension: 120.
- INCLUDE diabetes: 100.
- INCLUDE hypertension AND diabetes: 60.
- INCLUDE hypertension OR diabetes: 160.
- EXCLUDE hypertension AND diabetes means NOT(H AND D): 240.
- EXCLUDE hypertension OR diabetes means NOT(H OR D): 140.
- Assign CABG to 30 participants: excluding CABG leaves 270.

Counts refer to distinct matching Participants, not event records. For MVP exclusion, “not present” means no qualifying matching event in the loaded study population; it is not clinical proof of absence. Document treatment of explicit ABSENT/UNKNOWN and family-history records.

Within the H-and-D population, deliberately reserve at least 30 participants per study who simultaneously have:
- the agreed age range;
- MALE sex;
- the chosen race;
- the chosen ethnicity;
- qualifying SBP at or above 130 mmHg.

Create a second documented combination for FEMALE and another race/ethnicity combination where feasible. Do not assign every demographic characteristic independently and hope the intersection is large enough.

Additional conditions/procedures should have varied frequencies, overlapping participants and ties near ranks 20/21. Aim for at least 30 matching participants for each showcased concept in a participating study. Not every concept must occur in every study.

## 5. Baseline age and demographics
The current DDL has both age_at_index_days and age_at_baseline_days. It explicitly describes baseline age as whole years × 365 and includes baseline_visit_id and hm.study_baseline.

Generate a curated baseline visit per study and enough source information for the loader to populate age_at_baseline_days correctly. Preserve index age separately. Do not copy index age into baseline age without an explicit documented equivalence.

Include ages below 40, 40, inside the interval, 75 and above 75, plus 90+ for the policy's open-ended age bin. Agree whether “40–75” means completed ages 40 through 75: with the current whole-years ×365 convention, that can be represented by >=14600 and <27740 days. Do not present this as exact elapsed calendar age.

Use existing SexEnum for the MVP “Gender” control, as agreed: do not invent gender identity from sex. Include the supported race and ethnicity enums, multiracial records and explicit unknown/missing cases. Ensure the main showcased categories have useful counts; isolate rare-category suppression tests when needed.

## 5A. Condition relationships and status — required correctness fixtures

The current default condition query selects PRESENT records with relationship_to_participant = ONESELF. A parent's or sibling's condition must not satisfy that default. Explicit authenticated relationship filters are supported by the current compiler, but broader family-history UI behavior is future work requiring end-to-end testing.

### Main demonstration population
- Explicitly populate ONESELF for the participant's own Condition records; do not rely on a missing relationship being defaulted by the loader.
- Keep the hypertension/diabetes reference counts in section 4 based on PRESENT + ONESELF evidence, including verified descendants where applicable.
- Family-history records remain associated with the participant being assessed. Do not create extra cohort participants for relatives merely to represent family history.
- Relationship and status are separate dimensions. ABSENT is a condition status, not a relationship and not the same as having no matching record.

### Required fixture matrix
Use one selected condition CURIE consistently across this matrix. Record the exact cohort membership and counts in the internal manifest. These groups may be allocated within the six studies; they do not require additional participants beyond the agreed 1,800.

| Fixture | Records for the selected condition | Default PRESENT + ONESELF match? | Purpose |
|---|---|---|---|
| Own condition only | PRESENT, ONESELF | Yes | Normal MVP inclusion |
| Relative condition only | PRESENT, NATURAL_MOTHER or NATURAL_FATHER | No | Prevent family history from inflating own-condition counts |
| Own and relative condition | Separate PRESENT records for ONESELF and the chosen relative | Yes, once | Participant deduplication |
| No matching condition | No record for that concept or its qualifying descendants | No | Exclusion means no qualifying evidence |
| Explicitly absent own condition | ABSENT, ONESELF, without a PRESENT own record | No | Distinguish recorded absence from missing records |
| Historical own condition | HISTORICAL, ONESELF, without a PRESENT own record | No | Historical evidence requires explicit selection |
| Unknown status | UNKNOWN, ONESELF, without a PRESENT own record | No | Unknown is not present |
| Missing relationship | PRESENT record with relationship omitted, only if valid under the pinned schema | No intended default match | Verify loader preserves missingness rather than coercing it to ONESELF |

Use valid FamilyRelationshipEnum values from the pinned schema. Examples in the inspected dev schema include ONESELF, NATURAL_PARENT, NATURAL_FATHER, NATURAL_MOTHER, NATURAL_SIBLING, NATURAL_BROTHER, NATURAL_SISTER, NATURAL_CHILD and BLOOD_RELATIVE. There is no UNKNOWN relationship member in that enum: do not invent one. If omission is invalid for the pinned record schema, keep that case in a separate expected-rejection fixture instead of the loadable corpus.

Do not assume NATURAL_PARENT automatically matches NATURAL_MOTHER or NATURAL_FATHER. Current relationship selection is an explicit value comparison; broader relationship grouping would need an agreed API rule.

### Expected checks
1. Default condition filtering matches only qualifying PRESENT + ONESELF records.
2. A relative-only record does not make a participant match the default condition filter.
3. Explicit authenticated filtering for the chosen relative matches the relative-only and own-plus-relative groups, counting each participant once.
4. A participant with repeated own records or several affected relatives is not counted repeatedly.
5. Negating the default condition predicate includes participants without qualifying PRESENT + ONESELF evidence; it does not establish clinical absence.
6. Explicit ABSENT, HISTORICAL and UNKNOWN status queries are tested separately from the default.
7. A combined case such as own hypertension AND mother's diabetes has a known exact expected result.
8. Missing relationships are not silently normalized to ONESELF during ingestion or publication. If an existing loader does so, report the gap rather than adjusting the reference result to hide it.

For a family-history demonstration intended to display counts, aim for at least 30 qualifying participants in the selected study/cohort. Small edge-case fixtures can remain small and may correctly be suppressed by the API. Always distinguish exact internal verification counts from obfuscated or withheld API results.

Future family-history UI support, multi-relationship selection, relationship-group expansion and temporal family-history criteria are not added to the MVP scope by this request. These fixtures protect current behavior and provide a foundation for later work.

## 6. Closure and PostgreSQL loading
Supply versioned, authoritative ancestor/descendant relationships and self edges. Include at least three tested hierarchies with two or more populated children, a grandchild, an unrelated concept and overlapping membership. Parent matches must count a participant once even when several descendants match.

An equivalence/cross-vocabulary mapping is not automatically an ancestor relationship. Do not create hierarchy edges from labels or guess that HP and MONDO concepts are interchangeable.

The loader should populate the existing DDL objects without schema/role changes:
- Core: hm.participant_ordinal, hm.participant_attribute, hm.event.
- Baseline/consent support: hm.study_baseline and hm.group_range where the existing grouping/contiguity requirements are satisfied.
- Derived search: hm.term_closure, hm.term_member, hm.public_summary.
- Validation: genuine hm.release_check results for the new release; never mark a check passed without running it.
- Metadata as applicable: catalog.release, term, term_closure, study, variable_mapping, consent_group, consent_group_eligibility, term_availability and the applicable stigmatizing-concept classification.

## 7. Policy-specific test data and publication
Current dev policy is version 2, status draft. It specifies minimum count 10, proposed deterministic integer noise −3 through +3, participant-union totals, remainder suppression and public fixed-table overlap checking.

Therefore:
- Reference counts in the generation manifest are exact internal verification counts. API counts may differ or be withheld.
- Both public and authenticated responses require the appropriate obfuscation/suppression. Authentication does not imply exact counts.
- Target at least 30 participants in showcased intersections, but validate the resulting published table: being above 10 alone does not guarantee release because overlap/remainder checks can still withhold a result.
- Include separate boundary fixtures with counts 0, 1, 9, 10 and 11, small complements, overlapping race categories and repeated-event duplicates.
- Include test eligibility exclusions and an eligibility-version change to validate stale publication detection. Eligibility must be explicit and curated.
- Include one curated restricted/stigmatizing concept fixture if the classification is available; do not invent a clinical classification.
- Published summaries must contain no participant/record references or event-level records.
- Public demonstrations use unfiltered, single-concept and supported two-concept AND publication rows. Public refinement and visualization remain unavailable. OR/NOT and numeric/demographic refinement demonstrations belong to authenticated access.
- Policy stage 2 uses the public publication pool even for authenticated users; stages 3–5 use counting as specified. Do not assume every auth request should bypass publication.


Full policy enforcement is excluded from the MVP scope, but the exclusion must be explicit: query budgets, per-account/history overlap checks, policy approval and other outstanding controls cannot be declared complete merely because cell suppression works.

## 8. Visualization requirements and remaining implementation work
- Conditions and procedures: rank distinct participants per concept, with deterministic tie ordering and >20 populated concepts for truncation tests.
- A participant can have several conditions/procedures; these counts do not form mutually exclusive pie slices. Agree a bar chart or clearly defined denominator/grouping before presenting percentages as a whole.
- Glucose, A1c and BP: retain numeric values and units; provide expected quartiles under an agreed rule (one baseline observation per participant versus all qualifying observations).
- Repeated observations must not inflate cohort participant counts.

## 9. Acceptance checklist
1. Schema validation passes; six studies and 1,800 new participants; all references resolve.
2. Main demographic/baseline fields load; malformed fixtures are rejected separately.
3. All required clinical concepts/units have directly verified database rows.
4. Single inclusion, AND, OR, both NOT variants and CABG exclusion match the exact internal reference manifest.
5. SBP >=130, age boundaries, each categorical filter and the full combined filter match reference counts.
6. Parent/child closure matches and deduplication pass.
7. Published overview and agreed public examples return policy-shaped results; intentionally suppressed examples remain suppressed.
8. Authenticated refinement produces results without exposing record identifiers or bypassing suppression.
9. Expected top-20 and quartile reference results are supplied, with any endpoint gaps explicitly recorded.
10. Existing studies remain intact; release metadata, eligibility and publication provenance are consistent.
11. The relationship/status matrix passes: relative-only records never inflate default own-condition counts, and missing relationships are not coerced to ONESELF.

Requested handoff: flat files, coverage inventory filled in for selected concepts, source/closure provenance, generation seed and command, schema validation report, per-study counts and exact internal expected query results. Middleware integration will separately verify policy-shaped API results.


## 10. Ownership and decisions before generation
- Shahim: generate schema-valid source data, deliberate overlaps, the relationship/status fixtures and exact internal expected results.
- Vocabulary/closure owner: confirm concept labels, the CABG identifier and pinned hierarchy sources; coordinate with Kevin on closure generation.
- Middleware/data-loading owners: validate projected fields, both age bases, database roles, closure use, publication and API behavior. These are integration checks, not claims that the generator implements policy enforcement.
- Agree the six study IDs, release ID, selected concepts and any baseline-age decisions before finalizing the corpus. Fill the attached catalog inventory rather than treating every catalog entry as mandatory.

## References
- Middleware dev schema: https://github.com/tis-lab/bdc-dp-middleware/tree/dev/schema
- Disclosure policy: https://github.com/tis-lab/bdc-dp-middleware/tree/dev/policy
- UI catalogs: https://github.com/tis-lab/bdc-dp-middleware/tree/dev/src/main/resources/harmonized/catalogs

Requirements above retain the existing MVP scope; they do not certify full disclosure-policy compliance.
