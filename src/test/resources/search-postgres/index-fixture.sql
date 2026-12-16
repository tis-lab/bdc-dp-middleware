-- DISPOSABLE TEST DATABASE ONLY. Never run against a deployed release.
SELECT hm.create_release_partitions('demo-test');
INSERT INTO hm.participant_ordinal
SELECT 'demo-test',n,'participant:'||n,CASE WHEN n<=20 THEN 'study:one' ELSE 'study:two' END,'N/A'
FROM generate_series(1,40)n;
INSERT INTO hm.participant_attribute(release,ordinal,sex,race,ethnicity,age_at_baseline_days,age_at_index_days)
SELECT 'demo-test',n,CASE WHEN n<=10 THEN 'OMOP:8507' WHEN n<=20 THEN 'MALE' ELSE 'FEMALE' END,
CASE WHEN n<=10 THEN ARRAY['OMOP:8527'] WHEN n<=20 THEN ARRAY['ASIAN']
 WHEN n<=30 THEN ARRAY['WHITE','OMOP:8515'] WHEN n<40 THEN ARRAY['UNKNOWN'] ELSE NULL END,
CASE WHEN n<=10 THEN 'OMOP:38003563' WHEN n<=20 THEN 'HISPANIC_OR_LATINO'
 WHEN n<40 THEN 'OMOP:38003564' ELSE NULL END,
CASE WHEN n=40 THEN NULL ELSE (30+n)*365 END,
CASE WHEN n=1 THEN 0 WHEN n=2 THEN 100 WHEN n=3 THEN 101 WHEN n=39 THEN NULL ELSE 75*365 END
FROM generate_series(1,40)n;
INSERT INTO hm.event(release,source_record_id,source_class,source_file,ordinal,age_start_slot,concept,status,relationship)
SELECT 'demo-test',concept||n,cls,'fixture',n,'age_at_event',concept,'PRESENT','OMOP:45884467'
FROM (VALUES ('HP:0000822','Condition',1,20),('MONDO:0005015','Condition',11,30),
 ('SNOMED:232717009','Procedure',1,10),('RXNORM:1','DrugExposure',1,20)) AS v(concept,cls,lo,hi)
CROSS JOIN LATERAL generate_series(lo,hi)n;
INSERT INTO hm.event(release,source_record_id,source_class,source_file,ordinal,age_start_slot,concept,value_numeric,unit)
SELECT 'demo-test','bp'||n,'MeasurementObservation','fixture',n,'age_at_observation','OMOP:4152194',100+n*2,'mmHg'
FROM generate_series(1,40)n;
INSERT INTO hm.event SELECT release,source_record_id||'duplicate',source_class,source_file,record_provenance,ordinal,
visit_id,age_start_days,age_end_days,age_start_slot,concept,status,relationship,value_numeric,value_operator,unit
FROM hm.event WHERE source_record_id='HP:00008221';
INSERT INTO hm.release_check
SELECT 'demo-test',check_name,0,0,true,now() FROM unnest(ARRAY[
 'participant_count','null_status','relationship_unmapped','demography_conflict','baseline_coverage',
 'unit_inconsistent','unit_missing','quantity_value_conflict','enum_value_invalid'])check_name;
INSERT INTO hm.public_summary(release,filter_terms,total_status,total_count,listed_studies,suppressed_study_count,facets)
SELECT 'demo-test',terms,'REPORTED',n,ARRAY['study:one','study:two'],0,
 '{"demographics":[{"id":"urn:test:sex","summarized_slot":"sex","count_mode":"OBFUSCATED","count_status":"REPORTED","participant_count":37,"values":[{"id":"urn:test:male","summarized_slot":"sex","sex":"MALE","count_mode":"OBFUSCATED","count_status":"REPORTED","participant_count":17}]}]}'::jsonb
FROM (VALUES ('{}'::text[],37),(ARRAY['HP:0000822'],17),(ARRAY['HP:0000822','MONDO:0005015'],7))v(terms,n);

-- Non-present evidence must not turn into a positive match. Participant 1 also has PRESENT.
INSERT INTO hm.event(release,source_record_id,source_class,source_file,ordinal,age_start_slot,concept,status,relationship)
SELECT 'demo-test','non-present-'||n,'Condition','fixture',n,'age_at_event','HP:0000822',status,'OMOP:45884467'
FROM (VALUES (1,'ABSENT'),(31,'ABSENT'),(32,'UNKNOWN'),(33,'HISTORICAL'))v(n,status);

INSERT INTO hm.release_check VALUES ('demo-test','public_facets',0,0,true,now()),('demo-test','overview_row',1,1,true,now());

-- Ancestors have no direct events: these fixtures exercise actual descendant resolution.
INSERT INTO hm.term_closure(release,ancestor,descendant) VALUES
 ('demo-test','TEST:condition-parent','HP:0000822'),
 ('demo-test','TEST:condition-parent','OMOP:4152194'),
 ('demo-test','TEST:measurement-parent','OMOP:4152194'),
 ('demo-test','TEST:procedure-parent','SNOMED:232717009');
SELECT hm.create_release_partitions('closure-other');
INSERT INTO hm.term_closure(release,ancestor,descendant) VALUES
 ('closure-other','TEST:condition-parent','MONDO:0005015');

