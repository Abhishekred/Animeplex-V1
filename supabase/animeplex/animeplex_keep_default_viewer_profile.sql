-- Protect the default viewer profile from direct authenticated app deletion.
-- Keep owner/service-role maintenance, SECURITY DEFINER admin cleanup and existing PIN guards intact.
create or replace function sync_private.animeplex_keep_default_viewer_profile()
returns trigger language plpgsql security invoker set search_path = '' as $$
begin
  if old.profile_id = 'default' and current_user = 'authenticated' then
    raise exception 'the default profile cannot be deleted' using errcode = '42501';
  end if;
  return old;
end;
$$;
revoke all on function sync_private.animeplex_keep_default_viewer_profile() from public;
create trigger animeplex_keep_default_viewer_profile
before delete on public.viewer_profiles
for each row execute function sync_private.animeplex_keep_default_viewer_profile();
