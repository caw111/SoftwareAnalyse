CREATE INDEX source_observation_by_source_idx ON source_observation(source_id,task_id);
CREATE INDEX work_source_link_by_work_idx ON work_source_link(work_id,revision,source_id);
