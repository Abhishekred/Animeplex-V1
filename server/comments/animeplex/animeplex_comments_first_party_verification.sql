
-- First-party verification: trust the existing Supabase account's confirmed
-- email, not a client-supplied address or editable account metadata.
-- A private keyed fingerprint preserves the ban-evasion check after deletion.
create table comments_private.email_fingerprint_key (
  singleton boolean primary key default true check (singleton),
  secret bytea not null check (octet_length(secret)=32)
);
insert into comments_private.email_fingerprint_key(singleton,secret)
values(true,extensions.gen_random_bytes(32));
alter table comments_private.email_fingerprint_key enable row level security;
revoke all on comments_private.email_fingerprint_key from public,anon,authenticated,service_role;
alter table comments_private.verified_identities drop constraint verified_identities_provider_check;
alter table comments_private.verified_identities add constraint verified_identities_provider_check
  check (provider in ('discord','telegram','email'));

create or replace function public.comments_verify_account()
returns void language plpgsql security definer set search_path = '' as $$
declare
  v_uid text := comments_private.uid();
  v_fingerprint text;
  v_owner text;
  v_ban timestamptz;
begin
  select encode(extensions.hmac(convert_to(lower(btrim(u.email)),'UTF8'),k.secret,'sha256'),'hex')
    into v_fingerprint
    from auth.users u cross join comments_private.email_fingerprint_key k
    where u.id::text=v_uid and u.email_confirmed_at is not null and nullif(btrim(u.email),'') is not null
    and u.deleted_at is null and not coalesce(u.is_anonymous,false);
  if v_fingerprint is null then
    perform comments_private.fail('PT403','EMAIL_CONFIRMATION_REQUIRED');
  end if;
  perform pg_advisory_xact_lock(hashtext('comments-email:'||v_fingerprint));
  select user_key into v_owner from comments_private.verified_identities
    where provider='email' and provider_id=v_fingerprint;
  if v_owner is not null and v_owner<>v_uid then
    if comments_private.account_exists(v_owner) then
      perform comments_private.fail('PT403','IDENTITY_TAKEN');
    end if;
    delete from comments_private.verified_identities where provider='email' and provider_id=v_fingerprint;
  end if;
  perform comments_private.touch_account(v_uid);
  insert into comments_private.verified_identities(provider,provider_id,user_key)
    values('email',v_fingerprint,v_uid) on conflict do nothing;
  if not exists(select 1 from comments_private.verified_identities
    where provider='email' and provider_id=v_fingerprint and user_key=v_uid) then
    perform comments_private.fail('PT403','IDENTITY_TAKEN');
  end if;
  select max(b.comment_banned_until) into v_ban
    from comments_private.ban_records b where b.identity_hash=comments_private.identity_hash('email',v_fingerprint)
    and b.comment_banned_until>now();
  update comments_private.account_roles set verified_at=coalesce(verified_at,now()),
    comment_banned_until=greatest(comment_banned_until,v_ban) where user_key=v_uid;
  select comment_banned_until into v_ban from comments_private.account_roles
    where user_key=v_uid and comment_banned_until>now();
  if v_ban is not null then perform comments_private.set_ban(v_uid,v_ban); end if;
end;
$$;
revoke all on function public.comments_verify_account() from public,anon,authenticated,service_role;
grant execute on function public.comments_verify_account() to authenticated;
notify pgrst,'reload schema';
