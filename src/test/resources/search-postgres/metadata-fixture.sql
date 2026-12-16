-- DISPOSABLE TEST DATABASE ONLY.
INSERT INTO catalog.release(release,delta_version,schema_version,kg_version,status,loaded_at)
VALUES('demo-test',0,'synthetic','synthetic','loading',now());
INSERT INTO catalog.study(release,research_study_id,accession,title)
SELECT 'demo-test',id,'SYNTHETIC:'||id,id FROM unnest(ARRAY['study:one','study:two'])id;
INSERT INTO catalog.term(release,curie,label,ontology,ontology_version,bdchm_class,summary_class)
SELECT 'demo-test',term,term,'fixture','1',cls,cls||'Summary' FROM (VALUES
('HP:0000822','Condition'),('MONDO:0005015','Condition'),('SNOMED:232717009','Procedure'),
('OMOP:4152194','MeasurementObservation'),('RXNORM:1','DrugExposure'))v(term,cls);
INSERT INTO catalog.release(release,delta_version,schema_version,kg_version,status,loaded_at)
VALUES('viz-test',0,'synthetic','synthetic','loading',now());
INSERT INTO catalog.study(release,research_study_id,accession,title) VALUES ('viz-test','study:visual','SYNTHETIC:visual','Visualization fixture');
