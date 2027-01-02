CREATE TABLE import_issues (
  trace uuid PRIMARY KEY,
  source text NOT NULL,
  code text NOT NULL,
  opened timestamptz NOT NULL DEFAULT now(),
  resolved timestamptz,
  resolved_by uuid REFERENCES users(id),
  CHECK ((resolved IS NULL) = (resolved_by IS NULL))
);
CREATE INDEX import_issues_queue ON import_issues ((resolved IS NOT NULL), opened DESC);
