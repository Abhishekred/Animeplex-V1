-- Source: 001_tables.sql
-- Comments: tables. Run after the sync migrations, on the same database.
-- Nothing here is exposed to the app directly. The app only calls the
-- public.comments_* functions (002), which do every check in one transaction.

create schema if not exists comments_private;
revoke all on schema comments_private from public;

-- One row per account, created the first time the account touches comments.
-- The role lives here, never in the login token's editable user data.
create table if not exists comments_private.account_roles (
  user_key text primary key,
  role text not null default 'user' check (role in ('user', 'mod', 'admin')),
  comment_banned_until timestamptz,          -- 'infinity' = permanent
  rules_accepted_at timestamptz,
  verified_at timestamptz,                   -- set when a Discord or Telegram identity is linked (link_identity in 005)
  created_at timestamptz not null default now()
);

create table if not exists comments_private.comments (
  id bigint generated always as identity primary key,
  user_key text not null,
  profile_id text not null,
  app_id text not null default 'animeplex',
  subject_key text not null check (char_length(subject_key) <= 120),
  parent_id bigint references comments_private.comments (id),
  body text not null check (char_length(body) between 1 and 500),
  status text not null default 'visible' check (status in ('visible', 'hidden', 'deleted')),
  is_spoiler boolean not null default false,
  pinned boolean not null default false,
  needs_review boolean not null default false,   -- soft word match: stays visible, waits in the mod queue
  vote_score integer not null default 0,
  reply_count integer not null default 0,
  report_count integer not null default 0,
  restored_at timestamptz,                       -- reports before this no longer count towards auto-hide
  created_at timestamptz not null default now(),
  edited_at timestamptz
);
create index if not exists comments_by_subject_new on comments_private.comments
  (subject_key, created_at desc, id desc) where parent_id is null and status = 'visible';
create index if not exists comments_by_subject_top on comments_private.comments
  (subject_key, vote_score desc, id desc) where parent_id is null and status = 'visible';
create index if not exists comments_by_parent on comments_private.comments
  (parent_id, created_at, id) where parent_id is not null;
create index if not exists comments_by_show on comments_private.comments
  (subject_key text_pattern_ops) where status = 'visible';
create index if not exists comments_pinned on comments_private.comments (subject_key) where pinned;
create index if not exists comments_by_user on comments_private.comments (user_key, created_at desc);

-- Visible comments per thread, kept up to date by a trigger, so a show's counts are a tiny read.
create table if not exists comments_private.thread_counts (
  subject_key text primary key,
  n integer not null default 0
);
create index if not exists thread_counts_prefix on comments_private.thread_counts (subject_key text_pattern_ops);

create table if not exists comments_private.comment_edits (
  comment_id bigint not null references comments_private.comments (id),
  old_body text not null,
  edited_at timestamptz not null default now()
);

create table if not exists comments_private.votes (
  comment_id bigint not null references comments_private.comments (id),
  user_key text not null,
  value smallint not null check (value in (1, -1)),
  primary key (comment_id, user_key)
);

create table if not exists comments_private.reports (
  comment_id bigint not null references comments_private.comments (id),
  reporter_key text not null,
  reason text not null check (reason in ('spam', 'spoiler', 'abuse', 'other')),
  created_at timestamptz not null default now(),
  primary key (comment_id, reporter_key)
);

-- Blocking hides that whole account, so the person can't come back under another profile.
create table if not exists comments_private.blocks (
  blocker_key text not null,
  blocked_key text not null,
  primary key (blocker_key, blocked_key)
);

-- A ban remembered by identity (a hash of provider + id), so it survives the account being deleted.
create table if not exists comments_private.ban_records (
  identity_hash text primary key,
  comment_banned_until timestamptz not null
);

-- One Discord or Telegram identity can verify one account only.
create table if not exists comments_private.verified_identities (
  provider text not null check (provider in ('discord', 'telegram')),
  provider_id text not null,
  user_key text not null,
  created_at timestamptz not null default now(),
  primary key (provider, provider_id)
);
create index if not exists verified_identities_by_user on comments_private.verified_identities (user_key);

-- One-time codes that tie a Discord/Telegram login back to the app account that asked for it.
create table if not exists comments_private.link_codes (
  code_hash text primary key,
  user_key text not null,
  provider text not null check (provider in ('discord', 'telegram')),
  created_at timestamptz not null default now(),
  used_at timestamptz
);
create index if not exists link_codes_by_user on comments_private.link_codes (user_key, created_at desc);

-- The public name on comments: one per account. Uniqueness (ignoring case and look-alikes) is added in 006.
create table if not exists comments_private.usernames (
  user_key text primary key,
  username text not null,
  changed_at timestamptz not null default now()
);

create table if not exists comments_private.mod_log (
  id bigint generated always as identity primary key,
  actor_key text not null,
  action text not null,
  target text,
  note text,
  created_at timestamptz not null default now()
);

-- Kill switch: a show prefix ('mal:123'), one thread ('mal:123:ep:5') or '*' for everything.
create table if not exists comments_private.comment_flags (
  subject_key text primary key,
  created_by text not null,
  created_at timestamptz not null default now()
);

-- Tunable numbers, changeable on the server without an app release.
create table if not exists comments_private.settings (
  key text primary key,
  value integer not null
);
insert into comments_private.settings (key, value) values
  ('per_minute', 5), ('per_day', 30),
  ('new_per_minute', 2), ('new_account_hours', 24),
  ('edit_minutes', 15), ('report_hide_at', 3), ('max_links', 1)
on conflict do nothing;

-- Word filter. 'hard' rejects the comment; 'soft' keeps it visible and queues it for a mod.
-- loose = match inside a word after stripping spaces and look-alike characters.
-- The list itself is data, filled on the server, never kept in the repo.
create table if not exists comments_private.word_rules (
  id bigint generated always as identity primary key,
  pattern text not null,
  kind text not null check (kind in ('hard', 'soft')),
  loose boolean not null default false
);

-- Profile names that look official. exact = whole name only, otherwise "contains".
create table if not exists comments_private.blocked_names (
  name text primary key,
  exact boolean not null default false
);
insert into comments_private.blocked_names (name, exact) values
  ('admin', false), ('moderator', false), ('staff', false), ('animeplex', false),
  ('support', false), ('owner', false), ('mod', true), ('captain', true), ('home', true)
on conflict do nothing;

-- No grants on purpose: only the security-definer functions in 002 can touch these.


-- Source: 002_functions.sql
-- Comments: the functions the app calls (public.comments_*) and their helpers.
-- Every rule is checked here, in one transaction. The app only shows or hides buttons.
-- Errors use PostgREST custom codes: PT401 not signed in, PT403 not allowed,
-- PT422 bad input, PT429 too fast. The message is a short code the app maps to text.

-- ---------- helpers (comments_private) ----------

create or replace function comments_private.fail(p_state text, p_code text, p_detail text default null)
returns void language plpgsql set search_path = '' as $$
begin
  if p_detail is null then
    raise exception using errcode = p_state, message = p_code;
  end if;
  raise exception using errcode = p_state, message = p_code, detail = p_detail;
end;
$$;

create or replace function comments_private.uid()
returns text language plpgsql stable set search_path = '' as $$
declare v text := sync_private.jwt_user_key();
begin
  if v is null or v = '' then
    perform comments_private.fail('PT401', 'NOT_SIGNED_IN');
  end if;
  return v;
end;
$$;

create or replace function comments_private.setting(p_key text)
returns integer language sql stable set search_path = '' as $$
  select value from comments_private.settings where key = p_key;
$$;

-- lowercase, look-alikes mapped (0 1 3 4 5 7 @ $), everything but letters and digits dropped
create or replace function comments_private.norm(p_text text)
returns text language sql immutable set search_path = '' as $$
  select regexp_replace(translate(lower(p_text), '01345@$7', 'oieasast'), '[^a-z0-9]', '', 'g');
$$;

-- first call makes the account's row; later calls do nothing
create or replace function comments_private.touch_account(p_uid text)
returns void language sql set search_path = '' as $$
  insert into comments_private.account_roles (user_key) values (p_uid) on conflict do nothing;
$$;

-- "new" = we first saw this account less than new_account_hours ago.
-- Our own row, never viewer_profiles.created_at: the app can write that column, so it can be faked.
-- (003 gives accounts that already exist their real age.)
create or replace function comments_private.is_new_account(p_uid text)
returns boolean language sql stable set search_path = '' as $$
  select coalesce(
    (select created_at from comments_private.account_roles where user_key = p_uid), now()
  ) > now() - make_interval(hours => comments_private.setting('new_account_hours'));
$$;

create or replace function comments_private.is_staff(p_uid text)
returns boolean language sql stable set search_path = '' as $$
  select exists (select 1 from comments_private.account_roles
                 where user_key = p_uid and role in ('mod', 'admin'));
$$;

create or replace function comments_private.is_paused(p_subject text)
returns boolean language sql stable set search_path = '' as $$
  select exists (
    select 1 from comments_private.comment_flags f
    where f.subject_key = '*' or f.subject_key = p_subject
       or p_subject like f.subject_key || ':%'
  );
$$;

create or replace function comments_private.valid_subject(p_subject text)
returns boolean language sql immutable set search_path = '' as $$
  select p_subject ~ '^(mal:[0-9]+:(ep|ch):[0-9]+(\.[0-9]+)?|tmdb:tv:[0-9]+:s[0-9]+e[0-9]+|tmdb:movie:[0-9]+)$';
$$;

-- null = fine, 'hard' = reject, 'soft' = keep but queue for a mod
create or replace function comments_private.word_check(p_body text)
returns text language sql stable set search_path = '' as $$
  select min(r.kind) from comments_private.word_rules r
  where case when r.loose
          then comments_private.norm(p_body) like '%' || comments_private.norm(r.pattern) || '%'
          else lower(p_body) ~ ('\m' || regexp_replace(lower(r.pattern), '([^a-z0-9 ])', '\\\1', 'g') || '\M')
        end;
$$;

create or replace function comments_private.link_count(p_body text)
returns integer language sql immutable set search_path = '' as $$
  select count(*)::integer from regexp_matches(p_body, '(https?://|www\.)', 'gi');
$$;

-- Strips control, zero-width and direction-override characters and squashes blank lines,
-- so a comment can't hide text, flip the layout or be a tall wall of newlines.
create or replace function comments_private.clean_body(p_text text)
returns text language sql immutable set search_path = '' as $$
  select btrim(regexp_replace(regexp_replace(
    regexp_replace(p_text, '[\u0001-\u0008\u000b\u000c\u000e-\u001f\u007f\u200b-\u200f\u202a-\u202e\u2060-\u2064\u2066-\u2069\ufeff]', '', 'g'),
    '\r\n?', E'\n', 'g'), '\n{3,}', E'\n\n', 'g'));
$$;

-- the checks that apply to the author's profile name
create or replace function comments_private.name_allowed(p_name text, p_uid text)
returns boolean language sql stable set search_path = '' as $$
  select comments_private.is_staff(p_uid) or not exists (
    select 1 from comments_private.blocked_names b
    where case when b.exact then comments_private.norm(p_name) = comments_private.norm(b.name)
               else comments_private.norm(p_name) like '%' || comments_private.norm(b.name) || '%' end
  );
$$;

-- keeps reply_count equal to the number of visible replies
create or replace function comments_private.sync_reply_count()
returns trigger language plpgsql set search_path = '' as $$
begin
  if tg_op = 'INSERT' then
    if new.parent_id is not null and new.status = 'visible' then
      update comments_private.comments set reply_count = reply_count + 1 where id = new.parent_id;
    end if;
  elsif new.parent_id is not null and old.status is distinct from new.status then
    if old.status = 'visible' then
      update comments_private.comments set reply_count = reply_count - 1 where id = new.parent_id;
    elsif new.status = 'visible' then
      update comments_private.comments set reply_count = reply_count + 1 where id = new.parent_id;
    end if;
  end if;
  return null;
end;
$$;
-- keeps thread_counts equal to the number of visible comments per thread
create or replace function comments_private.sync_thread_count()
returns trigger language plpgsql set search_path = '' as $$
declare v_delta integer;
begin
  if tg_op = 'INSERT' then v_delta := (new.status = 'visible')::integer;
  else v_delta := (new.status = 'visible')::integer - (old.status = 'visible')::integer;
  end if;
  if v_delta <> 0 then
    insert into comments_private.thread_counts as t (subject_key, n) values (new.subject_key, v_delta)
      on conflict (subject_key) do update set n = t.n + v_delta;
  end if;
  return null;
end;
$$;
drop trigger if exists sync_thread_count on comments_private.comments;
create trigger sync_thread_count after insert or update of status on comments_private.comments
  for each row execute function comments_private.sync_thread_count();

drop trigger if exists sync_reply_count on comments_private.comments;
create trigger sync_reply_count after insert or update of status on comments_private.comments
  for each row execute function comments_private.sync_reply_count();

-- Raises unless this account may write a comment as this profile in this thread.
create or replace function comments_private.require_can_write(p_uid text, p_profile text, p_subject text)
returns void language plpgsql set search_path = '' as $$
declare
  v_acct comments_private.account_roles;
  v_kids boolean;
begin
  select * into v_acct from comments_private.account_roles where user_key = p_uid;
  if v_acct.verified_at is null then
    perform comments_private.fail('PT403', 'NOT_VERIFIED');
  end if;
  if v_acct.comment_banned_until is not null and v_acct.comment_banned_until > now() then
    perform comments_private.fail('PT403', 'BANNED',
      case when v_acct.comment_banned_until = 'infinity' then 'permanent'
           else v_acct.comment_banned_until::text end);
  end if;
  select is_kids into v_kids from public.viewer_profiles
    where user_key = p_uid and profile_id = p_profile;
  if not found then perform comments_private.fail('PT422', 'NO_PROFILE'); end if;
  if v_kids then perform comments_private.fail('PT403', 'KIDS_PROFILE'); end if;
  if not exists (select 1 from comments_private.usernames where user_key = p_uid) then
    perform comments_private.fail('PT403', 'USERNAME_REQUIRED');
  end if;
  if v_acct.rules_accepted_at is null then
    perform comments_private.fail('PT403', 'RULES_NOT_ACCEPTED');
  end if;
  if p_subject is not null and comments_private.is_paused(p_subject) then
    perform comments_private.fail('PT403', 'COMMENTS_PAUSED');
  end if;
end;
$$;

-- Raises unless the account is verified (votes and reports need it, a ban does not stop them).
create or replace function comments_private.require_verified(p_uid text)
returns void language plpgsql set search_path = '' as $$
begin
  if not exists (select 1 from comments_private.account_roles
                 where user_key = p_uid and verified_at is not null) then
    perform comments_private.fail('PT403', 'NOT_VERIFIED');
  end if;
end;
$$;

