-- Run in the SQL editor. It always ends in an "error" that lists the results, so nothing is kept.
do $$
declare
  a uuid := gen_random_uuid(); b uuid := gen_random_uuid(); n int; s1 bigint; s2 bigint; r text := '';
begin
  insert into auth.users (id, aud, role) values (a, 'authenticated', 'authenticated'), (b, 'authenticated', 'authenticated');
  set local role authenticated;
  perform set_config('request.jwt.claims', json_build_object('sub', a, 'role', 'authenticated')::text, true);
  insert into public.items (kind, id, data, updated_at) values ('key', 'd1', '{"name":"A"}', 100);
  select seq into s1 from public.items where id = 'd1';
  insert into public.items (kind, id, data, updated_at) values ('key', 'd1', '{"name":"old"}', 50)
    on conflict (user_id, kind, id) do update set data = excluded.data, updated_at = excluded.updated_at;
  r := r || ' older edit skipped=' || (select data->>'name' = 'A' from public.items);
  insert into public.items (kind, id, data, updated_at) values ('key', 'd1', '{"name":"new"}', 200)
    on conflict (user_id, kind, id) do update set data = excluded.data, updated_at = excluded.updated_at;
  select seq into s2 from public.items where id = 'd1';
  r := r || ' newer edit kept=' || (select data->>'name' = 'new' from public.items) || ' number grew=' || (s2 > s1);

  perform set_config('request.jwt.claims', json_build_object('sub', b, 'role', 'authenticated')::text, true);
  select count(*) into n from public.items; r := r || ' B sees none=' || (n = 0);
  update public.items set data = '{}', updated_at = 999 where user_id = a; get diagnostics n = row_count; r := r || ' B changes none=' || (n = 0);
  begin
    insert into public.items (user_id, kind, id, data, updated_at) values (a, 'key', 'x', '{}', 1); r := r || ' B WROTE AS A';
  exception when insufficient_privilege then r := r || ' B cannot write as A=true'; end;
  begin
    delete from public.items; r := r || ' DELETE ALLOWED';
  exception when insufficient_privilege then r := r || ' no direct delete=true'; end;
  insert into public.items (kind, id, data, updated_at) values ('key', 'd1', '{"name":"B"}', 1);
  perform public.delete_account();

  set local role anon;
  perform set_config('request.jwt.claims', '{"role":"anon"}', true);
  begin
    perform 1 from public.items; r := r || ' ANON CAN READ';
  exception when insufficient_privilege then r := r || ' signed out reads nothing=true'; end;
  begin
    perform public.delete_account(); r := r || ' ANON CAN DELETE';
  exception when insufficient_privilege then r := r || ' signed out deletes nothing=true'; end;
  r := r || ' ping=' || public.ping();

  reset role;
  r := r || ' deleting B leaves only A=' || (select count(*) = 1 and bool_and(user_id = a) from public.items where user_id in (a, b));
  raise exception 'RESULTS:%', r;
end $$;