-- Visualization fixtures: every quartile has 40 participants, with two consent groups.
SELECT hm.create_release_partitions('viz-test');
INSERT INTO hm.participant_ordinal
SELECT 'viz-test',n,'viz:participant:'||n,'study:visual',CASE WHEN n<=80 THEN 'group:A' ELSE 'group:B' END
FROM generate_series(1,160)n;
INSERT INTO hm.release_check SELECT 'viz-test',check_name,expected,actual,passed,checked_at
FROM hm.release_check WHERE release='demo-test';
INSERT INTO hm.event(release,source_record_id,source_class,source_file,ordinal,age_start_slot,concept,status,relationship)
SELECT 'viz-test','condition-'||concept||'-'||n,'Condition','fixture',n,'age_at_event','TEST:C'||lpad(concept::text,2,'0'),'PRESENT','ONESELF'
FROM generate_series(1,160)n CROSS JOIN generate_series(1,25)concept;
INSERT INTO hm.event(release,source_record_id,source_class,source_file,ordinal,age_start_slot,concept,status,relationship)
SELECT 'viz-test','family-'||n,'Condition','fixture',n,'age_at_event','TEST:family','PRESENT','NATURAL_MOTHER' FROM generate_series(1,160)n;
INSERT INTO hm.event(release,source_record_id,source_class,source_file,ordinal,age_start_slot,concept,status)
SELECT 'viz-test','absent-'||n,'Procedure','fixture',n,'age_at_event','TEST:absent','ABSENT' FROM generate_series(1,160)n;
INSERT INTO hm.event(release,source_record_id,source_class,source_file,ordinal,age_start_slot,concept,status)
SELECT 'viz-test','procedure-'||n,'Procedure','fixture',n,'age_at_event','TEST:procedure','PRESENT' FROM generate_series(1,160)n;
INSERT INTO hm.event(release,source_record_id,source_class,source_file,ordinal,age_start_slot,concept,age_start_days,value_numeric,unit)
SELECT 'viz-test','new-'||n,'MeasurementObservation','fixture',n,'age_at_observation','OMOP:4152194',20000,n,'mm[Hg]' FROM generate_series(1,160)n;
INSERT INTO hm.event(release,source_record_id,source_class,source_file,ordinal,age_start_slot,concept,age_start_days,value_numeric,unit)
SELECT 'viz-test','old-'||n,'MeasurementObservation','fixture',n,'age_at_observation','OMOP:4152194',19000,1000+n,'mm[Hg]' FROM generate_series(1,160)n;
-- Readings that cannot place a participant: a bound (greater than 9999) is not an exact value and a reading with
-- no unit has no scale. If either counted, the quartile cuts of the BP chart would move.
INSERT INTO hm.event(release,source_record_id,source_class,source_file,ordinal,age_start_slot,concept,age_start_days,value_numeric,value_operator,unit)
SELECT 'viz-test','bound-'||n,'MeasurementObservation','fixture',n,'age_at_observation','OMOP:4152194',21000,9999,'GREATER_THAN','mm[Hg]' FROM generate_series(1,160)n;
INSERT INTO hm.event(release,source_record_id,source_class,source_file,ordinal,age_start_slot,concept,age_start_days,value_numeric,unit)
SELECT 'viz-test','nounit-'||n,'MeasurementObservation','fixture',n,'age_at_observation','OMOP:4152194',22000,8888,NULL FROM generate_series(1,160)n;
-- Each participant has two exact BP readings (n and 1000+n), so the cuts come from 320 readings and a participant
-- is in two bins. A separate unit stays separate; equal measurements produce one open bin.
INSERT INTO hm.event(release,source_record_id,source_class,source_file,ordinal,age_start_slot,concept,value_numeric,unit)
SELECT 'viz-test','unit-'||n,'MeasurementObservation','fixture',n,'age_at_observation','OMOP:4152194',12,'kPa' FROM generate_series(1,160)n;
-- A reading without a number is skipped and does not hide the numeric one beside it: HbA1c is 7 for everyone.
INSERT INTO hm.event(release,source_record_id,source_class,source_file,ordinal,age_start_slot,concept,age_start_days,value_numeric,unit)
SELECT 'viz-test','a1c-old-'||n,'MeasurementObservation','fixture',n,'age_at_observation','OMOP:4184637',19000,7,'%' FROM generate_series(1,160)n;
INSERT INTO hm.event(release,source_record_id,source_class,source_file,ordinal,age_start_slot,concept,age_start_days,unit)
SELECT 'viz-test','a1c-new-'||n,'MeasurementObservation','fixture',n,'age_at_observation','OMOP:4184637',20000,'%' FROM generate_series(1,160)n;
-- A smaller condition-defined cohort proves all chart queries reuse the filter.
INSERT INTO hm.event(release,source_record_id,source_class,source_file,ordinal,age_start_slot,concept,status,relationship)
SELECT 'viz-test','subset-'||n,'Condition','fixture',n,'age_at_event','TEST:subset','PRESENT','ONESELF' FROM generate_series(1,80)n;
-- Readings count whether or not they are timed, and repeats at one age all count (two readings each).
INSERT INTO hm.event(release,source_record_id,source_class,source_file,ordinal,age_start_slot,concept,value_numeric,unit)
SELECT 'viz-test','egfr-'||n||'-'||i,'MeasurementObservation','fixture',n,'age_at_observation','OMOP:37208635',60+i,'mL/min'
FROM generate_series(1,160)n CROSS JOIN generate_series(1,2)i;
INSERT INTO hm.event(release,source_record_id,source_class,source_file,ordinal,age_start_slot,concept,age_start_days,value_numeric,unit)
SELECT 'viz-test','albumin-'||n||'-'||i,'MeasurementObservation','fixture',n,'age_at_observation','OBA:VT0002871',20000,30+i,'mg/L'
FROM generate_series(1,160)n CROSS JOIN generate_series(1,2)i;
