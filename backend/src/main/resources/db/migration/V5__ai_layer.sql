CREATE TABLE ai_explanation (
  id uuid PRIMARY KEY,
  run_id uuid NOT NULL REFERENCES analysis_run(id) ON DELETE CASCADE,
  kind text NOT NULL CHECK (kind IN ('module', 'flow', 'finding')),
  target_key varchar(512) NOT NULL,
  provider text NOT NULL,
  model_id text NOT NULL,
  prompt_version text NOT NULL,
  context_version text NOT NULL,
  context_manifest jsonb NOT NULL,
  status text NOT NULL CHECK (status IN ('answered', 'insufficient_evidence')),
  body jsonb NOT NULL,
  input_tokens integer NOT NULL CHECK (input_tokens >= 0),
  output_tokens integer NOT NULL CHECK (output_tokens >= 0),
  cost_micros bigint NOT NULL CHECK (cost_micros >= 0),
  created_at timestamptz NOT NULL,
  UNIQUE (run_id, kind, target_key, provider, model_id, prompt_version, context_version)
);

CREATE TABLE ai_usage (
  id uuid PRIMARY KEY,
  user_id uuid NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
  run_id uuid REFERENCES analysis_run(id) ON DELETE SET NULL,
  request_kind text NOT NULL CHECK (request_kind IN ('module', 'flow', 'finding', 'question')),
  provider text NOT NULL,
  model_id text NOT NULL,
  status text NOT NULL CHECK (status IN ('reserved', 'succeeded', 'failed')),
  prompt_tokens integer NOT NULL DEFAULT 0 CHECK (prompt_tokens >= 0),
  completion_tokens integer NOT NULL DEFAULT 0 CHECK (completion_tokens >= 0),
  total_tokens integer NOT NULL CHECK (total_tokens >= 0),
  cost_micros bigint NOT NULL DEFAULT 0 CHECK (cost_micros >= 0),
  created_at timestamptz NOT NULL
);

CREATE INDEX idx_ai_usage_user_created ON ai_usage(user_id, created_at);
CREATE INDEX idx_ai_usage_created ON ai_usage(created_at);
