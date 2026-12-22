-- Account sync. Each deck, card, schedule, review, focus session and settings entry is one row,
-- holding the same JSON as the app's backup file. API keys are never sent here.

create sequence public.items_seq;

create table public.items (
  user_id uuid not null default auth.uid() references auth.users (id) on delete cascade,
  kind text not null check (kind in ('deck', 'card', 'schedule', 'review', 'focus', 'settings')),
  id text not null check (length(id) between 1 and 100),
  data jsonb not null check (octet_length(data::text) <= 500000),
  updated_at bigint not null check (updated_at between 0 and 10000000000000),
  deleted boolean not null default false,
  -- Grows with every change, so a phone can ask for "everything after the last one I saw".
  seq bigint not null default 0,
  primary key (user_id, kind, id)
);
create index items_by_seq on public.items (user_id, seq);

-- The newest edit wins: an older or equal one is skipped without an error.
create function public.keep_newest() returns trigger language plpgsql set search_path = '' as $$
begin
  if tg_op = 'UPDATE' and new.updated_at <= old.updated_at then
    return null;
  end if;
  -- One writer at a time per person, so numbers become visible in order and no phone misses a row.
  perform pg_advisory_xact_lock(hashtextextended(new.user_id::text, 0));
  new.seq := nextval('public.items_seq');
  return new;
end $$;
create trigger keep_newest before insert or update on public.items
  for each row execute function public.keep_newest();

alter table public.items enable row level security;
create policy "read own" on public.items for select to authenticated using ((select auth.uid()) = user_id);
create policy "add own" on public.items for insert to authenticated with check ((select auth.uid()) = user_id);
create policy "change own" on public.items for update to authenticated
  using ((select auth.uid()) = user_id) with check ((select auth.uid()) = user_id);

revoke all on public.items from anon, authenticated;
grant select, insert, update on public.items to authenticated;
revoke all on sequence public.items_seq from anon, authenticated;
grant usage on sequence public.items_seq to authenticated;
revoke execute on function public.keep_newest() from public, anon, authenticated;

-- Deletes the signed-in person's account. Their rows go with it.
create function public.delete_account() returns void language sql security definer set search_path = '' as $$
  delete from auth.users where id = auth.uid();
$$;
revoke execute on function public.delete_account() from public, anon;
grant execute on function public.delete_account() to authenticated;

-- For the keep-alive job: a real database request that shows nothing.
create function public.ping() returns integer language sql stable set search_path = '' as $$ select 1 $$;
revoke execute on function public.ping() from public;
grant execute on function public.ping() to anon, authenticated;