-- Turns comment ids into the JSON the app shows, keeping the given order.
create or replace function comments_private.render(p_ids bigint[], p_uid text)
returns jsonb language sql stable set search_path = '' as $$
  select coalesce(jsonb_agg(x.item order by x.ord), '[]'::jsonb) from (
    select t.ord, jsonb_build_object(
      'id', c.id,
      'parent_id', c.parent_id,
      'subject_key', c.subject_key,
      'body', c.body,
      'is_spoiler', c.is_spoiler,
      'pinned', c.pinned,
      'score', c.vote_score,
      'reply_count', c.reply_count,
      'created_at', c.created_at,
      'edited_at', c.edited_at,
      'mine', c.user_key = p_uid,
      'my_vote', coalesce(v.value, 0),
      'author', jsonb_build_object(
        'name', case when un.username is not null
                          and exists (select 1 from public.viewer_profiles x where x.user_key = c.user_key)
                     then un.username else '[deleted user]' end,
        'avatar', vp.avatar,
        'photo_url', vp.photo_url),
      'badge', case when c.profile_id = 'default' and ar.role in ('mod', 'admin') then ar.role end
    ) as item
    from unnest(p_ids) with ordinality as t(id, ord)
    join comments_private.comments c on c.id = t.id
    left join public.viewer_profiles vp on vp.user_key = c.user_key and vp.profile_id = 'default'
    left join comments_private.account_roles ar on ar.user_key = c.user_key
    left join comments_private.usernames un on un.user_key = c.user_key
    left join comments_private.votes v on v.comment_id = c.id and v.user_key = p_uid
  ) x;
$$;

-- ---------- what the app calls (sync_api) ----------

-- What can this account do right now? Drives the comment box states.
create or replace function public.comments_me()
returns jsonb language plpgsql security definer set search_path = '' as $$
declare
  v_uid text := comments_private.uid();
  a comments_private.account_roles;
begin
  perform comments_private.refresh_admin_roles();
  perform comments_private.refresh_admin_roles();
  perform comments_private.touch_account(v_uid);
  select * into a from comments_private.account_roles where user_key = v_uid;
  return jsonb_build_object(
    'role', a.role,
    'verified', a.verified_at is not null,
    'username', (select username from comments_private.usernames where user_key = v_uid),
    'rules_accepted', a.rules_accepted_at is not null,
    'banned', a.comment_banned_until is not null and a.comment_banned_until > now(),
    'banned_until', case when a.comment_banned_until = 'infinity' then null else a.comment_banned_until end,
    'ban_permanent', a.comment_banned_until = 'infinity'
  );
end;
$$;

create or replace function public.comments_accept_rules()
returns void language plpgsql security definer set search_path = '' as $$
declare v_uid text := comments_private.uid();
begin
  perform comments_private.touch_account(v_uid);
  update comments_private.account_roles set rules_accepted_at = coalesce(rules_accepted_at, now())
    where user_key = v_uid;
end;
$$;

-- One thread (p_parent null) or the replies of one comment. p_after is the 'next' value of the previous page.
create or replace function public.comments_list(
  p_subject text, p_sort text default 'top', p_parent bigint default null,
  p_limit integer default 20, p_after jsonb default null)
returns jsonb language plpgsql stable security definer set search_path = '' as $$
declare
  v_uid text := comments_private.uid();
  v_limit integer := least(greatest(coalesce(p_limit, 20), 1), 50);
  v_ids bigint[];
  v_more boolean;
  v_last record;
  v_pinned jsonb := '[]'::jsonb;
begin
  if not comments_private.valid_subject(p_subject) then
    perform comments_private.fail('PT422', 'BAD_SUBJECT');
  end if;

  if p_parent is not null then
    v_ids := array(
      select c.id from comments_private.comments c
      where c.subject_key = p_subject and c.parent_id = p_parent and c.status = 'visible'
        and not exists (select 1 from comments_private.blocks b
                        where b.blocker_key = v_uid and b.blocked_key = c.user_key)
        and (p_after is null or (c.created_at, c.id) >
             ((p_after->>'t')::timestamptz, (p_after->>'id')::bigint))
      order by c.created_at, c.id limit v_limit + 1);
  elsif p_sort = 'new' then
    v_ids := array(
      select c.id from comments_private.comments c
      where c.subject_key = p_subject and c.parent_id is null and c.status = 'visible' and not c.pinned
        and not exists (select 1 from comments_private.blocks b
                        where b.blocker_key = v_uid and b.blocked_key = c.user_key)
        and (p_after is null or (c.created_at, c.id) <
             ((p_after->>'t')::timestamptz, (p_after->>'id')::bigint))
      order by c.created_at desc, c.id desc limit v_limit + 1);
  else
    v_ids := array(
      select c.id from comments_private.comments c
      where c.subject_key = p_subject and c.parent_id is null and c.status = 'visible' and not c.pinned
        and not exists (select 1 from comments_private.blocks b
                        where b.blocker_key = v_uid and b.blocked_key = c.user_key)
        and (p_after is null or (c.vote_score, c.id) <
             ((p_after->>'s')::integer, (p_after->>'id')::bigint))
      order by c.vote_score desc, c.id desc limit v_limit + 1);
  end if;

  v_more := coalesce(array_length(v_ids, 1), 0) > v_limit;
  if v_more then v_ids := v_ids[1:v_limit]; end if;

  if p_parent is null and p_after is null then
    v_pinned := comments_private.render(array(
      select c.id from comments_private.comments c
      where c.subject_key = p_subject and c.parent_id is null and c.status = 'visible' and c.pinned
      order by c.created_at desc), v_uid);
  end if;

  select c.created_at, c.vote_score, c.id into v_last
    from comments_private.comments c where c.id = v_ids[array_length(v_ids, 1)];

  return jsonb_build_object(
    'paused', comments_private.is_paused(p_subject),
    'pinned', v_pinned,
    'items', comments_private.render(v_ids, v_uid),
    'next', case when v_more then
      jsonb_build_object('t', v_last.created_at, 's', v_last.vote_score, 'id', v_last.id) end);
end;
$$;

-- Comment counts for every thread of one show, e.g. 'mal:123' or 'tmdb:tv:55'.
create or replace function public.comments_counts(p_show text)
returns jsonb language plpgsql stable security definer set search_path = '' as $$
begin
  perform comments_private.uid();
  if p_show !~ '^(mal:[0-9]+|tmdb:tv:[0-9]+)$' then
    perform comments_private.fail('PT422', 'BAD_SUBJECT');
  end if;
  return coalesce((
    select jsonb_object_agg(t.subject_key, t.n) from comments_private.thread_counts t
    where t.subject_key like p_show || ':%' and t.n > 0), '{}'::jsonb);
end;
$$;

create or replace function public.comments_post(
  p_subject text, p_body text, p_profile_id text default 'default',
  p_spoiler boolean default false, p_parent bigint default null)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare
  v_uid text := comments_private.uid();
  v_body text := coalesce(p_body, '');
  v_new boolean;
  v_per_min integer;
  v_links integer;
  v_word text;
  v_root bigint;
  v_parent record;
  v_id bigint;
begin
  perform comments_private.touch_account(v_uid);
  perform pg_advisory_xact_lock(hashtext('comments:' || v_uid));
  if not comments_private.valid_subject(p_subject) then
    perform comments_private.fail('PT422', 'BAD_SUBJECT');
  end if;
  if char_length(v_body) <= 2000 then v_body := comments_private.clean_body(v_body); end if;
  if char_length(v_body) not between 1 and 500 then
    perform comments_private.fail('PT422', 'BODY_LENGTH');
  end if;
  perform comments_private.require_can_write(v_uid, p_profile_id, p_subject);

  v_new := comments_private.is_new_account(v_uid);
  v_per_min := case when v_new then comments_private.setting('new_per_minute')
                    else comments_private.setting('per_minute') end;
  if (select count(*) from comments_private.comments
      where user_key = v_uid and created_at > now() - interval '1 minute') >= v_per_min
     or (select count(*) from comments_private.comments
         where user_key = v_uid and created_at > now() - interval '1 day')
        >= comments_private.setting('per_day') then
    perform comments_private.fail('PT429', 'RATE_LIMIT');
  end if;
  if exists (select 1 from comments_private.comments
             where user_key = v_uid and lower(body) = lower(v_body)
               and created_at > now() - interval '1 day') then
    perform comments_private.fail('PT422', 'DUPLICATE');
  end if;
  v_links := case when v_new then 0 else comments_private.setting('max_links') end;
  if comments_private.link_count(v_body) > v_links then
    perform comments_private.fail('PT422', 'TOO_MANY_LINKS');
  end if;
  v_word := comments_private.word_check(v_body);
  if v_word = 'hard' then perform comments_private.fail('PT422', 'WORD_BLOCKED'); end if;

  if p_parent is not null then
    select id, parent_id, subject_key, status into v_parent
      from comments_private.comments where id = p_parent;
    if not found or v_parent.status <> 'visible' or v_parent.subject_key <> p_subject then
      perform comments_private.fail('PT422', 'BAD_PARENT');
    end if;
    v_root := coalesce(v_parent.parent_id, v_parent.id);   -- replies stay one level deep
  end if;

  insert into comments_private.comments
    (user_key, profile_id, subject_key, parent_id, body, is_spoiler, needs_review)
  values (v_uid, p_profile_id, p_subject, v_root, v_body, coalesce(p_spoiler, false), coalesce(v_word = 'soft', false))
  returning id into v_id;

  return comments_private.render(array[v_id], v_uid) -> 0;
end;
$$;

create or replace function public.comments_edit(p_id bigint, p_body text)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare
  v_uid text := comments_private.uid();
  v_body text := coalesce(p_body, '');
  c comments_private.comments;
  v_word text;
  v_links integer;
begin
  select * into c from comments_private.comments where id = p_id for update;
  if not found or c.user_key <> v_uid or c.status <> 'visible' then
    perform comments_private.fail('PT403', 'NOT_ALLOWED');
  end if;
  if now() > c.created_at + make_interval(mins => comments_private.setting('edit_minutes')) then
    perform comments_private.fail('PT403', 'EDIT_WINDOW_CLOSED');
  end if;
  if char_length(v_body) <= 2000 then v_body := comments_private.clean_body(v_body); end if;
  if char_length(v_body) not between 1 and 500 then
    perform comments_private.fail('PT422', 'BODY_LENGTH');
  end if;
  if (select count(*) from comments_private.comment_edits where comment_id = c.id) >= 5 then
    perform comments_private.fail('PT403', 'EDIT_LIMIT');
  end if;
  perform comments_private.require_can_write(v_uid, c.profile_id, c.subject_key);
  v_links := case when comments_private.is_new_account(v_uid) then 0 else comments_private.setting('max_links') end;
  if comments_private.link_count(v_body) > v_links then
    perform comments_private.fail('PT422', 'TOO_MANY_LINKS');
  end if;
  v_word := comments_private.word_check(v_body);
  if v_word = 'hard' then perform comments_private.fail('PT422', 'WORD_BLOCKED'); end if;

  insert into comments_private.comment_edits (comment_id, old_body) values (c.id, c.body);
  update comments_private.comments
    set body = v_body, edited_at = now(), needs_review = needs_review or coalesce(v_word = 'soft', false)
    where id = c.id;
  return comments_private.render(array[c.id], v_uid) -> 0;
end;
$$;

create or replace function public.comments_delete(p_id bigint)
returns void language plpgsql security definer set search_path = '' as $$
declare v_uid text := comments_private.uid();
begin
  update comments_private.comments set status = 'deleted'
    where id = p_id and user_key = v_uid and status in ('visible', 'hidden');
  if not found then perform comments_private.fail('PT403', 'NOT_ALLOWED'); end if;
end;
$$;

-- p_value: 1 up, -1 down, 0 take the vote back
create or replace function public.comments_vote(p_id bigint, p_value integer)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare
  v_uid text := comments_private.uid();
  v_old integer;
  c record;
  v_score integer;
begin
  if p_value not in (-1, 0, 1) then perform comments_private.fail('PT422', 'BAD_VALUE'); end if;
  perform comments_private.touch_account(v_uid);
  perform comments_private.require_verified(v_uid);
  select user_key, status into c from comments_private.comments where id = p_id for update;
  if not found or c.status <> 'visible' then perform comments_private.fail('PT403', 'NOT_ALLOWED'); end if;
  if c.user_key = v_uid then perform comments_private.fail('PT403', 'OWN_COMMENT'); end if;

  select value into v_old from comments_private.votes where comment_id = p_id and user_key = v_uid;
  v_old := coalesce(v_old, 0);
  if p_value = 0 then
    delete from comments_private.votes where comment_id = p_id and user_key = v_uid;
  else
    insert into comments_private.votes (comment_id, user_key, value) values (p_id, v_uid, p_value)
      on conflict (comment_id, user_key) do update set value = excluded.value;
  end if;
  update comments_private.comments set vote_score = vote_score + p_value - v_old
    where id = p_id returning vote_score into v_score;
  return jsonb_build_object('score', v_score, 'my_vote', p_value);
end;
$$;

create or replace function public.comments_report(p_id bigint, p_reason text)
returns void language plpgsql security definer set search_path = '' as $$
declare
  v_uid text := comments_private.uid();
  c comments_private.comments;
  v_inserted integer;
begin
  perform comments_private.touch_account(v_uid);
  perform comments_private.require_verified(v_uid);
  if comments_private.is_new_account(v_uid) then
    perform comments_private.fail('PT403', 'ACCOUNT_TOO_NEW');
  end if;
  select * into c from comments_private.comments where id = p_id for update;
  if not found or c.status <> 'visible' then perform comments_private.fail('PT403', 'NOT_ALLOWED'); end if;
  if c.user_key = v_uid then perform comments_private.fail('PT403', 'OWN_COMMENT'); end if;

  insert into comments_private.reports (comment_id, reporter_key, reason) values (p_id, v_uid, p_reason)
    on conflict do nothing;
  get diagnostics v_inserted = row_count;
  if v_inserted = 0 then return; end if;

  update comments_private.comments set report_count = report_count + 1 where id = p_id;
  -- auto-hide: enough different reporters since the last restore, and never staff comments
  if not comments_private.is_staff(c.user_key)
     and (select count(*) from comments_private.reports r
          where r.comment_id = p_id and r.created_at > coalesce(c.restored_at, '-infinity'))
         >= comments_private.setting('report_hide_at') then
    update comments_private.comments set status = 'hidden' where id = p_id;
  end if;
end;
$$;

-- Blocks the account behind a comment. The app never learns who that account is.
create or replace function public.comments_block(p_id bigint)
returns void language plpgsql security definer set search_path = '' as $$
declare
  v_uid text := comments_private.uid();
  v_author text;
begin
  select user_key into v_author from comments_private.comments where id = p_id;
  if v_author is null or v_author = v_uid then perform comments_private.fail('PT403', 'NOT_ALLOWED'); end if;
  insert into comments_private.blocks values (v_uid, v_author) on conflict do nothing;
end;
$$;

-- ---------- permissions ----------
revoke all on all functions in schema comments_private from public;
do $$
declare f text;
begin
  for f in select p.oid::regprocedure::text from pg_proc p join pg_namespace n on n.oid = p.pronamespace
           where n.nspname = 'public' and p.proname like 'comments\_%' loop
    execute format('revoke all on function %s from public', f);
    execute format('grant execute on function %s to authenticated', f);
  end loop;
end;
$$;
alter default privileges in schema comments_private revoke execute on functions from public;
notify pgrst, 'reload schema';


-- Source: 003_backfill_accounts.sql
-- Run once when comments go live. Accounts that already exist get their real age
-- (their oldest profile, written before comments existed), so they are not treated as new.
-- After this, a new account's age starts the first time it touches comments and can't be faked.
insert into comments_private.account_roles (user_key, created_at)
select id::text, created_at from auth.users where deleted_at is null
on conflict do nothing;

-- Same for the per-thread counts (a no-op on a fresh install).
insert into comments_private.thread_counts (subject_key, n)
select subject_key, count(*) from comments_private.comments where status = 'visible' group by subject_key
on conflict (subject_key) do update set n = excluded.n;


