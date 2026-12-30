CREATE TABLE import_run (
  id            bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  file_name     text NOT NULL,
  file_sha256   text NOT NULL,
  snapshot_date date NOT NULL,
  status        text NOT NULL CHECK (status IN ('RUNNING', 'SUCCESS', 'FAILED')),
  rows_read     int,
  rows_loaded   int,
  error         text,
  started_at    timestamptz NOT NULL,
  finished_at   timestamptz
);

CREATE TABLE app (
  product_id       uuid PRIMARY KEY,
  app_key          text NOT NULL,
  name             text NOT NULL,
  vendor_name      text NOT NULL,
  summary          text,
  tag_line         text,
  categories       text[] NOT NULL,
  publicly_visible boolean NOT NULL,
  first_seen       date NOT NULL,
  last_seen        date NOT NULL
);

-- Not unique: delisted apps are kept, and a new product could reuse their key.
CREATE INDEX app_app_key_idx ON app (app_key);

-- No unique constraint: the catalog has no version id, and a version number can
-- appear several times for the same app and hosting.
CREATE TABLE app_version (
  id              bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  product_id      uuid NOT NULL REFERENCES app,
  version_number  text NOT NULL,
  hosting         text NOT NULL,
  parent_software text[] NOT NULL,
  payment_model   text NOT NULL,
  version_status  text NOT NULL,
  released_at     date,
  is_beta         boolean NOT NULL,
  is_supported    boolean NOT NULL,
  is_connect      boolean NOT NULL,
  is_auto_update  boolean NOT NULL
);

CREATE INDEX app_version_lookup_idx ON app_version (product_id, hosting, version_number);
CREATE INDEX app_version_parent_software_idx ON app_version USING gin (parent_software);

CREATE TABLE app_metrics (
  product_id     uuid NOT NULL REFERENCES app,
  snapshot_date  date NOT NULL,
  install_count  bigint NOT NULL,
  download_count bigint NOT NULL,
  review_count   int NOT NULL,
  average_stars  numeric NOT NULL,
  review_score   numeric NOT NULL,
  PRIMARY KEY (product_id, snapshot_date)
);

CREATE TABLE change_log (
  id             bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  import_run_id  bigint NOT NULL REFERENCES import_run,
  product_id     uuid NOT NULL REFERENCES app,
  change_type    text NOT NULL CHECK (change_type IN (
    'APP_ADDED', 'APP_MISSING', 'APP_RETURNED', 'APP_CHANGED',
    'VERSION_ADDED', 'VERSION_REMOVED', 'VERSION_CHANGED')),
  hosting        text,
  version_number text,
  field          text,
  old_value      text, -- VERSION_REMOVED: the whole version as JSON
  new_value      text  -- VERSION_ADDED: the whole version as JSON
);

CREATE INDEX change_log_product_idx ON change_log (product_id, import_run_id);
CREATE INDEX change_log_run_idx ON change_log (import_run_id, change_type);
