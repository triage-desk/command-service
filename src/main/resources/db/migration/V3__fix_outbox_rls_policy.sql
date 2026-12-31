-- V3: Fix outbox_events RLS policy to safely handle empty or 'system' app.current_tenant
-- PostgreSQL does not guarantee short-circuit evaluation of OR predicates, so casting
-- current_setting('app.current_tenant', true)::uuid directly fails on pooled connections
-- after a tenant-scoped transaction resets app.current_tenant to ''.

DROP POLICY IF EXISTS tenant_isolation_outbox ON outbox_events;

CREATE POLICY tenant_isolation_outbox ON outbox_events
    AS PERMISSIVE
    FOR ALL
    USING (
        current_setting('app.current_tenant', true) IS NULL
        OR current_setting('app.current_tenant', true) = ''
        OR current_setting('app.current_tenant', true) = 'system'
        OR tenant_id = NULLIF(NULLIF(current_setting('app.current_tenant', true), ''), 'system')::uuid
    )
    WITH CHECK (
        current_setting('app.current_tenant', true) IS NULL
        OR current_setting('app.current_tenant', true) = ''
        OR current_setting('app.current_tenant', true) = 'system'
        OR tenant_id = NULLIF(NULLIF(current_setting('app.current_tenant', true), ''), 'system')::uuid
    );
