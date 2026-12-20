ALTER TABLE analysis_run DROP CONSTRAINT analysis_run_status_check;
ALTER TABLE analysis_run
  ADD CONSTRAINT analysis_run_status_check
  CHECK (status IN ('queued', 'running', 'succeeded', 'failed', 'cancelled'));

ALTER TABLE analysis_run ADD COLUMN heartbeat_at timestamptz;
ALTER TABLE analysis_run ADD COLUMN cancel_requested_at timestamptz;

CREATE INDEX idx_analysis_run_status_finished_at ON analysis_run(status, finished_at);