-- Source: 004_moderation.sql
-- Comments: moderation, roles and the kill switch. Needs 001 and 002.
-- Mods and admins are checked here on every call; the app only shows or hides the buttons.

create or replace function comments_private.require_mod(p_uid text)
returns void language plpgsql stable set search_path = '' as $$
begin
  if not comments_private.is_staff(p_uid) then
    perform comments_private.fail('PT403', 'NOT_ALLOWED');
  end if;
end;
$$;

create or replace function comments_private.require_admin(p_uid text)
returns void language plpgsql stable set search_path = '' as $$
begin
  if not exists (select 1 from comments_private.account_roles where user_key = p_uid and role = 'admin') then
    perform comments_private.fail('PT403', 'NOT_ALLOWED');
  end if;
end;
$$;

create or replace function comments_private.log_action(p_actor text, p_action text, p_target text, p_note text default null)
returns void language sql set search_path = '' as $$
  insert into comments_private.mod_log (actor_key, action, target, note)
  values (p_actor, p_action, p_target, left(p_note, 300));
$$;

-- ---------- mods ----------

-- p_kind: 'reports' (reported since the last restore), 'review' (soft word match), 'hidden'.
create or replace function public.comments_mod_queue(
  p_kind text default 'reports', p_limit integer default 30, p_after bigint default null)
returns jsonb language plpgsql stable security definer set search_path = '' as $$
declare
  v_uid text := comments_private.uid();
  v_limit integer := least(greatest(coalesce(p_limit, 30), 1), 100);
  v_ids bigint[];
  v_more boolean;
begin
  perform comments_private.require_mod(v_uid);
  if p_kind not in ('reports', 'review', 'hidden') then perform comments_private.fail('PT422', 'BAD_VALUE'); end if;
  v_ids := array(
    select c.id from comments_private.comments c
    where (p_after is null or c.id < p_after)
      and case p_kind
        when 'reports' then c.status in ('visible', 'hidden') and exists (
          select 1 from comments_private.reports r
          where r.comment_id = c.id and r.created_at > coalesce(c.restored_at, '-infinity'))
        when 'review' then c.needs_review and c.status = 'visible'
        else c.status = 'hidden' end
    order by c.id desc limit v_limit + 1);
  v_more := coalesce(array_length(v_ids, 1), 0) > v_limit;
  if v_more then v_ids := v_ids[1:v_limit]; end if;
  return jsonb_build_object(
    'items', coalesce((
      select jsonb_agg(r.item || jsonb_build_object(
        'status', c.status, 'report_count', c.report_count, 'needs_review', c.needs_review,
        'account_ref', c.user_key,
        'reasons', coalesce((select jsonb_object_agg(x.reason, x.n) from (
            select reason, count(*) n from comments_private.reports
            where comment_id = c.id group by reason) x), '{}'::jsonb)) order by r.ord)
      from jsonb_array_elements(comments_private.render(v_ids, v_uid)) with ordinality r(item, ord)
      join comments_private.comments c on c.id = (r.item->>'id')::bigint), '[]'::jsonb),
    'next', case when v_more then to_jsonb(v_ids[array_length(v_ids, 1)]) end);
end;
$$;

create or replace function public.comments_mod_hide(p_id bigint, p_note text default null)
returns void language plpgsql security definer set search_path = '' as $$
declare v_uid text := comments_private.uid();
begin
  perform comments_private.require_mod(v_uid);
  update comments_private.comments set status = 'hidden' where id = p_id and status = 'visible';
  if not found then perform comments_private.fail('PT422', 'NOT_ALLOWED'); end if;
  perform comments_private.log_action(v_uid, 'hide', p_id::text, p_note);
end;
$$;

-- Brings a hidden comment back and wipes the reports before now, so the same reporters can't hide it again.
create or replace function public.comments_mod_restore(p_id bigint)
returns void language plpgsql security definer set search_path = '' as $$
declare v_uid text := comments_private.uid();
begin
  perform comments_private.require_mod(v_uid);
  update comments_private.comments set status = 'visible', restored_at = now(), needs_review = false
    where id = p_id and status = 'hidden';
  if not found then perform comments_private.fail('PT422', 'NOT_ALLOWED'); end if;
  perform comments_private.log_action(v_uid, 'restore', p_id::text);
end;
$$;

-- "Looks fine": clears the reports and the word-filter flag on a visible comment.
create or replace function public.comments_mod_dismiss(p_id bigint)
returns void language plpgsql security definer set search_path = '' as $$
declare v_uid text := comments_private.uid();
begin
  perform comments_private.require_mod(v_uid);
  update comments_private.comments set restored_at = now(), needs_review = false
    where id = p_id and status = 'visible';
  if not found then perform comments_private.fail('PT422', 'NOT_ALLOWED'); end if;
  perform comments_private.log_action(v_uid, 'dismiss', p_id::text);
end;
$$;

create or replace function public.comments_mod_delete(p_id bigint, p_note text default null)
returns void language plpgsql security definer set search_path = '' as $$
declare v_uid text := comments_private.uid();
begin
  perform comments_private.require_mod(v_uid);
  update comments_private.comments set status = 'deleted' where id = p_id and status in ('visible', 'hidden');
  if not found then perform comments_private.fail('PT422', 'NOT_ALLOWED'); end if;
  perform comments_private.log_action(v_uid, 'delete', p_id::text, p_note);
end;
$$;

-- One pinned comment per thread: pinning a new one unpins the old one.
create or replace function public.comments_mod_pin(p_id bigint, p_on boolean default true)
returns void language plpgsql security definer set search_path = '' as $$
declare
  v_uid text := comments_private.uid();
  c record;
begin
  perform comments_private.require_mod(v_uid);
  select subject_key, parent_id, status into c from comments_private.comments where id = p_id for update;
  if not found or c.parent_id is not null or c.status <> 'visible' then
    perform comments_private.fail('PT422', 'NOT_ALLOWED');
  end if;
  if p_on then
    update comments_private.comments set pinned = false where subject_key = c.subject_key and pinned and id <> p_id;
  end if;
  update comments_private.comments set pinned = p_on where id = p_id;
  perform comments_private.log_action(v_uid, case when p_on then 'pin' else 'unpin' end, p_id::text);
end;
$$;

-- Bans the account behind a comment. p_days null = permanent. Mods can't ban staff; nobody bans an admin.
create or replace function public.comments_mod_ban(p_id bigint, p_days integer default null, p_note text default null)
returns void language plpgsql security definer set search_path = '' as $$
declare
  v_uid text := comments_private.uid();
  v_target text;
  v_target_role text;
  v_caller_role text;
begin
  perform comments_private.require_mod(v_uid);
  select user_key into v_target from comments_private.comments where id = p_id;
  if v_target is null or v_target = v_uid then perform comments_private.fail('PT422', 'NOT_ALLOWED'); end if;
  if p_days is not null and p_days not between 1 and 3650 then perform comments_private.fail('PT422', 'BAD_VALUE'); end if;
  perform comments_private.touch_account(v_target);
  select role into v_target_role from comments_private.account_roles where user_key = v_target;
  select role into v_caller_role from comments_private.account_roles where user_key = v_uid;
  if v_target_role = 'admin' or (v_target_role = 'mod' and v_caller_role <> 'admin') then
    perform comments_private.fail('PT403', 'NOT_ALLOWED');
  end if;
  perform comments_private.set_ban(v_target, case when p_days is null then 'infinity'::timestamptz
                                                  else now() + make_interval(days => p_days) end);
  perform comments_private.log_action(v_uid, 'ban', v_target, coalesce(p_days::text || ' days', 'permanent') || coalesce(': ' || p_note, ''));
end;
$$;

create or replace function public.comments_mod_unban(p_account_ref text)
returns void language plpgsql security definer set search_path = '' as $$
declare v_uid text := comments_private.uid();
begin
  perform comments_private.require_mod(v_uid);
  perform comments_private.set_ban(p_account_ref, null);
  perform comments_private.log_action(v_uid, 'unban', p_account_ref);
end;
$$;

create or replace function public.comments_mod_banned()
returns jsonb language plpgsql stable security definer set search_path = '' as $$
begin
  perform comments_private.require_mod(comments_private.uid());
  return coalesce((
    select jsonb_agg(jsonb_build_object(
      'account_ref', a.user_key,
      'until', case when a.comment_banned_until = 'infinity' then null else a.comment_banned_until end,
      'permanent', a.comment_banned_until = 'infinity',
      'username', (select username from comments_private.usernames un where un.user_key = a.user_key))
      order by a.comment_banned_until)
    from (select * from comments_private.account_roles where comment_banned_until > now() limit 200) a), '[]'::jsonb);
end;
$$;

-- Who is behind a comment: only mods and admins can see this.
create or replace function public.comments_mod_account(p_id bigint)
returns jsonb language plpgsql stable security definer set search_path = '' as $$
declare
  v_target text;
begin
  perform comments_private.require_mod(comments_private.uid());
  select user_key into v_target from comments_private.comments where id = p_id;
  if v_target is null then perform comments_private.fail('PT422', 'NOT_ALLOWED'); end if;
  return jsonb_build_object(
    'account_ref', v_target,
    'role', coalesce((select role from comments_private.account_roles where user_key = v_target), 'user'),
    'banned_until', (select case when comment_banned_until > now() and comment_banned_until <> 'infinity' then comment_banned_until end
                     from comments_private.account_roles where user_key = v_target),
    'banned', coalesce((select comment_banned_until > now() from comments_private.account_roles where user_key = v_target), false),
    'username', (select username from comments_private.usernames where user_key = v_target),
    'profiles', (select coalesce(jsonb_agg(jsonb_build_object('id', profile_id, 'name', name)), '[]'::jsonb)
                 from public.viewer_profiles where user_key = v_target),
    'identities', (select coalesce(jsonb_agg(provider), '[]'::jsonb) from comments_private.verified_identities where user_key = v_target),
    'comments', (select count(*) from comments_private.comments where user_key = v_target),
    'reports_against', (select coalesce(sum(report_count), 0) from comments_private.comments where user_key = v_target));
end;
$$;

-- The earlier versions of an edited comment.
create or replace function public.comments_mod_edits(p_id bigint)
returns jsonb language plpgsql stable security definer set search_path = '' as $$
begin
  perform comments_private.require_mod(comments_private.uid());
  return coalesce((select jsonb_agg(jsonb_build_object('body', old_body, 'at', edited_at) order by edited_at)
                   from comments_private.comment_edits where comment_id = p_id), '[]'::jsonb);
end;
$$;

-- ---------- admins ----------

-- Find accounts by profile name, to pick a mod.
create or replace function public.comments_admin_find(p_name text)
returns jsonb language plpgsql stable security definer set search_path = '' as $$
begin
  perform comments_private.require_admin(comments_private.uid());
  if char_length(btrim(coalesce(p_name, ''))) < 2 then perform comments_private.fail('PT422', 'BAD_VALUE'); end if;
  return coalesce((
    select jsonb_agg(jsonb_build_object('account_ref', x.user_key, 'username', x.username, 'role', x.role))
    from (select un.user_key, un.username, coalesce(ar.role, 'user') as role
          from comments_private.usernames un
          left join comments_private.account_roles ar on ar.user_key = un.user_key
          where un.username ilike '%' || regexp_replace(btrim(p_name), '([\\%_])', '\\\1', 'g') || '%'
          order by un.username limit 20) x), '[]'::jsonb);
end;
$$;

-- Admins only make or remove mods. A new admin is a manual database change, so one hijacked admin can't hand out admin.
create or replace function public.comments_admin_set_role(p_account_ref text, p_role text)
returns void language plpgsql security definer set search_path = '' as $$
declare
  v_uid text := comments_private.uid();
  v_current text;
begin
  perform comments_private.require_admin(v_uid);
  if p_role not in ('user', 'mod') then perform comments_private.fail('PT422', 'BAD_VALUE'); end if;
  perform comments_private.touch_account(p_account_ref);
  select role into v_current from comments_private.account_roles where user_key = p_account_ref;
  if v_current = 'admin' then perform comments_private.fail('PT403', 'NOT_ALLOWED'); end if;
  update comments_private.account_roles set role = p_role where user_key = p_account_ref;
  perform comments_private.log_action(v_uid, 'set_role', p_account_ref, p_role);
end;
$$;

-- Kill switch. p_subject: one thread ('mal:1:ep:2'), a show ('mal:1' or 'tmdb:tv:5') or '*' for everything.
create or replace function public.comments_admin_pause(p_subject text, p_on boolean default true)
returns void language plpgsql security definer set search_path = '' as $$
declare v_uid text := comments_private.uid();
begin
  perform comments_private.require_admin(v_uid);
  if p_subject <> '*' and not comments_private.valid_subject(p_subject)
     and p_subject !~ '^(mal:[0-9]+|tmdb:tv:[0-9]+)$' then
    perform comments_private.fail('PT422', 'BAD_SUBJECT');
  end if;
  if p_on then
    insert into comments_private.comment_flags (subject_key, created_by) values (p_subject, v_uid) on conflict do nothing;
  else
    delete from comments_private.comment_flags where subject_key = p_subject;
  end if;
  perform comments_private.log_action(v_uid, case when p_on then 'pause' else 'resume' end, p_subject);
end;
$$;

create or replace function public.comments_admin_paused()
returns jsonb language plpgsql stable security definer set search_path = '' as $$
begin
  perform comments_private.require_admin(comments_private.uid());
  return coalesce((select jsonb_agg(subject_key order by created_at) from comments_private.comment_flags), '[]'::jsonb);
end;
$$;

-- ---------- permissions ----------
revoke all on all functions in schema comments_private from public;
do $$
declare f text;
begin
  for f in select p.oid::regprocedure::text from pg_proc p join pg_namespace n on n.oid = p.pronamespace
           where n.nspname = 'public' and p.proname like 'comments\_%' loop
    execute format('revoke all on function %s from public', f);
    execute format('grant execute on function %s to authenticated', f);
  end loop;
end;
$$;
notify pgrst, 'reload schema';


-- Source: 005_identity.sql
-- Comments: proof of a real person with a Discord or Telegram identity. Needs 001, 002, 004.
--
-- How it works:
--  1. The app calls public.comments_start_link('discord' | 'telegram') and gets a one-time code tied to the signed-in account.
--  2. The person goes through Discord (login page) or Telegram (a bot link carrying the code). Our small service
--     (verify_service.py) learns their Discord/Telegram id and calls comments_private.link_identity(code, provider, id).
--  3. The account is marked verified. One Discord/Telegram id can verify one account only, and a ban is remembered
--     against that id, so a new account with the same Discord/Telegram is banned too.
-- Only the service's database role can call link_identity. The app can't.

create or replace function comments_private.identity_hash(p_provider text, p_id text)
returns text language sql immutable set search_path = '' as $$
  select encode(sha256(convert_to(p_provider || ':' || p_id, 'UTF8')), 'hex');
$$;

