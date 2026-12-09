create table if not exists public.subscriptions (
  user_key text not null,
  profile_id text not null default '',
  id text not null,
  source_id text not null,
  -- Shown when the source isn't installed on the new phone ("Install X to get
  -- alerts"). Empty until the app fills it.
  source_name text not null default '',
  url text not null,
  title text not null,
  cover text,
  cover_headers jsonb,
  last_count integer not null default 0 check (last_count >= 0),
  mode text not null default 'anime',
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  primary key (user_key, profile_id, id),
  check (char_length(title) <= 500),
  check (char_length(url) <= 8000)
);

create index if not exists subscriptions_user_updated
  on public.subscriptions (user_key, updated_at);

alter table public.subscriptions enable row level security;
drop policy if exists subscriptions_own on public.subscriptions;
create policy subscriptions_own on public.subscriptions
  for all to authenticated using (user_key = (select auth.uid())::text)
  with check (user_key = (select auth.uid())::text);

-- ── notifications ────────────────────────────────────────────────────────────
-- `id` is the app's safe key for the notification id; `ref_id` is the real id
-- (announcement id, push id, or `ep:<source>|<url>|<number>` for an episode
-- alert), which a hashed key can't give back. `received_at` is the app's own
-- ordering stamp, in milliseconds.
create table if not exists public.notifications (
  user_key text not null,
  id text not null,
  ref_id text not null,
  title text not null,
  body text not null default '',
  type text not null default 'info',
  action_label text,
  action_url text,
  date text,
  image_url text,
  image_headers jsonb,
  source_id text,
  show_url text,
  mode text,
  seen boolean not null default false,
  received_at bigint not null default 0,
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  primary key (user_key, id),
  check (char_length(title) <= 500),
  check (char_length(body) <= 8000),
  check (char_length(ref_id) <= 8000)
);

create index if not exists notifications_user_updated
  on public.notifications (user_key, updated_at);

alter table public.notifications enable row level security;
drop policy if exists notifications_own on public.notifications;
create policy notifications_own on public.notifications
  for all to authenticated using (user_key = (select auth.uid())::text)
  with check (user_key = (select auth.uid())::text);


-- AnimePlex owns these tables. No public access or service-role key in the app.
alter table public.subscriptions add column owner_uuid uuid generated always as (user_key::uuid) stored references auth.users(id) on delete cascade;
alter table public.notifications add column owner_uuid uuid generated always as (user_key::uuid) stored references auth.users(id) on delete cascade;
create index subscriptions_owner_uuid on public.subscriptions(owner_uuid);
create index notifications_owner_uuid on public.notifications(owner_uuid);
revoke all on public.subscriptions, public.notifications from public, anon, authenticated;
grant select, insert, update on public.subscriptions, public.notifications to authenticated;
grant select, insert, update, delete on public.subscriptions, public.notifications to service_role;
create or replace function sync_private.enforce_animeplex_notify_cap()
returns trigger language plpgsql security definer set search_path = '' as $$
declare have bigint; cap integer := tg_argv[0]::integer;
begin
  perform pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended(tg_table_name || ':' || new.user_key, 0));
  if tg_table_name = 'subscriptions' then
    if exists (select 1 from public.subscriptions where user_key=new.user_key and profile_id=new.profile_id and id=new.id) then return new; end if;
    select count(*) into have from public.subscriptions where user_key=new.user_key;
  else
    if exists (select 1 from public.notifications where user_key=new.user_key and id=new.id) then return new; end if;
    select count(*) into have from public.notifications where user_key=new.user_key;
  end if;
  if have >= cap then raise exception 'Account row limit reached' using errcode='23514'; end if;
  return new;
end $$;
revoke all on function sync_private.enforce_animeplex_notify_cap() from public, anon, authenticated;
create trigger animeplex_subscription_cap before insert on public.subscriptions for each row execute function sync_private.enforce_animeplex_notify_cap(5000);
create trigger animeplex_notification_cap before insert on public.notifications for each row execute function sync_private.enforce_animeplex_notify_cap(20000);
create table public.viewer_profile_deletions (
 user_key text not null,
 profile_id text not null check (profile_id <> 'default'),
 owner_uuid uuid generated always as (user_key::uuid) stored references auth.users(id) on delete cascade,
 primary key(user_key, profile_id)
);
create index viewer_profile_deletions_owner_uuid on public.viewer_profile_deletions(owner_uuid);
alter table public.viewer_profile_deletions enable row level security;
create policy viewer_profile_deletions_own on public.viewer_profile_deletions for select to authenticated using (user_key=(select auth.uid())::text);
revoke all on public.viewer_profile_deletions from public, anon, authenticated;
grant select on public.viewer_profile_deletions to authenticated;
grant select, insert, delete on public.viewer_profile_deletions to service_role;
create function sync_private.animeplex_record_viewer_profile_deletion()
returns trigger language plpgsql security definer set search_path = '' as $$
begin
 if exists (select 1 from auth.users where id=old.user_key::uuid and deleted_at is null) then
   insert into public.viewer_profile_deletions(user_key,profile_id) values(old.user_key,old.profile_id) on conflict do nothing;
 end if;
 return old;
end $$;
revoke all on function sync_private.animeplex_record_viewer_profile_deletion() from public, anon, authenticated;
create trigger animeplex_record_viewer_profile_deletion after delete on public.viewer_profiles for each row when (old.profile_id <> 'default') execute function sync_private.animeplex_record_viewer_profile_deletion();
create function sync_private.animeplex_reject_deleted_viewer_profile()
returns trigger language plpgsql security definer set search_path = '' as $$
begin
 if exists (select 1 from public.viewer_profile_deletions where user_key=new.user_key and profile_id=new.profile_id) then
   raise exception 'This viewer profile was deleted' using errcode='23514';
 end if;
 return new;
end $$;
revoke all on function sync_private.animeplex_reject_deleted_viewer_profile() from public, anon, authenticated;
create trigger animeplex_reject_deleted_viewer_profile before insert or update on public.viewer_profiles for each row execute function sync_private.animeplex_reject_deleted_viewer_profile();
-- Include new records in the existing service-role-only account purge.
create or replace function public.animeplex_admin_purge_account(p_user_id uuid)
returns void language plpgsql security definer set search_path = pg_catalog as $$
declare v_user_key text := p_user_id::text;
begin
 if p_user_id is null or not exists (select 1 from auth.users where id=p_user_id and deleted_at is null) then raise exception 'User not found' using errcode='P0002'; end if;
 if exists (select 1 from public.admin_members where user_id=p_user_id) then raise exception 'Admin accounts cannot be deleted here' using errcode='42501'; end if;
 delete from sync_private.profile_pin_devices where user_key=v_user_key;
 delete from sync_private.profile_pin_grants where user_key=v_user_key;
 delete from sync_private.profile_pins where user_key=v_user_key;
 delete from sync_private.stremio_configurations where user_key=v_user_key;
 perform public.admin_purge_user_data(v_user_key,p_user_id);
 delete from public.notifications where user_key=v_user_key;
 delete from public.subscriptions where user_key=v_user_key;
 delete from public.viewer_profile_deletions where user_key=v_user_key;
end $$;
revoke all on function public.animeplex_admin_purge_account(uuid) from public, anon, authenticated;
grant execute on function public.animeplex_admin_purge_account(uuid) to service_role;
notify pgrst, 'reload schema';
