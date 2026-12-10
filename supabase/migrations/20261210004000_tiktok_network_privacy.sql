-- pg_net's queue contains server authorization headers, and responses may
-- contain private payloads. Supabase's existing extension grants allowed the
-- client roles to inspect/change these tables. Neither table is a client API.
-- Keep privileged schedulers/service access; prevent client read/tampering.
-- Read back ACLs: hosted supabase_admin grants can make these postgres REVOKEs
-- a warning/no-op. The required follow-up worker_tickets migration removes
-- permanent TikTok credentials/owner IDs from pg_net independently of ACLs.
revoke all on table net.http_request_queue, net._http_response from public, anon, authenticated;
grant select, insert, update, delete on table net.http_request_queue, net._http_response to service_role;