-- An account is gone when none of its profiles are left (the app can't delete the default profile).
create or replace function comments_private.account_exists(p_uid text)
returns boolean language sql stable set search_path = '' as $$
  select exists (select 1 from public.viewer_profiles where user_key = p_uid);
$$;

-- Sets or clears an account's comment ban and keeps ban_records in step, so the ban follows its identities.
create or replace function comments_private.set_ban(p_uid text, p_until timestamptz)
returns void language plpgsql set search_path = '' as $$
begin
  perform comments_private.touch_account(p_uid);
  update comments_private.account_roles set comment_banned_until = p_until where user_key = p_uid;
  if p_until is not null and p_until > now() then
    insert into comments_private.ban_records (identity_hash, comment_banned_until)
    select comments_private.identity_hash(provider, provider_id), p_until
    from comments_private.verified_identities where user_key = p_uid
    on conflict (identity_hash) do update set comment_banned_until = excluded.comment_banned_until;
  else
    delete from comments_private.ban_records where identity_hash in (
      select comments_private.identity_hash(provider, provider_id)
      from comments_private.verified_identities where user_key = p_uid);
  end if;
end;
$$;

create or replace function public.comments_start_link(p_provider text)
returns text language plpgsql security definer set search_path = '' as $$
declare
  v_uid text := comments_private.uid();
  v_code text;
begin
  if p_provider not in ('discord', 'telegram') then perform comments_private.fail('PT422', 'BAD_VALUE'); end if;
  perform comments_private.touch_account(v_uid);
  perform pg_advisory_xact_lock(hashtext('link:' || v_uid));
  delete from comments_private.link_codes where created_at < now() - interval '1 day';
  if (select count(*) from comments_private.link_codes
      where user_key = v_uid and created_at > now() - interval '1 hour') >= 5 then
    perform comments_private.fail('PT429', 'RATE_LIMIT');
  end if;
  v_code := replace(gen_random_uuid()::text, '-', '');
  insert into comments_private.link_codes (code_hash, user_key, provider)
  values (encode(sha256(convert_to(v_code, 'UTF8')), 'hex'), v_uid, p_provider);
  return v_code;
end;
$$;

-- Called by the verify service only (its own database role), never by the app.
create or replace function comments_private.link_identity(p_code text, p_provider text, p_id text)
returns void language plpgsql security definer set search_path = '' as $$
declare
  v_hash text := encode(sha256(convert_to(coalesce(p_code, ''), 'UTF8')), 'hex');
  l comments_private.link_codes;
  v_owner text;
  v_ban timestamptz;
begin
  if p_provider not in ('discord', 'telegram') or coalesce(p_id, '') !~ '^[0-9A-Za-z_.-]{1,64}$' then
    perform comments_private.fail('PT422', 'BAD_VALUE');
  end if;
  select * into l from comments_private.link_codes where code_hash = v_hash for update;
  if not found or l.used_at is not null or l.provider <> p_provider
     or l.created_at < now() - interval '10 minutes' then
    perform comments_private.fail('PT403', 'LINK_CODE_INVALID');
  end if;

  select user_key into v_owner from comments_private.verified_identities
    where provider = p_provider and provider_id = p_id;
  if v_owner is not null and v_owner <> l.user_key then
    if comments_private.account_exists(v_owner) then
      perform comments_private.fail('PT403', 'IDENTITY_TAKEN');
    end if;
    delete from comments_private.verified_identities where provider = p_provider and provider_id = p_id;  -- its account is gone
  end if;

  insert into comments_private.verified_identities (provider, provider_id, user_key)
  values (p_provider, p_id, l.user_key) on conflict do nothing;
  update comments_private.link_codes set used_at = now() where code_hash = v_hash;

  select comment_banned_until into v_ban from comments_private.ban_records
    where identity_hash = comments_private.identity_hash(p_provider, p_id) and comment_banned_until > now();
  perform comments_private.touch_account(l.user_key);
  update comments_private.account_roles
    set verified_at = coalesce(verified_at, now()),
        comment_banned_until = case when v_ban is null then comment_banned_until
                                    else greatest(v_ban, coalesce(comment_banned_until, v_ban)) end
    where user_key = l.user_key;
  -- an account that is banned right now carries the ban to every identity it links, so a second Discord/Telegram
  -- can't be used later to start a clean account
  select comment_banned_until into v_ban from comments_private.account_roles
    where user_key = l.user_key and comment_banned_until > now();
  if v_ban is not null then perform comments_private.set_ban(l.user_key, v_ban); end if;
end;
$$;

-- The verify service connects as this role. Give it a login (password or socket mapping) when deploying.
do $$
begin
  if not exists (select 1 from pg_roles where rolname = 'comments_verifier') then
    create role comments_verifier nologin;
  end if;
end;
$$;
revoke all on all functions in schema comments_private from public;
revoke all on function public.comments_start_link(text) from public;
grant execute on function public.comments_start_link(text) to authenticated;
grant usage on schema comments_private to comments_verifier;
grant execute on function comments_private.link_identity(text, text, text) to comments_verifier;
notify pgrst, 'reload schema';


-- Source: 006_usernames.sql
-- Comments: the public username. Needs 001, 002, 005.
-- One unique username per account (not per profile). It is what other people see on comments.
-- Setting it needs a verified account, so names can't be squatted in bulk.

insert into comments_private.settings (key, value) values ('username_change_days', 30) on conflict do nothing;

-- Unique after the same clean-up the word filter uses (case, dots, underscores and look-alike characters dropped),
-- so 'kira.', 'K1ra' and 'ki_ra' can't sit next to a staff member called 'Kira'.
create unique index if not exists usernames_unique_norm on comments_private.usernames (comments_private.norm(username));

create or replace function public.comments_set_username(p_name text)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare
  v_uid text := comments_private.uid();
  v_name text := btrim(coalesce(p_name, ''));
  v_old comments_private.usernames;
  v_other comments_private.usernames;
begin
  perform comments_private.touch_account(v_uid);
  perform comments_private.require_verified(v_uid);
  perform pg_advisory_xact_lock(hashtext('username'));   -- one rename at a time: uniqueness is checked below
  if v_name !~ '^[A-Za-z0-9][A-Za-z0-9_.]{1,18}[A-Za-z0-9]$' or v_name ~ '[_.]{2}' then
    perform comments_private.fail('PT422', 'USERNAME_INVALID');
  end if;
  if not comments_private.name_allowed(v_name, v_uid) or comments_private.word_check(v_name) is not null
     or comments_private.word_check(regexp_replace(v_name, '[_.]', ' ', 'g')) is not null then      -- '_' counts as a letter to the word rule
    perform comments_private.fail('PT403', 'USERNAME_NOT_ALLOWED');
  end if;

  select * into v_old from comments_private.usernames where user_key = v_uid;
  if found and lower(v_old.username) <> lower(v_name)
     and v_old.changed_at > now() - make_interval(days => comments_private.setting('username_change_days')) then
    perform comments_private.fail('PT403', 'USERNAME_CHANGE_LOCKED', v_old.changed_at::text);
  end if;

  select * into v_other from comments_private.usernames
    where comments_private.norm(username) = comments_private.norm(v_name) and user_key <> v_uid;
  if found then
    if comments_private.account_exists(v_other.user_key) then
      perform comments_private.fail('PT409', 'USERNAME_TAKEN');
    end if;
    delete from comments_private.usernames where user_key = v_other.user_key;      -- that account is gone: free the name
  end if;

  insert into comments_private.usernames (user_key, username) values (v_uid, v_name)
  on conflict (user_key) do update set username = excluded.username,
    changed_at = case when lower(comments_private.usernames.username) = lower(excluded.username)
                      then comments_private.usernames.changed_at else now() end;
  return jsonb_build_object('username', v_name);
end;
$$;

create or replace function public.comments_username_free(p_name text)
returns boolean language plpgsql stable security definer set search_path = '' as $$
begin
  perform comments_private.uid();
  return not exists (
    select 1 from comments_private.usernames un
    where comments_private.norm(un.username) = comments_private.norm(btrim(coalesce(p_name, '')))
      and un.user_key <> comments_private.uid() and comments_private.account_exists(un.user_key));
end;
$$;

revoke all on all functions in schema comments_private from public;
do $$
declare f text;
begin
  for f in select p.oid::regprocedure::text from pg_proc p join pg_namespace n on n.oid = p.pronamespace
           where n.nspname = 'public' and p.proname like 'comments\_%' loop
    execute format('revoke all on function %s from public', f);
    execute format('grant execute on function %s to authenticated', f);
  end loop;
end;
$$;
notify pgrst, 'reload schema';


-- Source: 007_gifs.sql
-- Comments: GIFs. Needs 001, 002, 004.
-- A comment may carry one GIF. Only the link is stored, and only for KLIPY's own media hosts,
-- so reading comments never touches the KLIPY API and nobody can post an arbitrary image link.

alter table comments_private.comments add column if not exists gif_url text;

-- one place that decides which links are allowed (the app only ever sends links KLIPY gave it)
create or replace function comments_private.gif_allowed(p_url text)
returns boolean language sql immutable set search_path = '' as $$
  select p_url ~ '^https://static[12]?\.klipy\.com/[A-Za-z0-9/_.@%+-]+$' and char_length(p_url) <= 300;
$$;

alter table comments_private.comments drop constraint if exists comments_gif_url_check;
alter table comments_private.comments add constraint comments_gif_url_check
  check (gif_url is null or comments_private.gif_allowed(gif_url));

-- body may be empty, but only when a GIF is there
alter table comments_private.comments drop constraint if exists comments_body_check;
alter table comments_private.comments add constraint comments_body_check
  check (char_length(body) <= 500 and (char_length(body) >= 1 or gif_url is not null));

-- the argument list changed, so the old signature goes (otherwise PostgREST sees two functions)
drop function if exists public.comments_post(text, text, text, boolean, bigint);

create or replace function public.comments_post(
  p_subject text, p_body text, p_profile_id text default 'default',
  p_spoiler boolean default false, p_parent bigint default null,
  p_gif_url text default null)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare
  v_uid text := comments_private.uid();
  v_body text := coalesce(p_body, '');
  v_new boolean;
  v_per_min integer;
  v_links integer;
  v_word text;
  v_root bigint;
  v_parent record;
  v_id bigint;
  v_gif text := nullif(btrim(coalesce(p_gif_url, '')), '');
begin
  perform comments_private.touch_account(v_uid);
  perform pg_advisory_xact_lock(hashtext('comments:' || v_uid));
  if not comments_private.valid_subject(p_subject) then
    perform comments_private.fail('PT422', 'BAD_SUBJECT');
  end if;
  if v_gif is not null and not comments_private.gif_allowed(v_gif) then
    perform comments_private.fail('PT422', 'BAD_GIF');
  end if;
  if char_length(v_body) <= 2000 then v_body := comments_private.clean_body(v_body); end if;
  -- a GIF can stand on its own; plain text still needs 1 to 500 characters
  if char_length(v_body) not between (case when v_gif is null then 1 else 0 end) and 500 then
    perform comments_private.fail('PT422', 'BODY_LENGTH');
  end if;
  perform comments_private.require_can_write(v_uid, p_profile_id, p_subject);

  v_new := comments_private.is_new_account(v_uid);
  v_per_min := case when v_new then comments_private.setting('new_per_minute')
                    else comments_private.setting('per_minute') end;
  if (select count(*) from comments_private.comments
      where user_key = v_uid and created_at > now() - interval '1 minute') >= v_per_min
     or (select count(*) from comments_private.comments
         where user_key = v_uid and created_at > now() - interval '1 day')
        >= comments_private.setting('per_day') then
    perform comments_private.fail('PT429', 'RATE_LIMIT');
  end if;
  if exists (select 1 from comments_private.comments
             where user_key = v_uid and lower(body) = lower(v_body) and gif_url is not distinct from v_gif
               and created_at > now() - interval '1 day') then
    perform comments_private.fail('PT422', 'DUPLICATE');
  end if;
  v_links := case when v_new then 0 else comments_private.setting('max_links') end;
  if comments_private.link_count(v_body) > v_links then
    perform comments_private.fail('PT422', 'TOO_MANY_LINKS');
  end if;
  v_word := comments_private.word_check(v_body);
  if v_word = 'hard' then perform comments_private.fail('PT422', 'WORD_BLOCKED'); end if;

  if p_parent is not null then
    select id, parent_id, subject_key, status into v_parent
      from comments_private.comments where id = p_parent;
    if not found or v_parent.status <> 'visible' or v_parent.subject_key <> p_subject then
      perform comments_private.fail('PT422', 'BAD_PARENT');
    end if;
    v_root := coalesce(v_parent.parent_id, v_parent.id);   -- replies stay one level deep
  end if;

  insert into comments_private.comments
    (user_key, profile_id, subject_key, parent_id, body, gif_url, is_spoiler, needs_review)
  values (v_uid, p_profile_id, p_subject, v_root, v_body, v_gif, coalesce(p_spoiler, false), coalesce(v_word = 'soft', false))
  returning id into v_id;

  return comments_private.render(array[v_id], v_uid) -> 0;
end;
$$;

create or replace function comments_private.render(p_ids bigint[], p_uid text)
returns jsonb language sql stable set search_path = '' as $$
  select coalesce(jsonb_agg(x.item order by x.ord), '[]'::jsonb) from (
    select t.ord, jsonb_build_object(
      'id', c.id,
      'parent_id', c.parent_id,
      'subject_key', c.subject_key,
      'body', c.body,
      'gif_url', c.gif_url,
      'is_spoiler', c.is_spoiler,
      'pinned', c.pinned,
      'score', c.vote_score,
      'reply_count', c.reply_count,
      'created_at', c.created_at,
      'edited_at', c.edited_at,
      'mine', c.user_key = p_uid,
      'my_vote', coalesce(v.value, 0),
      'author', jsonb_build_object(
        'name', case when un.username is not null
                          and exists (select 1 from public.viewer_profiles x where x.user_key = c.user_key)
                     then un.username else '[deleted user]' end,
        'avatar', vp.avatar,
        'photo_url', vp.photo_url),
      'badge', case when c.profile_id = 'default' and ar.role in ('mod', 'admin') then ar.role end
    ) as item
    from unnest(p_ids) with ordinality as t(id, ord)
    join comments_private.comments c on c.id = t.id
    left join public.viewer_profiles vp on vp.user_key = c.user_key and vp.profile_id = 'default'
    left join comments_private.account_roles ar on ar.user_key = c.user_key
    left join comments_private.usernames un on un.user_key = c.user_key
    left join comments_private.votes v on v.comment_id = c.id and v.user_key = p_uid
  ) x;
$$;

revoke all on all functions in schema comments_private from public;
do $$
declare f text;
begin
  for f in select p.oid::regprocedure::text from pg_proc p join pg_namespace n on n.oid = p.pronamespace
           where n.nspname = 'public' and p.proname like 'comments\_%' loop
    execute format('revoke all on function %s from public', f);
    execute format('grant execute on function %s to authenticated', f);
  end loop;
end;
$$;
notify pgrst, 'reload schema';


-- Source: 008_admin_staff.sql
-- The admin screen lists who is staff today (mods and admins), so removing a mod doesn't need a search first.
create or replace function public.comments_admin_staff()
returns jsonb language plpgsql stable security definer set search_path = '' as $$
begin
  perform comments_private.require_admin(comments_private.uid());
  return coalesce((
    select jsonb_agg(jsonb_build_object('account_ref', x.user_key, 'username', x.username, 'role', x.role)
                     order by (x.role = 'admin') desc, x.username)
    from (select ar.user_key, coalesce(un.username, '(no username)') as username, ar.role
          from comments_private.account_roles ar
          left join comments_private.usernames un on un.user_key = ar.user_key
          where ar.role in ('mod', 'admin')) x), '[]'::jsonb);
end;
$$;

revoke all on function public.comments_admin_staff() from public;
grant execute on function public.comments_admin_staff() to authenticated;
notify pgrst, 'reload schema';


-- Source: 009_staff_directory.sql
-- Staff share a directory and can look up comment accounts by username.
create or replace function public.comments_admin_staff()
returns jsonb language plpgsql stable security definer set search_path = '' as $$
begin
  perform comments_private.require_mod(comments_private.uid());
  return coalesce((
    select jsonb_agg(jsonb_build_object('account_ref', x.user_key, 'username', x.username, 'role', x.role)
                     order by (x.role = 'admin') desc, x.username)
    from (select ar.user_key, coalesce(un.username, '(no username)') as username, ar.role
          from comments_private.account_roles ar
          left join comments_private.usernames un on un.user_key = ar.user_key
          where ar.role in ('mod', 'admin')) x), '[]'::jsonb);
end;
$$;

revoke all on function public.comments_admin_staff() from public;
grant execute on function public.comments_admin_staff() to authenticated;
create or replace function public.comments_mod_find(p_name text)
returns jsonb language plpgsql stable security definer set search_path = '' as $$
begin
  perform comments_private.require_mod(comments_private.uid());
  if char_length(btrim(coalesce(p_name, ''))) < 2 then perform comments_private.fail('PT422', 'BAD_VALUE'); end if;
  return coalesce((
    select jsonb_agg(jsonb_build_object('account_ref', x.user_key, 'username', x.username, 'role', x.role, 'banned', x.banned))
    from (select un.user_key, un.username, coalesce(ar.role, 'user') as role,
                 coalesce(ar.comment_banned_until > now(), false) as banned
          from comments_private.usernames un
          left join comments_private.account_roles ar on ar.user_key = un.user_key
          where un.username ilike '%' || regexp_replace(btrim(p_name), '([\\%_])', '\\\1', 'g') || '%'
          order by un.username limit 20) x), '[]'::jsonb);
end;
$$;

-- Directory actions are limited to regular members with a comment username.
create or replace function public.comments_mod_set_member_ban(
  p_account_ref text, p_on boolean, p_days integer default null
)
returns void language plpgsql security definer set search_path = '' as $$
declare
  v_uid text := comments_private.uid();
  v_role text;
begin
  perform comments_private.require_mod(v_uid);
  if p_on is null or (p_days is not null and p_days not between 1 and 3650) then
    perform comments_private.fail('PT422', 'BAD_VALUE');
  end if;
  select ar.role into v_role
  from comments_private.account_roles ar
  join comments_private.usernames un on un.user_key = ar.user_key
  where ar.user_key = p_account_ref
  for update of ar;
  if v_role is distinct from 'user' or p_account_ref = v_uid then
    perform comments_private.fail('PT403', 'NOT_ALLOWED');
  end if;
  perform comments_private.set_ban(p_account_ref, case
    when not p_on then null
    when p_days is null then 'infinity'::timestamptz
    else now() + make_interval(days => p_days)
  end);
  perform comments_private.log_action(v_uid, case when p_on then 'ban' else 'unban' end,
    p_account_ref, case when p_on then coalesce(p_days::text || ' days', 'permanent') end);
end;
$$;

revoke all on function public.comments_mod_find(text) from public;
revoke all on function public.comments_mod_set_member_ban(text, boolean, integer) from public;
grant execute on function public.comments_mod_find(text) to authenticated;
grant execute on function public.comments_mod_set_member_ban(text, boolean, integer) to authenticated;
notify pgrst, 'reload schema';


-- Source: 010_identity_and_pinned_blocks.sql
-- Keep identity ownership and the block filter consistent for existing deployments.
create or replace function comments_private.link_identity(p_code text, p_provider text, p_id text)
returns void language plpgsql security definer set search_path = '' as $$
declare
  v_hash text := encode(sha256(convert_to(coalesce(p_code, ''), 'UTF8')), 'hex');
  l comments_private.link_codes;
  v_owner text;
  v_ban timestamptz;
begin
  if p_provider not in ('discord', 'telegram') or coalesce(p_id, '') !~ '^[0-9A-Za-z_.-]{1,64}$' then
    perform comments_private.fail('PT422', 'BAD_VALUE');
  end if;
  select * into l from comments_private.link_codes where code_hash = v_hash for update;
  if not found or l.used_at is not null or l.provider <> p_provider
     or l.created_at < now() - interval '10 minutes' then
    perform comments_private.fail('PT403', 'LINK_CODE_INVALID');
  end if;

  -- Different link codes for the same provider identity share one lock.
  perform pg_advisory_xact_lock(hashtext('comments-identity:' || p_provider || ':' || p_id));
  select user_key into v_owner from comments_private.verified_identities
    where provider = p_provider and provider_id = p_id;
  if v_owner is not null and v_owner <> l.user_key then
    if comments_private.account_exists(v_owner) then
      perform comments_private.fail('PT403', 'IDENTITY_TAKEN');
    end if;
    delete from comments_private.verified_identities where provider = p_provider and provider_id = p_id;  -- its account is gone
  end if;

  insert into comments_private.verified_identities (provider, provider_id, user_key)
  values (p_provider, p_id, l.user_key) on conflict do nothing;
  if not found and not exists (
    select 1 from comments_private.verified_identities
    where provider = p_provider and provider_id = p_id and user_key = l.user_key
  ) then
    perform comments_private.fail('PT403', 'IDENTITY_TAKEN');
  end if;
  update comments_private.link_codes set used_at = now() where code_hash = v_hash;

  select comment_banned_until into v_ban from comments_private.ban_records
    where identity_hash = comments_private.identity_hash(p_provider, p_id) and comment_banned_until > now();
  perform comments_private.touch_account(l.user_key);
  update comments_private.account_roles
    set verified_at = coalesce(verified_at, now()),
        comment_banned_until = case when v_ban is null then comment_banned_until
                                    else greatest(v_ban, coalesce(comment_banned_until, v_ban)) end
    where user_key = l.user_key;
  -- an account that is banned right now carries the ban to every identity it links, so a second Discord/Telegram
  -- can't be used later to start a clean account
  select comment_banned_until into v_ban from comments_private.account_roles
    where user_key = l.user_key and comment_banned_until > now();
  if v_ban is not null then perform comments_private.set_ban(l.user_key, v_ban); end if;
end;
$$;

create or replace function public.comments_list(
  p_subject text, p_sort text default 'top', p_parent bigint default null,
  p_limit integer default 20, p_after jsonb default null)
returns jsonb language plpgsql stable security definer set search_path = '' as $$
declare
  v_uid text := comments_private.uid();
  v_limit integer := least(greatest(coalesce(p_limit, 20), 1), 50);
  v_ids bigint[];
  v_more boolean;
  v_last record;
  v_pinned jsonb := '[]'::jsonb;
begin
  if not comments_private.valid_subject(p_subject) then
    perform comments_private.fail('PT422', 'BAD_SUBJECT');
  end if;

  if p_parent is not null then
    v_ids := array(
      select c.id from comments_private.comments c
      where c.subject_key = p_subject and c.parent_id = p_parent and c.status = 'visible'
        and not exists (select 1 from comments_private.blocks b
                        where b.blocker_key = v_uid and b.blocked_key = c.user_key)
        and (p_after is null or (c.created_at, c.id) >
             ((p_after->>'t')::timestamptz, (p_after->>'id')::bigint))
      order by c.created_at, c.id limit v_limit + 1);
  elsif p_sort = 'new' then
    v_ids := array(
      select c.id from comments_private.comments c
      where c.subject_key = p_subject and c.parent_id is null and c.status = 'visible' and not c.pinned
        and not exists (select 1 from comments_private.blocks b
                        where b.blocker_key = v_uid and b.blocked_key = c.user_key)
        and (p_after is null or (c.created_at, c.id) <
             ((p_after->>'t')::timestamptz, (p_after->>'id')::bigint))
      order by c.created_at desc, c.id desc limit v_limit + 1);
  else
    v_ids := array(
      select c.id from comments_private.comments c
      where c.subject_key = p_subject and c.parent_id is null and c.status = 'visible' and not c.pinned
        and not exists (select 1 from comments_private.blocks b
                        where b.blocker_key = v_uid and b.blocked_key = c.user_key)
        and (p_after is null or (c.vote_score, c.id) <
             ((p_after->>'s')::integer, (p_after->>'id')::bigint))
      order by c.vote_score desc, c.id desc limit v_limit + 1);
  end if;

  v_more := coalesce(array_length(v_ids, 1), 0) > v_limit;
  if v_more then v_ids := v_ids[1:v_limit]; end if;

  if p_parent is null and p_after is null then
    v_pinned := comments_private.render(array(
      select c.id from comments_private.comments c
      where c.subject_key = p_subject and c.parent_id is null and c.status = 'visible' and c.pinned
        and not exists (select 1 from comments_private.blocks b
                        where b.blocker_key = v_uid and b.blocked_key = c.user_key)
      order by c.created_at desc), v_uid);
  end if;

  select c.created_at, c.vote_score, c.id into v_last
    from comments_private.comments c where c.id = v_ids[array_length(v_ids, 1)];

  return jsonb_build_object(
    'paused', comments_private.is_paused(p_subject),
    'pinned', v_pinned,
    'items', comments_private.render(v_ids, v_uid),
    'next', case when v_more then
      jsonb_build_object('t', v_last.created_at, 's', v_last.vote_score, 'id', v_last.id) end);
end;
$$;

notify pgrst, 'reload schema';


-- Source: 011_report_thresholds.sql
-- Queue a comment at three distinct reports and auto-hide regular members at five.
insert into comments_private.settings (key, value) values
  ('report_queue_at', 3), ('report_hide_at', 5)
on conflict (key) do update set value = excluded.value;

create or replace function public.comments_mod_queue(
  p_kind text default 'reports', p_limit integer default 30, p_after bigint default null)
returns jsonb language plpgsql stable security definer set search_path = '' as $$
declare
  v_uid text := comments_private.uid();
  v_limit integer := least(greatest(coalesce(p_limit, 30), 1), 100);
  v_ids bigint[];
  v_more boolean;
begin
  perform comments_private.require_mod(v_uid);
  if p_kind not in ('reports', 'review', 'hidden') then perform comments_private.fail('PT422', 'BAD_VALUE'); end if;
  v_ids := array(
    select c.id from comments_private.comments c
    where (p_after is null or c.id < p_after)
      and case p_kind
        when 'reports' then c.status in ('visible', 'hidden') and exists (
          select 1 from comments_private.reports r
          where r.comment_id = c.id and r.created_at > coalesce(c.restored_at, '-infinity')
          offset (comments_private.setting('report_queue_at') - 1))
        when 'review' then c.needs_review and c.status = 'visible'
        else c.status = 'hidden' end
    order by c.id desc limit v_limit + 1);
  v_more := coalesce(array_length(v_ids, 1), 0) > v_limit;
  if v_more then v_ids := v_ids[1:v_limit]; end if;
  return jsonb_build_object(
    'items', coalesce((
      select jsonb_agg(r.item || jsonb_build_object(
        'status', c.status, 'report_count', c.report_count, 'needs_review', c.needs_review,
        'account_ref', c.user_key,
        'reasons', coalesce((select jsonb_object_agg(x.reason, x.n) from (
            select reason, count(*) n from comments_private.reports
            where comment_id = c.id group by reason) x), '{}'::jsonb)) order by r.ord)
      from jsonb_array_elements(comments_private.render(v_ids, v_uid)) with ordinality r(item, ord)
      join comments_private.comments c on c.id = (r.item->>'id')::bigint), '[]'::jsonb),
    'next', case when v_more then to_jsonb(v_ids[array_length(v_ids, 1)]) end);
end;
$$;

notify pgrst, 'reload schema';


-- Source: 012_username_changes.sql
-- Existing accounts get the same three immediate changes as newly named accounts.
alter table comments_private.usernames
  add column if not exists immediate_changes_used smallint not null default 0
  check (immediate_changes_used between 0 and 3);

insert into comments_private.settings (key, value) values ('username_change_days', 14)
on conflict (key) do update set value = excluded.value;

create or replace function public.comments_set_username(p_name text)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare
  v_uid text := comments_private.uid();
  v_name text := btrim(coalesce(p_name, ''));
  v_normalized text;
  v_available_at timestamptz;
  v_old comments_private.usernames;
  v_other comments_private.usernames;
begin
  perform comments_private.touch_account(v_uid);
  perform comments_private.require_verified(v_uid);
  if v_name !~ '^[A-Za-z0-9][A-Za-z0-9_.]{1,18}[A-Za-z0-9]$' or v_name ~ '[_.]{2}' then
    perform comments_private.fail('PT422', 'USERNAME_INVALID');
  end if;
  if not comments_private.name_allowed(v_name, v_uid) or comments_private.word_check(v_name) is not null
     or comments_private.word_check(regexp_replace(v_name, '[_.]', ' ', 'g')) is not null then      -- '_' counts as a letter to the word rule
    perform comments_private.fail('PT403', 'USERNAME_NOT_ALLOWED');
  end if;

  perform pg_advisory_xact_lock(hashtext('comments-username-account'), hashtext(v_uid));
  select * into v_old from comments_private.usernames where user_key = v_uid;
  if found then
    if v_old.username = v_name then
      return jsonb_build_object('username', v_name);
    end if;
    v_available_at := v_old.changed_at + make_interval(days => comments_private.setting('username_change_days'));
    if v_old.immediate_changes_used = 3 and v_available_at > now() then
      perform comments_private.fail('PT403', 'USERNAME_CHANGE_LOCKED', v_available_at::text);
    end if;
  end if;

  v_normalized := comments_private.norm(v_name);
  perform pg_advisory_xact_lock(hashtext('comments-username-name'), hashtext(v_normalized));
  select * into v_other from comments_private.usernames
    where comments_private.norm(username) = v_normalized and user_key <> v_uid;
  if found then
    if comments_private.account_exists(v_other.user_key) then
      perform comments_private.fail('PT409', 'USERNAME_TAKEN');
    end if;
    delete from comments_private.usernames where user_key = v_other.user_key;      -- that account is gone: free the name
  end if;

  insert into comments_private.usernames (user_key, username) values (v_uid, v_name)
  on conflict (user_key) do update set username = excluded.username, changed_at = now(),
    immediate_changes_used = least(comments_private.usernames.immediate_changes_used + 1, 3);
  return jsonb_build_object('username', v_name);
end;
$$;

create or replace function public.comments_me()
returns jsonb language plpgsql security definer set search_path = '' as $$
declare
  v_uid text := comments_private.uid();
  a comments_private.account_roles;
  u comments_private.usernames;
begin
  perform comments_private.refresh_admin_roles();
  perform comments_private.touch_account(v_uid);
  select * into a from comments_private.account_roles where user_key = v_uid;
  select * into u from comments_private.usernames where user_key = v_uid;
  return jsonb_build_object(
    'role', a.role,
    'verified', a.verified_at is not null,
    'username', u.username,
    'username_changes_remaining', 3 - coalesce(u.immediate_changes_used, 0),
    'username_change_available_at', case when u.immediate_changes_used = 3 then
      u.changed_at + make_interval(days => comments_private.setting('username_change_days')) end,
    'rules_accepted', a.rules_accepted_at is not null,
    'banned', a.comment_banned_until is not null and a.comment_banned_until > now(),
    'banned_until', case when a.comment_banned_until = 'infinity' then null else a.comment_banned_until end,
    'ban_permanent', a.comment_banned_until = 'infinity'
  );
end;
$$;

notify pgrst, 'reload schema';


-- Source: 013_hardening.sql
-- Found by the pre-merge audit.

-- 1. A comment made only of newlines, tabs or blank-looking characters counted as text.
--    Trim every kind of whitespace (and the invisible fillers) from both ends, not just spaces.
create or replace function comments_private.clean_body(p_text text)
returns text language sql immutable set search_path = '' as $$
  select regexp_replace(regexp_replace(regexp_replace(regexp_replace(
    p_text, '[\u0001-\u0008\u000b\u000c\u000e-\u001f\u007f\u200b-\u200f\u202a-\u202e\u2060-\u2064\u2066-\u2069\ufeff]', '', 'g'),
    '\r\n?', E'\n', 'g'), '\n{3,}', E'\n\n', 'g'),
    '^[\s\u00a0\u1680\u2000-\u200a\u2028\u2029\u202f\u205f\u3000\u115f\u1160\u3164\u2800]+|[\s\u00a0\u1680\u2000-\u200a\u2028\u2029\u202f\u205f\u3000\u115f\u1160\u3164\u2800]+$', '', 'g');
$$;

-- 2. Ids and numbers had no length limit, so anyone could open threads with 40-digit ids.
create or replace function comments_private.valid_subject(p_subject text)
returns boolean language sql immutable set search_path = '' as $$
  select p_subject ~ '^(mal:[0-9]{1,9}:(ep|ch):[0-9]{1,6}(\.[0-9]{1,3})?|tmdb:tv:[0-9]{1,9}:s[0-9]{1,4}e[0-9]{1,5}|tmdb:movie:[0-9]{1,9})$';
$$;

notify pgrst, 'reload schema';


-- Source: 014_mangabaka_threads.sql
-- Manga, manhwa, manhua and novels that have no MAL page hang their comments on a MangaBaka id:
-- 'mb:ID:ch:N' for a chapter, 'mb:ID' for the whole series (counts, pause). MAL stays the first choice.

create or replace function comments_private.valid_subject(p_subject text)
returns boolean language sql immutable set search_path = '' as $$
  select p_subject ~ '^(mal:[0-9]{1,9}:(ep|ch):[0-9]{1,6}(\.[0-9]{1,3})?|mb:[0-9]{1,9}:ch:[0-9]{1,6}(\.[0-9]{1,3})?|tmdb:tv:[0-9]{1,9}:s[0-9]{1,4}e[0-9]{1,5}|tmdb:movie:[0-9]{1,9})$';
$$;

create or replace function public.comments_counts(p_show text)
returns jsonb language plpgsql stable security definer set search_path = '' as $$
begin
  perform comments_private.uid();
  if p_show !~ '^(mal:[0-9]{1,9}|mb:[0-9]{1,9}|tmdb:tv:[0-9]{1,9})$' then
    perform comments_private.fail('PT422', 'BAD_SUBJECT');
  end if;
  return coalesce((
    select jsonb_object_agg(t.subject_key, t.n) from comments_private.thread_counts t
    where t.subject_key like p_show || ':%' and t.n > 0), '{}'::jsonb);
end;
$$;

create or replace function public.comments_admin_pause(p_subject text, p_on boolean default true)
returns void language plpgsql security definer set search_path = '' as $$
declare v_uid text := comments_private.uid();
begin
  perform comments_private.require_admin(v_uid);
  if p_subject <> '*' and not comments_private.valid_subject(p_subject)
     and p_subject !~ '^(mal:[0-9]{1,9}|mb:[0-9]{1,9}|tmdb:tv:[0-9]{1,9})$' then
    perform comments_private.fail('PT422', 'BAD_SUBJECT');
  end if;
  if p_on then
    insert into comments_private.comment_flags (subject_key, created_by) values (p_subject, v_uid) on conflict do nothing;
  else
    delete from comments_private.comment_flags where subject_key = p_subject;
  end if;
  perform comments_private.log_action(v_uid, case when p_on then 'pause' else 'resume' end, p_subject);
end;
$$;

notify pgrst, 'reload schema';


-- Source: 015_profile_card.sql
-- Profile card: what the app may show about a commenter, found through one of their comments.
-- The app never learns the account key; only name, photo, badge, join date and two counts.
create or replace function public.comments_profile(p_id bigint)
returns jsonb language plpgsql stable security definer set search_path = '' as $$
declare
  v_uid text := comments_private.uid();
  v_author text;
  r jsonb;
begin
  select user_key into v_author from comments_private.comments where id = p_id and status = 'visible';
  if v_author is null then perform comments_private.fail('PT404', 'NOT_FOUND'); end if;
  select jsonb_build_object(
    'name', case when un.username is not null and vp.user_key is not null then un.username else '[deleted user]' end,
    'avatar', vp.avatar,
    'photo_url', vp.photo_url,
    'badge', case when ar.role in ('mod', 'admin') then ar.role end,
    'joined', ar.created_at,
    'comments', (select count(*) from comments_private.comments c where c.user_key = v_author and c.status = 'visible'),
    'votes', (select coalesce(sum(greatest(c.vote_score, 0)), 0) from comments_private.comments c where c.user_key = v_author and c.status = 'visible'),
    'mine', v_author = v_uid,
    'blocked', exists (select 1 from comments_private.blocks b where b.blocker_key = v_uid and b.blocked_key = v_author))
  into r
  from (select 1) s
  left join public.viewer_profiles vp on vp.user_key = v_author and vp.profile_id = 'default'
  left join comments_private.account_roles ar on ar.user_key = v_author
  left join comments_private.usernames un on un.user_key = v_author;
  return r;
end;
$$;

create or replace function public.comments_unblock(p_id bigint)
returns void language plpgsql security definer set search_path = '' as $$
declare
  v_uid text := comments_private.uid();
  v_author text;
begin
  select user_key into v_author from comments_private.comments where id = p_id;
  if v_author is null then perform comments_private.fail('PT404', 'NOT_FOUND'); end if;
  delete from comments_private.blocks where blocker_key = v_uid and blocked_key = v_author;
end;
$$;

revoke all on function public.comments_profile(bigint), public.comments_unblock(bigint) from public;
grant execute on function public.comments_profile(bigint), public.comments_unblock(bigint) to authenticated;
notify pgrst, 'reload schema';


-- Source: 016_duplicate_window.sql
-- The duplicate guard now only stops an accidental double-send (same thread, within a minute).
create or replace function public.comments_post(
  p_subject text, p_body text, p_profile_id text default 'default',
  p_spoiler boolean default false, p_parent bigint default null,
  p_gif_url text default null)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare
  v_uid text := comments_private.uid();
  v_body text := coalesce(p_body, '');
  v_new boolean;
  v_per_min integer;
  v_links integer;
  v_word text;
  v_root bigint;
  v_parent record;
  v_id bigint;
  v_gif text := nullif(btrim(coalesce(p_gif_url, '')), '');
begin
  perform comments_private.touch_account(v_uid);
  perform pg_advisory_xact_lock(hashtext('comments:' || v_uid));
  if not comments_private.valid_subject(p_subject) then
    perform comments_private.fail('PT422', 'BAD_SUBJECT');
  end if;
  if v_gif is not null and not comments_private.gif_allowed(v_gif) then
    perform comments_private.fail('PT422', 'BAD_GIF');
  end if;
  if char_length(v_body) <= 2000 then v_body := comments_private.clean_body(v_body); end if;
  -- a GIF can stand on its own; plain text still needs 1 to 500 characters
  if char_length(v_body) not between (case when v_gif is null then 1 else 0 end) and 500 then
    perform comments_private.fail('PT422', 'BODY_LENGTH');
  end if;
  perform comments_private.require_can_write(v_uid, p_profile_id, p_subject);

  v_new := comments_private.is_new_account(v_uid);
  v_per_min := case when v_new then comments_private.setting('new_per_minute')
                    else comments_private.setting('per_minute') end;
  if (select count(*) from comments_private.comments
      where user_key = v_uid and created_at > now() - interval '1 minute') >= v_per_min
     or (select count(*) from comments_private.comments
         where user_key = v_uid and created_at > now() - interval '1 day')
        >= comments_private.setting('per_day') then
    perform comments_private.fail('PT429', 'RATE_LIMIT');
  end if;
  -- only an accidental double-send: the same words on the same thread within a minute
  if exists (select 1 from comments_private.comments
             where user_key = v_uid and subject_key = p_subject and lower(body) = lower(v_body)
               and gif_url is not distinct from v_gif
               and created_at > now() - interval '1 minute') then
    perform comments_private.fail('PT422', 'DUPLICATE');
  end if;
  v_links := case when v_new then 0 else comments_private.setting('max_links') end;
  if comments_private.link_count(v_body) > v_links then
    perform comments_private.fail('PT422', 'TOO_MANY_LINKS');
  end if;
  v_word := comments_private.word_check(v_body);
  if v_word = 'hard' then perform comments_private.fail('PT422', 'WORD_BLOCKED'); end if;

  if p_parent is not null then
    select id, parent_id, subject_key, status into v_parent
      from comments_private.comments where id = p_parent;
    if not found or v_parent.status <> 'visible' or v_parent.subject_key <> p_subject then
      perform comments_private.fail('PT422', 'BAD_PARENT');
    end if;
    v_root := coalesce(v_parent.parent_id, v_parent.id);   -- replies stay one level deep
  end if;

  insert into comments_private.comments
    (user_key, profile_id, subject_key, parent_id, body, gif_url, is_spoiler, needs_review)
  values (v_uid, p_profile_id, p_subject, v_root, v_body, v_gif, coalesce(p_spoiler, false), coalesce(v_word = 'soft', false))
  returning id into v_id;

  return comments_private.render(array[v_id], v_uid) -> 0;
end;
$$;

notify pgrst, 'reload schema';


-- Source: 017_username_search_index.sql
-- Staff search finds people by part of a name (ilike '%x%'), which scans every username.
-- A trigram index makes it fast however many people sign up. Safe to run twice.
create extension if not exists pg_trgm with schema extensions;
create index if not exists usernames_search_trgm on comments_private.usernames using gin (username extensions.gin_trgm_ops);


-- Source: 018_word_check_stretch.sql
-- The word filter also catches stretched spellings ("fuuuck", "niggaaa").
-- It squeezes runs of 3 or more of the same character two ways (to one, and to two), so a word with a real
-- double letter still matches, and checks each version. Normal words never repeat a letter 3 times, and
-- 2-letter doubles are left alone, so words like "Niigata" or "balloon" are not touched.
-- Also: a loose rule whose pattern has no a-z/0-9 left after cleaning (all Devanagari, say) can never match;
-- before this it matched every comment.
create or replace function comments_private.word_check(p_body text)
returns text language sql stable set search_path = '' as $$
  with b as (
    select lower(p_body) as l, comments_private.norm(p_body) as n
  ), v as (
    select l, n,
      regexp_replace(l, '(.)\1{2,}', '\1', 'g')   as l1, regexp_replace(l, '(.)\1{2,}', '\1\1', 'g') as l2,
      regexp_replace(n, '(.)\1{2,}', '\1', 'g')   as n1, regexp_replace(n, '(.)\1{2,}', '\1\1', 'g') as n2
    from b
  )
  select min(r.kind) from comments_private.word_rules r cross join v
  cross join lateral (select comments_private.norm(r.pattern) as np,
                             '\m' || regexp_replace(lower(r.pattern), '([^a-z0-9 ])', '\\\1', 'g') || '\M' as re) p
  where case when r.loose
          then p.np <> '' and (v.n like '%' || p.np || '%' or v.n1 like '%' || p.np || '%' or v.n2 like '%' || p.np || '%')
          else (v.l ~ p.re or v.l1 ~ p.re or v.l2 ~ p.re)
        end;
$$;


-- Source: 019_word_check_cjk.sql
-- A loose rule that has no a-z or 0-9 in it (Japanese, Devanagari...) is now matched as plain text inside the
-- comment. Japanese has no spaces between words, so whole-word matching can never find one, and the usual
-- letters-only cleaning would leave such a pattern empty (018 made that match nothing). Ordinary loose
-- rules, and whole-word rules, work as before; stretched spellings are still squeezed first.
-- Text is folded with NFKC first, so fullwidth and compatibility forms (ｓｈｉｔ) read as plain letters.
-- MATERIALIZED: without it Postgres 17 re-does the squeezing once per rule, which made a 250-letter comment take
-- seconds. Postgres 18 happened to cope, but a function should not depend on that.
create or replace function comments_private.word_check(p_body text)
returns text language sql stable set search_path = '' as $$
  with b as materialized (
    select lower(normalize(p_body, nfkc)) as l, comments_private.norm(normalize(p_body, nfkc)) as n
  ), v as materialized (
    select l, n,
      regexp_replace(l, '(.)\1{2,}', '\1', 'g')   as l1, regexp_replace(l, '(.)\1{2,}', '\1\1', 'g') as l2,
      regexp_replace(n, '(.)\1{2,}', '\1', 'g')   as n1, regexp_replace(n, '(.)\1{2,}', '\1\1', 'g') as n2
    from b
  )
  select min(r.kind) from comments_private.word_rules r cross join v
  cross join lateral (select comments_private.norm(r.pattern) as np, lower(r.pattern) as lp,
                             '\m' || regexp_replace(lower(r.pattern), '([^a-z0-9 ])', '\\\1', 'g') || '\M' as re) p
  where length(btrim(r.pattern)) > 0
    and case when r.loose
          then case when p.np <> ''
                 then (v.n like '%' || p.np || '%' or v.n1 like '%' || p.np || '%' or v.n2 like '%' || p.np || '%')
                 else position(p.lp in v.l) > 0
               end
          else (v.l ~ p.re or v.l1 ~ p.re or v.l2 ~ p.re)
        end;
$$;


-- Source: 020_ai_review.sql
-- Second opinion on new comments from an outside text-safety service. It only ever FLAGS: a comment it dislikes keeps
-- its place and waits in the moderators' review queue (needs_review), exactly like a "soft" word. Nothing is hidden
-- or blocked by it. The worker (ai_review_service.py) runs as the limited role comments_ai and can do two things:
-- list comments that still need checking, and record a result.
create table if not exists comments_private.ai_checks (
  comment_id bigint primary key references comments_private.comments (id) on delete cascade,
  checked_at timestamptz not null default now(),   -- the version of the text that was checked (see ai_pending.seen)
  flagged boolean not null,
  category text,
  score real
);
revoke all on comments_private.ai_checks from public;

do $$
begin
  if not exists (select 1 from pg_roles where rolname = 'comments_ai') then
    create role comments_ai nologin;
  end if;
end;
$$;

-- (Re-runnable while this is still being built: drop the older shapes first. Nothing depends on them.)
drop function if exists comments_private.ai_pending(integer);
drop function if exists comments_private.ai_record(bigint, boolean, text, real);

-- Visible comments never checked, or edited since the last check (so an edit can't smuggle text past it).
-- Recent only: a backlog older than 2 days is not worth sending anywhere.
create or replace function comments_private.ai_pending(p_limit integer)
returns table (id bigint, body text, seen timestamptz) language sql stable security definer set search_path = '' as $$
  -- seen = which version of the text is being sent (its last edit, or its creation). The worker hands it back to
  -- ai_record, so an edit made while the check is in flight is still newer than what was checked.
  select c.id, c.body, coalesce(c.edited_at, c.created_at)
  from comments_private.comments c
  left join comments_private.ai_checks a on a.comment_id = c.id
  where c.status = 'visible'
    and c.created_at > now() - interval '2 days'
    and char_length(c.body) >= 3
    and (a.comment_id is null or (c.edited_at is not null and c.edited_at > a.checked_at))
  order by c.id
  limit least(greatest(coalesce(p_limit, 20), 1), 50);
$$;

create or replace function comments_private.ai_record(p_id bigint, p_flagged boolean, p_category text, p_score real,
                                                       p_seen timestamptz)
returns void language plpgsql security definer set search_path = '' as $$
begin
  if p_id is null then return; end if;
  insert into comments_private.ai_checks (comment_id, checked_at, flagged, category, score)
  values (p_id, coalesce(p_seen, now()), coalesce(p_flagged, false), left(p_category, 40), p_score)
  on conflict (comment_id) do update
    set checked_at = excluded.checked_at, flagged = excluded.flagged, category = excluded.category, score = excluded.score;
  if p_flagged then
    update comments_private.comments set needs_review = true where id = p_id and status = 'visible';
  end if;
exception when foreign_key_violation then
  null;       -- the comment was deleted while it was being checked
end;
$$;

revoke all on function comments_private.ai_pending(integer) from public;
revoke all on function comments_private.ai_record(bigint, boolean, text, real, timestamptz) from public;
grant usage on schema comments_private to comments_ai;
grant execute on function comments_private.ai_pending(integer) to comments_ai;
grant execute on function comments_private.ai_record(bigint, boolean, text, real, timestamptz) to comments_ai;


-- Source: 021_ai_auto_hide.sql
-- The second-opinion check may now HIDE a comment, not only flag it, when the outside service is very sure (see
-- HIDE_AT in ai_review_service.py). It hides the same way a pile of reports does: status 'hidden', so it shows in
-- the moderators' "hidden" list and "restore" puts it back. Like the report auto-hide, it never hides staff.
drop function if exists comments_private.ai_record(bigint, boolean, text, real, timestamptz);

create or replace function comments_private.ai_record(p_id bigint, p_flagged boolean, p_category text, p_score real,
                                                       p_seen timestamptz, p_hide boolean default false)
returns void language plpgsql security definer set search_path = '' as $$
declare v_user text;
begin
  if p_id is null then return; end if;
  insert into comments_private.ai_checks (comment_id, checked_at, flagged, category, score)
  values (p_id, coalesce(p_seen, now()), coalesce(p_flagged, false) or coalesce(p_hide, false), left(p_category, 40), p_score)
  on conflict (comment_id) do update
    set checked_at = excluded.checked_at, flagged = excluded.flagged, category = excluded.category, score = excluded.score;
  if coalesce(p_flagged, false) or coalesce(p_hide, false) then
    select user_key into v_user from comments_private.comments where id = p_id;
    if coalesce(p_hide, false) and not comments_private.is_staff(v_user) then
      update comments_private.comments set status = 'hidden', needs_review = true where id = p_id and status = 'visible';
    else
      update comments_private.comments set needs_review = true where id = p_id and status = 'visible';
    end if;
  end if;
exception when foreign_key_violation then
  null;       -- the comment was deleted while it was being checked
end;
$$;

revoke all on function comments_private.ai_record(bigint, boolean, text, real, timestamptz, boolean) from public;
grant execute on function comments_private.ai_record(bigint, boolean, text, real, timestamptz, boolean) to comments_ai;


-- Source: 022_staff_badge_every_profile.sql
-- A moderator's or admin's MOD / ADMIN tag now shows on every profile of their account, not only the main one.
CREATE OR REPLACE FUNCTION comments_private.render(p_ids bigint[], p_uid text)
 RETURNS jsonb
 LANGUAGE sql
 STABLE
 SET search_path TO ''
AS $function$
  select coalesce(jsonb_agg(x.item order by x.ord), '[]'::jsonb) from (
    select t.ord, jsonb_build_object(
      'id', c.id,
      'parent_id', c.parent_id,
      'subject_key', c.subject_key,
      'body', c.body,
      'gif_url', c.gif_url,
      'is_spoiler', c.is_spoiler,
      'pinned', c.pinned,
      'score', c.vote_score,
      'reply_count', c.reply_count,
      'created_at', c.created_at,
      'edited_at', c.edited_at,
      'mine', c.user_key = p_uid,
      'my_vote', coalesce(v.value, 0),
      'author', jsonb_build_object(
        'name', case when un.username is not null
                          and exists (select 1 from public.viewer_profiles x where x.user_key = c.user_key)
                     then un.username else '[deleted user]' end,
        'avatar', vp.avatar,
        'photo_url', vp.photo_url),
      'badge', case when ar.role in ('mod', 'admin') then ar.role end
    ) as item
    from unnest(p_ids) with ordinality as t(id, ord)
    join comments_private.comments c on c.id = t.id
    left join public.viewer_profiles vp on vp.user_key = c.user_key and vp.profile_id = 'default'
    left join comments_private.account_roles ar on ar.user_key = c.user_key
    left join comments_private.usernames un on un.user_key = c.user_key
    left join comments_private.votes v on v.comment_id = c.id and v.user_key = p_uid
  ) x;
$function$
;


-- Source: 023_reply_to.sql
-- A reply to a reply stays in the same thread (one level deep) but now remembers WHICH comment it answers, so the
-- app can show "Replying to @name". The app sends the comment it is answering as the parent, as before; the
-- server works out the thread and the answered reply. A comment that was hidden or deleted shows no name.
alter table comments_private.comments add column if not exists reply_to bigint
  references comments_private.comments(id) on delete set null;

CREATE OR REPLACE FUNCTION comments_private.render(p_ids bigint[], p_uid text)
 RETURNS jsonb
 LANGUAGE sql
 STABLE
 SET search_path TO ''
AS $function$
  select coalesce(jsonb_agg(x.item order by x.ord), '[]'::jsonb) from (
    select t.ord, jsonb_build_object(
      'id', c.id,
      'parent_id', c.parent_id,
      'subject_key', c.subject_key,
      'body', c.body,
      'gif_url', c.gif_url,
      'is_spoiler', c.is_spoiler,
      'pinned', c.pinned,
      'score', c.vote_score,
      'reply_count', c.reply_count,
      'created_at', c.created_at,
      'edited_at', c.edited_at,
      'mine', c.user_key = p_uid,
      'my_vote', coalesce(v.value, 0),
      'author', jsonb_build_object(
        'name', case when un.username is not null
                          and exists (select 1 from public.viewer_profiles x where x.user_key = c.user_key)
                     then un.username else '[deleted user]' end,
        'avatar', vp.avatar,
        'photo_url', vp.photo_url),
      'badge', case when ar.role in ('mod', 'admin') then ar.role end,
      'reply_to', case when c.reply_to is not null then jsonb_build_object('id', c.reply_to,
        'name', case when rt.status = 'visible' then run.username end) end
    ) as item
    from unnest(p_ids) with ordinality as t(id, ord)
    join comments_private.comments c on c.id = t.id
    left join public.viewer_profiles vp on vp.user_key = c.user_key and vp.profile_id = 'default'
    left join comments_private.account_roles ar on ar.user_key = c.user_key
    left join comments_private.usernames un on un.user_key = c.user_key
    left join comments_private.votes v on v.comment_id = c.id and v.user_key = p_uid
    left join comments_private.comments rt on rt.id = c.reply_to
    left join comments_private.usernames run on run.user_key = rt.user_key
  ) x;
$function$;

CREATE OR REPLACE FUNCTION public.comments_post(p_subject text, p_body text, p_profile_id text DEFAULT 'default'::text, p_spoiler boolean DEFAULT false, p_parent bigint DEFAULT NULL::bigint, p_gif_url text DEFAULT NULL::text)
 RETURNS jsonb
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO ''
AS $function$
declare
  v_uid text := comments_private.uid();
  v_body text := coalesce(p_body, '');
  v_new boolean;
  v_per_min integer;
  v_links integer;
  v_word text;
  v_root bigint;
  v_parent record;
  v_id bigint;
  v_gif text := nullif(btrim(coalesce(p_gif_url, '')), '');
  v_reply_to bigint;
begin
  perform comments_private.touch_account(v_uid);
  perform pg_advisory_xact_lock(hashtext('comments:' || v_uid));
  if not comments_private.valid_subject(p_subject) then
    perform comments_private.fail('PT422', 'BAD_SUBJECT');
  end if;
  if v_gif is not null and not comments_private.gif_allowed(v_gif) then
    perform comments_private.fail('PT422', 'BAD_GIF');
  end if;
  if char_length(v_body) <= 2000 then v_body := comments_private.clean_body(v_body); end if;
  -- a GIF can stand on its own; plain text still needs 1 to 500 characters
  if char_length(v_body) not between (case when v_gif is null then 1 else 0 end) and 500 then
    perform comments_private.fail('PT422', 'BODY_LENGTH');
  end if;
  perform comments_private.require_can_write(v_uid, p_profile_id, p_subject);

  v_new := comments_private.is_new_account(v_uid);
  v_per_min := case when v_new then comments_private.setting('new_per_minute')
                    else comments_private.setting('per_minute') end;
  if (select count(*) from comments_private.comments
      where user_key = v_uid and created_at > now() - interval '1 minute') >= v_per_min
     or (select count(*) from comments_private.comments
         where user_key = v_uid and created_at > now() - interval '1 day')
        >= comments_private.setting('per_day') then
    perform comments_private.fail('PT429', 'RATE_LIMIT');
  end if;
  -- only an accidental double-send: the same words on the same thread within a minute
  if exists (select 1 from comments_private.comments
             where user_key = v_uid and subject_key = p_subject and lower(body) = lower(v_body)
               and gif_url is not distinct from v_gif
               and created_at > now() - interval '1 minute') then
    perform comments_private.fail('PT422', 'DUPLICATE');
  end if;
  v_links := case when v_new then 0 else comments_private.setting('max_links') end;
  if comments_private.link_count(v_body) > v_links then
    perform comments_private.fail('PT422', 'TOO_MANY_LINKS');
  end if;
  v_word := comments_private.word_check(v_body);
  if v_word = 'hard' then perform comments_private.fail('PT422', 'WORD_BLOCKED'); end if;

  if p_parent is not null then
    select id, parent_id, subject_key, status into v_parent
      from comments_private.comments where id = p_parent;
    if not found or v_parent.status <> 'visible' or v_parent.subject_key <> p_subject then
      perform comments_private.fail('PT422', 'BAD_PARENT');
    end if;
    v_root := coalesce(v_parent.parent_id, v_parent.id);   -- replies stay one level deep
    if v_parent.parent_id is not null then v_reply_to := v_parent.id; end if;   -- remember which reply this answers
  end if;

  insert into comments_private.comments
    (user_key, profile_id, subject_key, parent_id, reply_to, body, gif_url, is_spoiler, needs_review)
  values (v_uid, p_profile_id, p_subject, v_root, v_reply_to, v_body, v_gif, coalesce(p_spoiler, false), coalesce(v_word = 'soft', false))
  returning id into v_id;

  return comments_private.render(array[v_id], v_uid) -> 0;
end;
$function$;


-- Source: 024_allow_duplicates.sql
-- The same words can be posted again: the accidental double-send guard is gone. The per-minute and per-day
-- limits still cap spam.
CREATE OR REPLACE FUNCTION public.comments_post(p_subject text, p_body text, p_profile_id text DEFAULT 'default'::text, p_spoiler boolean DEFAULT false, p_parent bigint DEFAULT NULL::bigint, p_gif_url text DEFAULT NULL::text)
 RETURNS jsonb
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO ''
AS $function$
declare
  v_uid text := comments_private.uid();
  v_body text := coalesce(p_body, '');
  v_new boolean;
  v_per_min integer;
  v_links integer;
  v_word text;
  v_root bigint;
  v_parent record;
  v_id bigint;
  v_gif text := nullif(btrim(coalesce(p_gif_url, '')), '');
  v_reply_to bigint;
begin
  perform comments_private.touch_account(v_uid);
  perform pg_advisory_xact_lock(hashtext('comments:' || v_uid));
  if not comments_private.valid_subject(p_subject) then
    perform comments_private.fail('PT422', 'BAD_SUBJECT');
  end if;
  if v_gif is not null and not comments_private.gif_allowed(v_gif) then
    perform comments_private.fail('PT422', 'BAD_GIF');
  end if;
  if char_length(v_body) <= 2000 then v_body := comments_private.clean_body(v_body); end if;
  -- a GIF can stand on its own; plain text still needs 1 to 500 characters
  if char_length(v_body) not between (case when v_gif is null then 1 else 0 end) and 500 then
    perform comments_private.fail('PT422', 'BODY_LENGTH');
  end if;
  perform comments_private.require_can_write(v_uid, p_profile_id, p_subject);

  v_new := comments_private.is_new_account(v_uid);
  v_per_min := case when v_new then comments_private.setting('new_per_minute')
                    else comments_private.setting('per_minute') end;
  if (select count(*) from comments_private.comments
      where user_key = v_uid and created_at > now() - interval '1 minute') >= v_per_min
     or (select count(*) from comments_private.comments
         where user_key = v_uid and created_at > now() - interval '1 day')
        >= comments_private.setting('per_day') then
    perform comments_private.fail('PT429', 'RATE_LIMIT');
  end if;
  v_links := case when v_new then 0 else comments_private.setting('max_links') end;
  if comments_private.link_count(v_body) > v_links then
    perform comments_private.fail('PT422', 'TOO_MANY_LINKS');
  end if;
  v_word := comments_private.word_check(v_body);
  if v_word = 'hard' then perform comments_private.fail('PT422', 'WORD_BLOCKED'); end if;

  if p_parent is not null then
    select id, parent_id, subject_key, status into v_parent
      from comments_private.comments where id = p_parent;
    if not found or v_parent.status <> 'visible' or v_parent.subject_key <> p_subject then
      perform comments_private.fail('PT422', 'BAD_PARENT');
    end if;
    v_root := coalesce(v_parent.parent_id, v_parent.id);   -- replies stay one level deep
    if v_parent.parent_id is not null then v_reply_to := v_parent.id; end if;   -- remember which reply this answers
  end if;

  insert into comments_private.comments
    (user_key, profile_id, subject_key, parent_id, reply_to, body, gif_url, is_spoiler, needs_review)
  values (v_uid, p_profile_id, p_subject, v_root, v_reply_to, v_body, v_gif, coalesce(p_spoiler, false), coalesce(v_word = 'soft', false))
  returning id into v_id;

  return comments_private.render(array[v_id], v_uid) -> 0;
end;
$function$;


-- Source: 025_mod_screen.sql
-- The Moderation screen: tab counts, the action log, and what the AI said about a queued comment.
-- Nothing here changes who may do what.

-- How many are waiting in each tab (for the badges). Same conditions as the lists.
create or replace function public.comments_mod_counts()
returns jsonb language plpgsql stable security definer set search_path = '' as $$
begin
  perform comments_private.require_mod(comments_private.uid());
  return jsonb_build_object(
    'reports', (select count(*) from comments_private.comments c
                where c.status in ('visible', 'hidden') and exists (
                  select 1 from comments_private.reports r
                  where r.comment_id = c.id and r.created_at > coalesce(c.restored_at, '-infinity')
                  offset (comments_private.setting('report_queue_at') - 1))),
    'review',  (select count(*) from comments_private.comments c where c.needs_review and c.status = 'visible'),
    'hidden',  (select count(*) from comments_private.comments c where c.status = 'hidden'),
    'banned',  (select count(*) from comments_private.account_roles where comment_banned_until > now()));
end;
$$;

-- The queue items now say what the AI found (category and score), when it flagged the comment.
create or replace function public.comments_mod_queue(
  p_kind text default 'reports', p_limit integer default 30, p_after bigint default null)
returns jsonb language plpgsql stable security definer set search_path = '' as $$
declare
  v_uid text := comments_private.uid();
  v_limit integer := least(greatest(coalesce(p_limit, 30), 1), 100);
  v_ids bigint[];
  v_more boolean;
begin
  perform comments_private.require_mod(v_uid);
  if p_kind not in ('reports', 'review', 'hidden') then perform comments_private.fail('PT422', 'BAD_VALUE'); end if;
  v_ids := array(
    select c.id from comments_private.comments c
    where (p_after is null or c.id < p_after)
      and case p_kind
        when 'reports' then c.status in ('visible', 'hidden') and exists (
          select 1 from comments_private.reports r
          where r.comment_id = c.id and r.created_at > coalesce(c.restored_at, '-infinity')
          offset (comments_private.setting('report_queue_at') - 1))
        when 'review' then c.needs_review and c.status = 'visible'
        else c.status = 'hidden' end
    order by c.id desc limit v_limit + 1);
  v_more := coalesce(array_length(v_ids, 1), 0) > v_limit;
  if v_more then v_ids := v_ids[1:v_limit]; end if;
  return jsonb_build_object(
    'items', coalesce((
      select jsonb_agg(r.item || jsonb_build_object(
        'status', c.status, 'report_count', c.report_count, 'needs_review', c.needs_review,
        'account_ref', c.user_key,
        'ai', (select jsonb_build_object('category', a.category, 'score', a.score)
               from comments_private.ai_checks a where a.comment_id = c.id and a.flagged),
        'reasons', coalesce((select jsonb_object_agg(x.reason, x.n) from (
            select reason, count(*) n from comments_private.reports
            where comment_id = c.id group by reason) x), '{}'::jsonb)) order by r.ord)
      from jsonb_array_elements(comments_private.render(v_ids, v_uid)) with ordinality r(item, ord)
      join comments_private.comments c on c.id = (r.item->>'id')::bigint), '[]'::jsonb),
    'next', case when v_more then to_jsonb(v_ids[array_length(v_ids, 1)]) end);
end;
$$;

-- The action log, newest first, admins only. Names and the comment's first words are joined in so a row reads
-- as a sentence ("svoer deleted a comment by SunGodNika").
create or replace function public.comments_mod_log(p_limit integer default 40, p_after bigint default null)
returns jsonb language plpgsql stable security definer set search_path = '' as $$
declare
  v_limit integer := least(greatest(coalesce(p_limit, 40), 1), 100);
  v_rows record;
  v_items jsonb := '[]'::jsonb;
  v_last bigint;
  v_n integer := 0;
  v_more boolean := false;
begin
  perform comments_private.require_admin(comments_private.uid());
  for v_rows in
    select l.id, l.created_at, l.action, l.target, l.note,
           case when l.actor_key = 'ai' then 'AI' else (select username from comments_private.usernames where user_key = l.actor_key) end as actor,
           c.id as comment_id, left(c.body, 80) as body,
           (select username from comments_private.usernames where user_key = c.user_key) as comment_author,
           (select username from comments_private.usernames where user_key = l.target) as account_name
    from comments_private.mod_log l
    left join comments_private.comments c on l.action in ('hide', 'restore', 'dismiss', 'delete', 'pin', 'unpin')
                                          and c.id = case when l.target ~ '^[0-9]{1,18}$' then l.target::bigint end
    where p_after is null or l.id < p_after
    order by l.id desc limit v_limit + 1
  loop
    v_n := v_n + 1;
    if v_n > v_limit then v_more := true; exit; end if;
    v_last := v_rows.id;
    v_items := v_items || jsonb_build_object(
      'id', v_rows.id, 'at', v_rows.created_at, 'action', v_rows.action,
      'actor', coalesce(v_rows.actor, 'someone'),
      'comment_author', v_rows.comment_author, 'body', v_rows.body,
      'account', v_rows.account_name,
      'note', case when v_rows.action in ('set_role', 'ban', 'hide', 'delete') then v_rows.note end,
      'target', case when v_rows.action in ('pause', 'resume') then v_rows.target end);
  end loop;
  return jsonb_build_object('items', v_items, 'next', case when v_more then to_jsonb(v_last) end);
end;
$$;

-- The AI hiding a comment now leaves a row in the log too.
create or replace function comments_private.ai_record(p_id bigint, p_flagged boolean, p_category text, p_score real,
                                                       p_seen timestamptz, p_hide boolean default false)
returns void language plpgsql security definer set search_path = '' as $$
declare v_user text; v_rows integer;
begin
  if p_id is null then return; end if;
  insert into comments_private.ai_checks (comment_id, checked_at, flagged, category, score)
  values (p_id, coalesce(p_seen, now()), coalesce(p_flagged, false) or coalesce(p_hide, false), left(p_category, 40), p_score)
  on conflict (comment_id) do update
    set checked_at = excluded.checked_at, flagged = excluded.flagged, category = excluded.category, score = excluded.score;
  if coalesce(p_flagged, false) or coalesce(p_hide, false) then
    select user_key into v_user from comments_private.comments where id = p_id;
    if coalesce(p_hide, false) and not comments_private.is_staff(v_user) then
      update comments_private.comments set status = 'hidden', needs_review = true where id = p_id and status = 'visible';
      get diagnostics v_rows = row_count;
      if v_rows > 0 then
        perform comments_private.log_action('ai', 'hide', p_id::text, left(p_category, 40) || ' ' || round((p_score * 100)::numeric) || '%');
      end if;
    else
      update comments_private.comments set needs_review = true where id = p_id and status = 'visible';
    end if;
  end if;
exception when foreign_key_violation then
  null;       -- the comment was deleted while it was being checked
end;
$$;

revoke all on function comments_private.ai_record(bigint, boolean, text, real, timestamptz, boolean) from public;
grant execute on function comments_private.ai_record(bigint, boolean, text, real, timestamptz, boolean) to comments_ai;

do $$
declare f text;
begin
  for f in select p.oid::regprocedure::text from pg_proc p join pg_namespace n on n.oid = p.pronamespace
           where n.nspname = 'public' and p.proname in ('comments_mod_counts', 'comments_mod_log', 'comments_mod_queue')
  loop
    execute format('revoke all on function %s from public', f);
    execute format('grant execute on function %s to authenticated', f);
  end loop;
end;
$$;

notify pgrst, 'reload schema';


-- Source: 026_mod_screen_avatars.sql
-- The staff list, member search and action log now carry each person's avatar, and the log can be limited to
-- recent days. Nothing here changes who may do what.

create or replace function public.comments_admin_staff()
returns jsonb language plpgsql stable security definer set search_path = '' as $$
begin
  perform comments_private.require_mod(comments_private.uid());
  return coalesce((
    select jsonb_agg(jsonb_build_object('account_ref', x.user_key, 'username', x.username, 'role', x.role,
                                        'avatar', x.avatar, 'photo_url', x.photo_url)
                     order by (x.role = 'admin') desc, x.username)
    from (select ar.user_key, coalesce(un.username, '(no username)') as username, ar.role, vp.avatar, vp.photo_url
          from comments_private.account_roles ar
          left join comments_private.usernames un on un.user_key = ar.user_key
          left join public.viewer_profiles vp on vp.user_key = ar.user_key and vp.profile_id = 'default'
          where ar.role in ('mod', 'admin')) x), '[]'::jsonb);
end;
$$;

create or replace function public.comments_mod_find(p_name text)
returns jsonb language plpgsql stable security definer set search_path = '' as $$
begin
  perform comments_private.require_mod(comments_private.uid());
  if char_length(btrim(coalesce(p_name, ''))) < 2 then perform comments_private.fail('PT422', 'BAD_VALUE'); end if;
  return coalesce((
    select jsonb_agg(jsonb_build_object('account_ref', x.user_key, 'username', x.username, 'role', x.role,
                                        'banned', x.banned, 'avatar', x.avatar, 'photo_url', x.photo_url))
    from (select un.user_key, un.username, coalesce(ar.role, 'user') as role,
                 coalesce(ar.comment_banned_until > now(), false) as banned, vp.avatar, vp.photo_url
          from comments_private.usernames un
          left join comments_private.account_roles ar on ar.user_key = un.user_key
          left join public.viewer_profiles vp on vp.user_key = un.user_key and vp.profile_id = 'default'
          where un.username ilike '%' || regexp_replace(btrim(p_name), '([\\%_])', '\\\1', 'g') || '%'
          order by un.username limit 20) x), '[]'::jsonb);
end;
$$;

-- The log: optional start date, and the person who acted comes with their avatar.
drop function if exists public.comments_mod_log(integer, bigint);
create or replace function public.comments_mod_log(
  p_limit integer default 40, p_after bigint default null, p_since timestamptz default null)
returns jsonb language plpgsql stable security definer set search_path = '' as $$
declare
  v_limit integer := least(greatest(coalesce(p_limit, 40), 1), 100);
  v_rows record;
  v_items jsonb := '[]'::jsonb;
  v_last bigint;
  v_n integer := 0;
  v_more boolean := false;
begin
  perform comments_private.require_admin(comments_private.uid());
  for v_rows in
    select l.id, l.created_at, l.action, l.target, l.note,
           case when l.actor_key = 'ai' then 'AI' else (select username from comments_private.usernames where user_key = l.actor_key) end as actor,
           vp.avatar as actor_avatar, vp.photo_url as actor_photo,
           c.id as comment_id, left(c.body, 80) as body,
           (select username from comments_private.usernames where user_key = c.user_key) as comment_author,
           (select username from comments_private.usernames where user_key = l.target) as account_name
    from comments_private.mod_log l
    left join public.viewer_profiles vp on vp.user_key = l.actor_key and vp.profile_id = 'default'
    left join comments_private.comments c on l.action in ('hide', 'restore', 'dismiss', 'delete', 'pin', 'unpin')
                                          and c.id = case when l.target ~ '^[0-9]{1,18}$' then l.target::bigint end
    where (p_after is null or l.id < p_after) and (p_since is null or l.created_at >= p_since)
    order by l.id desc limit v_limit + 1
  loop
    v_n := v_n + 1;
    if v_n > v_limit then v_more := true; exit; end if;
    v_last := v_rows.id;
    v_items := v_items || jsonb_build_object(
      'id', v_rows.id, 'at', v_rows.created_at, 'action', v_rows.action,
      'actor', coalesce(v_rows.actor, 'someone'),
      'actor_avatar', v_rows.actor_avatar, 'actor_photo', v_rows.actor_photo,
      'comment_author', v_rows.comment_author, 'body', v_rows.body,
      'account', v_rows.account_name,
      'note', case when v_rows.action in ('set_role', 'ban', 'hide', 'delete') then v_rows.note end,
      'target', case when v_rows.action in ('pause', 'resume') then v_rows.target end);
  end loop;
  return jsonb_build_object('items', v_items, 'next', case when v_more then to_jsonb(v_last) end);
end;
$$;

revoke all on function public.comments_mod_log(integer, bigint, timestamptz) from public;
grant execute on function public.comments_mod_log(integer, bigint, timestamptz) to authenticated;
revoke all on function public.comments_admin_staff() from public;
grant execute on function public.comments_admin_staff() to authenticated;
revoke all on function public.comments_mod_find(text) from public;
grant execute on function public.comments_mod_find(text) to authenticated;
notify pgrst, 'reload schema';

-- AnimePlex managed Supabase compatibility and least-privilege controls.
create or replace function comments_private.uid()
returns text language plpgsql stable set search_path = '' as $$
declare v uuid := auth.uid();
begin
  if v is null or not exists (
    select 1 from auth.users u where u.id=v and u.deleted_at is null
    and not coalesce(u.is_anonymous,false)
    and (u.banned_until is null or u.banned_until <= now())
  ) then
    perform comments_private.fail('PT401','NOT_SIGNED_IN');
  end if;
  return v::text;
end;
$$;

create or replace function comments_private.account_exists(p_uid text)
returns boolean language sql stable set search_path = '' as $$
  select exists (select 1 from auth.users u where u.id::text=p_uid and u.deleted_at is null);
$$;

create or replace function comments_private.is_animeplex_admin(p_uid text)
returns boolean language sql stable set search_path = '' as $$
  select exists (select 1 from public.admin_members m join auth.users u on u.id=m.user_id
    where m.user_id::text=p_uid and m.is_active and m.role in ('owner','admin')
    and u.deleted_at is null and (u.banned_until is null or u.banned_until<=now()));
$$;

create or replace function comments_private.touch_account(p_uid text)
returns void language sql set search_path = '' as $$
  insert into comments_private.account_roles as a (user_key,role)
    values (p_uid,case when comments_private.is_animeplex_admin(p_uid) then 'admin' else 'user' end)
  on conflict (user_key) do update set role=case when excluded.role='admin' then 'admin'
    when a.role='admin' then 'user' else a.role end
  where (excluded.role='admin' and a.role<>'admin') or (excluded.role='user' and a.role='admin');
$$;

create or replace function comments_private.is_staff(p_uid text)
returns boolean language sql stable set search_path = '' as $$
  select comments_private.is_animeplex_admin(p_uid) or exists (
    select 1 from comments_private.account_roles a
    where a.user_key=p_uid and a.role='mod' and comments_private.account_exists(p_uid));
$$;

create or replace function comments_private.require_admin(p_uid text)
returns void language plpgsql stable set search_path = '' as $$
begin
  if not comments_private.is_animeplex_admin(p_uid) then
    perform comments_private.fail('PT403','NOT_ALLOWED');
  end if;
end;
$$;

-- Reuse existing owner/admin assignments; never grant admin via editable user metadata.
insert into comments_private.account_roles (user_key,role,created_at)
select m.user_id::text,'admin',u.created_at from public.admin_members m join auth.users u on u.id=m.user_id
where m.is_active and m.role in ('owner','admin') and u.deleted_at is null
on conflict(user_key) do update set role='admin';

insert into comments_private.blocked_names(name,exact) values ('animeplex',false)
on conflict do nothing;

-- Keep the stored role in sync for badges and staff lists, without changing the existing admin table.
-- Authorization always checks live owner/admin membership independently.
create or replace function comments_private.refresh_admin_roles()
returns void language plpgsql set search_path = '' as $$
begin
  update comments_private.account_roles a set role='user'
    where a.role='admin' and not comments_private.is_animeplex_admin(a.user_key);
  insert into comments_private.account_roles as a(user_key,role,created_at)
    select m.user_id::text,'admin',u.created_at from public.admin_members m join auth.users u on u.id=m.user_id
    where m.is_active and m.role in ('owner','admin') and u.deleted_at is null
    on conflict(user_key) do update set role='admin' where a.role<>'admin';
end;
$$;

revoke all on schema comments_private from public,anon,authenticated,service_role;
revoke all on all tables in schema comments_private from public,anon,authenticated,service_role;
revoke all on all sequences in schema comments_private from public,anon,authenticated,service_role;
revoke all on all functions in schema comments_private from public,anon,authenticated,service_role;
do $$
declare r record;
begin
  for r in select tablename from pg_tables where schemaname='comments_private' loop
    execute format('alter table comments_private.%I enable row level security',r.tablename);
  end loop;
  for r in select p.oid::regprocedure as signature from pg_proc p join pg_namespace n on n.oid=p.pronamespace
      where n.nspname='public' and left(p.proname,9)='comments_' loop
    execute format('revoke all on function %s from public,anon,authenticated,service_role',r.signature);
    execute format('grant execute on function %s to authenticated',r.signature);
  end loop;
end;
$$;
notify pgrst,'reload schema';
