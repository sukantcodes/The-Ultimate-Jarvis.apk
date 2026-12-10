-- Allow authenticated website administrators to append immutable audit records.
-- Updates and deletes remain denied.
create policy website_audit_admin_insert on public.website_admin_audit_logs
for insert to authenticated
with check (admin_id = auth.uid() and public.is_website_admin(array['owner','editor','support']));
