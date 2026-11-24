-- 0028 migration journal version 1. Apply ONLY to an isolated rehearsal after
-- manual review; in production only after separate owner-approved deployment.
-- This is not run by responder startup or the 0028 Java CLI.
BEGIN;
CREATE TABLE IF NOT EXISTS public.migration0028_source (
    fragment_id bigint PRIMARY KEY REFERENCES public.fragment(id),
    journal_schema_version integer NOT NULL DEFAULT 1 CHECK (journal_schema_version = 1),
    input_identity text NOT NULL,
    plan_sha256 varchar(64) NOT NULL,
    source_date date NOT NULL,
    original_version bigint NOT NULL,
    original_page_id bigint,
    original_html_sha256 varchar(64) NOT NULL,
    original_html text NOT NULL,
    post_html_sha256 varchar(64) NOT NULL,
    post_version bigint NOT NULL,
    image_id bigint NOT NULL REFERENCES public.image(id),
    destination_page_id bigint NOT NULL REFERENCES public.page(id),
    old_marquee_id bigint,
    committed_at timestamptz NOT NULL DEFAULT transaction_timestamp()
);
CREATE TABLE IF NOT EXISTS public.migration0028_image_occurrence (
    source_fragment_id bigint NOT NULL REFERENCES public.migration0028_source(fragment_id),
    ordinal integer NOT NULL CHECK (ordinal > 0),
    image_id bigint NOT NULL REFERENCES public.image(id),
    image_checksum varchar(64) NOT NULL,
    original_src_sha256 varchar(64) NOT NULL,
    post_caption text NOT NULL,
    post_link_url text,
    PRIMARY KEY (source_fragment_id, ordinal)
);
COMMIT;
